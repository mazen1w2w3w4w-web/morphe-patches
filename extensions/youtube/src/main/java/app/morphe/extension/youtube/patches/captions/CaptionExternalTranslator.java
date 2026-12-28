/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.CaptionSession.Failure;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Optional API-key-backed translation backends for dual captions:
 * DeepL, Google Gemini, OpenAI-compatible chat completions, and LibreTranslate.
 *
 * <p>Never logs API keys or caption contents. All network calls must run off the main thread.
 */
final class CaptionExternalTranslator {
    private static final String DEEPL_FREE_URL = "https://api-free.deepl.com/v2/translate";
    private static final String DEEPL_PRO_URL = "https://api.deepl.com/v2/translate";
    private static final String GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final int MAX_ERROR_BYTES = 1024;
    private static final int MAX_OUTPUT_CHARS = 4096;
    private static final int MAX_BUDGET_MS = 12_000;
    private static final long AUTH_COOLDOWN_MS = 120_000L;
    private static final long RATE_LIMIT_COOLDOWN_MS = 30_000L;
    private static final long ERROR_COOLDOWN_MS = 15_000L;

    record Config(
            CaptionTranslateProvider provider,
            String apiKey,
            String baseUrl,
            String model,
            boolean fallbackToFree
    ) {
        static Config fromSettings() {
            CaptionTranslateProvider provider = Settings.CAPTION_TRANSLATE_PROVIDER.get();
            String key = Settings.CAPTION_TRANSLATE_API_KEY.get().trim();
            if (provider == CaptionTranslateProvider.DEEPL && key.isEmpty()) {
                key = Settings.TRANSLATE_DEEPL_API_KEY.get().trim();
            }
            String baseUrl = Settings.CAPTION_TRANSLATE_BASE_URL.get().trim();
            if (baseUrl.isEmpty()) {
                baseUrl = provider.defaultBaseUrl();
            }
            String model = Settings.CAPTION_TRANSLATE_MODEL.get().trim();
            if (model.isEmpty()) {
                model = provider.defaultModel();
            }
            return new Config(provider, key, baseUrl, model, Settings.CAPTION_TRANSLATE_FALLBACK.get());
        }

        boolean isActive() {
            if (provider == CaptionTranslateProvider.GOOGLE_EDGE) return false;
            if (provider.requiresApiKey() && apiKey.isEmpty()) return false;
            if (provider.usesBaseUrl() && baseUrl.isEmpty()) return false;
            return true;
        }
    }

    private final CaptionBlockTranslator.ConnectionFactory connections;
    private final CaptionBlockTranslator.Clock clock;
    private final Supplier<Config> configSupplier;
    private volatile long cooldownUntil;
    private volatile String lastCooldownConfigKey = "";

    CaptionExternalTranslator(
            CaptionBlockTranslator.ConnectionFactory connections,
            CaptionBlockTranslator.Clock clock,
            Supplier<Config> configSupplier
    ) {
        this.connections = connections;
        this.clock = clock;
        this.configSupplier = configSupplier;
    }

    Config currentConfig() {
        return configSupplier.get();
    }

    boolean isEnabledAndReady() {
        Config config = currentConfig();
        if (!config.isActive()) return false;
        String key = configFingerprint(config);
        return !key.equals(lastCooldownConfigKey) || clock.millis() >= cooldownUntil;
    }

    /**
     * Translates a batch of lines using the configured external API.
     * Throws {@link IOException} / {@link Failure} on failure.
     */
    List<String> translate(
            Config config,
            String source,
            String target,
            List<String> texts,
            long deadline,
            BooleanSupplier active,
            @Nullable Object pendingLock,
            @Nullable Map<HttpURLConnection, BooleanSupplier> pendingRegistry
    ) throws IOException {
        if (!config.isActive()) {
            throw new Failure("External translation provider not configured", 0, false);
        }
        String fingerprint = configFingerprint(config);
        long now = clock.millis();
        if (fingerprint.equals(lastCooldownConfigKey) && now < cooldownUntil) {
            throw new Failure("External translation provider cooling down", cooldownUntil - now, true, true);
        }
        try {
            List<String> result = switch (config.provider()) {
                case DEEPL -> callDeepL(config, source, target, texts, deadline, active, pendingLock, pendingRegistry);
                case GEMINI -> callGemini(config, source, target, texts, deadline, active, pendingLock, pendingRegistry);
                case OPENAI_COMPATIBLE ->
                        callOpenAiCompatible(config, source, target, texts, deadline, active, pendingLock, pendingRegistry);
                case LIBRETRANSLATE ->
                        callLibreTranslate(config, source, target, texts, deadline, active, pendingLock, pendingRegistry);
                case GOOGLE_EDGE -> throw new Failure("External provider is GOOGLE_EDGE", 0, false);
            };
            if (result.size() != texts.size()) {
                throw new IOException("External translation count mismatch: expected "
                        + texts.size() + ", got " + result.size());
            }
            for (String line : result) {
                validateOutput(line);
            }
            if (fingerprint.equals(lastCooldownConfigKey)) {
                cooldownUntil = 0;
            }
            return result;
        } catch (CancellationException ex) {
            throw ex;
        } catch (Failure ex) {
            recordCooldown(fingerprint, ex.retryAfterMs > 0 ? ex.retryAfterMs : ERROR_COOLDOWN_MS);
            throw ex;
        } catch (IOException ex) {
            recordCooldown(fingerprint, ERROR_COOLDOWN_MS);
            throw ex;
        } catch (JSONException ex) {
            recordCooldown(fingerprint, ERROR_COOLDOWN_MS);
            throw new IOException("Malformed external translation response", ex);
        }
    }

    private void recordCooldown(String fingerprint, long durationMs) {
        lastCooldownConfigKey = fingerprint;
        cooldownUntil = clock.millis() + Math.max(1_000L, durationMs);
    }

    private static String configFingerprint(Config config) {
        return config.provider().name() + "|" + config.baseUrl() + "|" + config.model() + "|"
                + config.apiKey().hashCode();
    }

    private List<String> callDeepL(
            Config config, String source, String target, List<String> texts,
            long deadline, BooleanSupplier active,
            @Nullable Object pendingLock,
            @Nullable Map<HttpURLConnection, BooleanSupplier> pendingRegistry
    ) throws IOException, JSONException {
        JSONArray textArray = new JSONArray();
        for (String text : texts) textArray.put(text);
        JSONObject body = new JSONObject();
        body.put("text", textArray);
        body.put("target_lang", toDeepLTargetLanguage(target));
        String srcCode = toDeepLSourceLanguage(source);
        if (!srcCode.isEmpty()) body.put("source_lang", srcCode);

        String url = config.apiKey().endsWith(":fx") ? DEEPL_FREE_URL : DEEPL_PRO_URL;
        String response = postJson(url, body.toString(),
                "Authorization", "DeepL-Auth-Key " + config.apiKey(),
                "DeepL", deadline, active, pendingLock, pendingRegistry);
        JSONArray translations = new JSONObject(response).getJSONArray("translations");
        List<String> out = new ArrayList<>(translations.length());
        for (int i = 0; i < translations.length(); i++) {
            out.add(translations.getJSONObject(i).getString("text"));
        }
        return out;
    }

    private List<String> callGemini(
            Config config, String source, String target, List<String> texts,
            long deadline, BooleanSupplier active,
            @Nullable Object pendingLock,
            @Nullable Map<HttpURLConnection, BooleanSupplier> pendingRegistry
    ) throws IOException, JSONException {
        String model = sanitizeModel(config.model().isEmpty() ? config.provider().defaultModel() : config.model());
        String url = GEMINI_BASE_URL + model + ":generateContent";
        String prompt = buildPrompt(source, target, texts);

        JSONObject body = new JSONObject();
        JSONArray contents = new JSONArray().put(
                new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))
        );
        body.put("contents", contents);
        JSONObject genConfig = new JSONObject()
                .put("temperature", 0.1)
                .put("responseMimeType", "application/json");
        body.put("generationConfig", genConfig);

        String response = postJson(url, body.toString(),
                "x-goog-api-key", config.apiKey(),
                "Gemini", deadline, active, pendingLock, pendingRegistry);
        JSONObject json = new JSONObject(response);
        JSONArray candidates = json.getJSONArray("candidates");
        if (candidates.length() == 0) throw new IOException("Gemini returned no candidates");
        JSONArray parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        if (parts.length() == 0) throw new IOException("Gemini returned empty parts");
        String text = parts.getJSONObject(0).getString("text");
        return parseJsonStringArray(text, texts.size());
    }

    private List<String> callOpenAiCompatible(
            Config config, String source, String target, List<String> texts,
            long deadline, BooleanSupplier active,
            @Nullable Object pendingLock,
            @Nullable Map<HttpURLConnection, BooleanSupplier> pendingRegistry
    ) throws IOException, JSONException {
        String base = config.baseUrl().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        String model = config.model().isEmpty() ? config.provider().defaultModel() : config.model();

        JSONArray messages = new JSONArray()
                .put(new JSONObject()
                        .put("role", "system")
                        .put("content", "You are a precise subtitle translator. Return ONLY a JSON array of strings matching the exact length and order of the input array. No explanations, no markdown."))
                .put(new JSONObject()
                        .put("role", "user")
                        .put("content", buildPrompt(source, target, texts)));
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("temperature", 0.1)
                .put("messages", messages);

        String response = postJson(url, body.toString(),
                "Authorization", "Bearer " + config.apiKey(),
                "OpenAI-compatible", deadline, active, pendingLock, pendingRegistry);
        JSONObject json = new JSONObject(response);
        JSONArray choices = json.getJSONArray("choices");
        if (choices.length() == 0) throw new IOException("OpenAI-compatible API returned no choices");
        String content = choices.getJSONObject(0).getJSONObject("message").getString("content");
        return parseJsonStringArray(content, texts.size());
    }

    private List<String> callLibreTranslate(
            Config config, String source, String target, List<String> texts,
            long deadline, BooleanSupplier active,
            @Nullable Object pendingLock,
            @Nullable Map<HttpURLConnection, BooleanSupplier> pendingRegistry
    ) throws IOException, JSONException {
        String url = config.baseUrl().trim();
        JSONArray q = new JSONArray();
        for (String text : texts) q.put(text);
        JSONObject body = new JSONObject()
                .put("q", q)
                .put("source", source.isEmpty() ? "auto" : normalizeLibreCode(source))
                .put("target", normalizeLibreCode(target))
                .put("format", "text");
        if (!config.apiKey().isEmpty()) {
            body.put("api_key", config.apiKey());
        }

        String response = postJson(url, body.toString(), null, null,
                "LibreTranslate", deadline, active, pendingLock, pendingRegistry);
        Object translated = new JSONObject(response).get("translatedText");
        List<String> out = new ArrayList<>(texts.size());
        if (translated instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
        } else if (translated instanceof String single && texts.size() == 1) {
            out.add(single);
        } else {
            throw new IOException("Unexpected LibreTranslate translatedText payload");
        }
        return out;
    }

    private String postJson(
            String url,
            String body,
            @Nullable String authHeader,
            @Nullable String authValue,
            String label,
            long deadline,
            BooleanSupplier active,
            @Nullable Object pendingLock,
            @Nullable Map<HttpURLConnection, BooleanSupplier> pendingRegistry
    ) throws IOException {
        checkActive(active);
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw new Failure(label + " URL must start with http:// or https://", AUTH_COOLDOWN_MS, false);
        }
        HttpURLConnection connection = connections.open(url);
        try {
            if (pendingLock != null && pendingRegistry != null) {
                synchronized (pendingLock) {
                    checkActive(active);
                    pendingRegistry.put(connection, active);
                }
            }
            int timeout = remaining(deadline);
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (authHeader != null && authValue != null) {
                connection.setRequestProperty(authHeader, authValue);
            }
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            checkActive(active);
            connection.connect();
            checkActive(active);
            connection.setReadTimeout(remaining(deadline));
            try (OutputStream stream = connection.getOutputStream()) {
                checkActive(active);
                stream.write(payload);
            }
            connection.setReadTimeout(remaining(deadline));
            int status = connection.getResponseCode();
            checkActive(active);

            if (status == HttpURLConnection.HTTP_UNAUTHORIZED || status == HttpURLConnection.HTTP_FORBIDDEN) {
                throw new Failure(label + " auth failed (HTTP " + status + ")", AUTH_COOLDOWN_MS, false);
            }
            if (status == 429) {
                throw new Failure(label + " rate limited (HTTP 429)", RATE_LIMIT_COOLDOWN_MS, true);
            }
            if (status < 200 || status >= 300) {
                String snippet = readErrorSnippet(connection);
                Logger.printInfo(() -> label + " HTTP " + status + (snippet.isEmpty() ? "" : ": " + snippet));
                throw new Failure(label + " HTTP " + status, ERROR_COOLDOWN_MS, status >= 500);
            }
            return readBounded(connection, deadline, active);
        } finally {
            if (pendingLock != null && pendingRegistry != null) {
                synchronized (pendingLock) {
                    pendingRegistry.remove(connection);
                }
            }
            closeErrorStream(connection);
            connection.disconnect();
        }
    }

    private String readBounded(HttpURLConnection connection, long deadline, BooleanSupplier active)
            throws IOException {
        try (InputStream stream = connection.getInputStream();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            while (true) {
                checkActive(active);
                connection.setReadTimeout(remaining(deadline));
                int count = stream.read(buffer);
                checkActive(active);
                if (count == -1) break;
                if (bytes.size() + count > MAX_RESPONSE_BYTES) {
                    throw new IOException("External translation response too large");
                }
                bytes.write(buffer, 0, count);
            }
            remaining(deadline);
            return bytes.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static String readErrorSnippet(HttpURLConnection connection) {
        try (InputStream err = connection.getErrorStream()) {
            if (err == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int total = 0;
            while (total < MAX_ERROR_BYTES) {
                int n = err.read(buf, 0, Math.min(buf.length, MAX_ERROR_BYTES - total));
                if (n <= 0) break;
                out.write(buf, 0, n);
                total += n;
            }
            return out.toString(StandardCharsets.UTF_8.name()).replaceAll("\\s+", " ").trim();
        } catch (IOException | RuntimeException ignored) {
            return "";
        }
    }

    private static void closeErrorStream(HttpURLConnection connection) {
        try (InputStream ignored = connection.getErrorStream()) {
            // Some transports reject stream access after a concurrent disconnect.
        } catch (IOException | RuntimeException ex) {
            Logger.printDebug(() -> "Could not close external error stream: " + ex.getClass().getSimpleName());
        }
    }

    private static void checkActive(BooleanSupplier active) {
        if (!active.getAsBoolean()) throw new CancellationException("Caption session superseded");
    }

    private int remaining(long deadline) throws IOException {
        long left = deadline - clock.millis();
        if (left <= 0) throw new IOException("External translation timed out");
        return (int) Math.min(MAX_BUDGET_MS, left);
    }

    private static String buildPrompt(String source, String target, List<String> texts) {
        JSONArray input = new JSONArray();
        for (String text : texts) input.put(text);
        String src = source.isEmpty() ? "auto" : source;
        return "Translate each subtitle string in this JSON array from language '" + src
                + "' to language '" + target
                + "'. Keep meaning natural and concise for video subtitles. "
                + "Return ONLY a JSON array with exactly " + texts.size() + " strings in the same order.\n"
                + input;
    }

    static List<String> parseJsonStringArray(String raw, int expectedSize) throws IOException, JSONException {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline >= 0) trimmed = trimmed.substring(firstNewline + 1);
            int lastFence = trimmed.lastIndexOf("```");
            if (lastFence >= 0) trimmed = trimmed.substring(0, lastFence);
            trimmed = trimmed.trim();
        }
        int start = trimmed.indexOf('[');
        int end = trimmed.lastIndexOf(']');
        if (start < 0 || end <= start) {
            throw new IOException("LLM translation response did not contain a JSON array");
        }
        JSONArray arr = new JSONArray(trimmed.substring(start, end + 1));
        if (arr.length() != expectedSize) {
            throw new IOException("LLM translation array length mismatch: expected "
                    + expectedSize + ", got " + arr.length());
        }
        List<String> out = new ArrayList<>(expectedSize);
        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.get(i);
            if (!(item instanceof String value)) {
                throw new IOException("Non-string entry in translation array");
            }
            out.add(value.trim());
        }
        return out;
    }

    private static String sanitizeModel(String model) throws Failure {
        String clean = model.trim();
        if (!clean.matches("[A-Za-z0-9._:/-]+")) {
            throw new Failure("Invalid model name", AUTH_COOLDOWN_MS, false);
        }
        return clean;
    }

    private static void validateOutput(@Nullable String value) throws IOException {
        if (value == null
                || value.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || value.codePointCount(0, value.length()) > MAX_OUTPUT_CHARS) {
            throw new IOException("Invalid external translation output");
        }
    }

    static String toDeepLTargetLanguage(String language) {
        String clean = language.trim().toUpperCase(Locale.ROOT);
        if (clean.equals("EN") || clean.startsWith("EN-")) return "EN-US";
        return switch (clean) {
            case "PT", "PT-BR" -> "PT-BR";
            case "PT-PT" -> "PT-PT";
            case "ZH", "ZH-CN", "ZH-HANS", "ZH-SG" -> "ZH-HANS";
            case "ZH-TW", "ZH-HK", "ZH-HANT" -> "ZH-HANT";
            case "IN", "ID" -> "ID";
            case "IW", "HE" -> "HE";
            case "JI", "YI" -> "YI";
            case "NO" -> "NB";
            default -> {
                int hyphen = clean.indexOf('-');
                yield hyphen > 0 ? clean.substring(0, hyphen) : clean;
            }
        };
    }

    private static String toDeepLSourceLanguage(String language) {
        String clean = language.trim().toUpperCase(Locale.ROOT);
        if (clean.isEmpty() || clean.equals("AUTO") || clean.equals("UND")) return "";
        if (clean.startsWith("ZH")) return "ZH";
        if (clean.equals("IN")) return "ID";
        if (clean.equals("IW")) return "HE";
        if (clean.equals("JI")) return "YI";
        int hyphen = clean.indexOf('-');
        return hyphen > 0 ? clean.substring(0, hyphen) : clean;
    }

    private static String normalizeLibreCode(String language) {
        String clean = language.trim().toLowerCase(Locale.ROOT);
        if (clean.equals("iw")) return "he";
        if (clean.equals("in")) return "id";
        if (clean.equals("zh-hans") || clean.equals("zh-cn")) return "zh";
        if (clean.equals("zh-hant") || clean.equals("zh-tw")) return "zt";
        int hyphen = clean.indexOf('-');
        return hyphen > 0 ? clean.substring(0, hyphen) : clean;
    }
}

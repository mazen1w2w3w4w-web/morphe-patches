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
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Translates a single tapped word immediately via fast machine translation (Google/MyMemory)
 * and optionally asks an AI model (Gemini, Claude, ChatGPT/OpenAI, Groq, OpenRouter, DeepSeek,
 * or custom OpenAI-compatible) for a rich contextual Arabic explanation using the full sentence.
 *
 * <p>Never logs API keys. All network calls must run on a background thread.
 */
public final class CaptionWordTranslator {
    public static final String DEFAULT_PROMPT_TEMPLATE =
            "أنت معلم لغة محترف. المستخدم ضغط على الكلمة التالية أثناء مشاهدة فيديو:\n"
                    + "الكلمة المطلوبة: \"{word}\"\n"
                    + "الجملة الكاملة (السياق الحرفي): \"{context}\"\n"
                    + "اللغة المطلوبة للشرح: {target}\n\n"
                    + "أجب بإيجاز ووضوح وتنسيق مرتب بالعربية:\n"
                    + "1) المعنى الدقيق في السياق\n"
                    + "2) المعنى الحرفي أو الشائع\n"
                    + "3) نوع الكلمة (اسم/فعل/صفة/حرف...) والنطق التقريبي بالعربي\n"
                    + "4) شرح مبسط للاستخدام\n"
                    + "5) مثال قصير مع ترجمته";

    private static final String GOOGLE_WORD_URL = "https://translate.googleapis.com/translate_a/single";
    private static final String MYMEMORY_URL = "https://api.mymemory.translated.net/get";
    private static final String GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final String CLAUDE_URL = "https://api.anthropic.com/v1/messages";
    private static final String CLAUDE_API_VERSION = "2023-06-01";
    private static final int TIMEOUT_MS = 18_000;
    private static final int MAX_RESPONSE_BYTES = 128 * 1024;
    private static final int MAX_CACHE_ENTRIES = 100;

    private static final Map<String, String> instantCache =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });
    private static final Map<String, String> aiCache =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });

    public static void clearCache() {
        instantCache.clear();
        aiCache.clear();
    }

    public static int cacheSize() {
        return instantCache.size() + aiCache.size();
    }

    private final CaptionBlockTranslator.ConnectionFactory connections;
    private final CaptionBlockTranslator.Clock clock;

    public CaptionWordTranslator(
            CaptionBlockTranslator.ConnectionFactory connections,
            CaptionBlockTranslator.Clock clock
    ) {
        this.connections = connections;
        this.clock = clock;
    }

    public record AiConfig(
            CaptionTranslateProvider provider,
            String apiKey,
            String baseUrl,
            String model,
            String promptTemplate,
            int temperaturePercent
    ) {
        public boolean isReady() {
            return provider != null && provider.isLlm() && !apiKey.trim().isEmpty();
        }

        public static AiConfig fromSettings() {
            String override = Settings.CAPTION_WORD_AI_PROVIDER.get().trim();
            CaptionTranslateProvider mainProvider = Settings.CAPTION_TRANSLATE_PROVIDER.get();
            CaptionTranslateProvider provider = mainProvider;
            if (!override.isEmpty() && !"SAME".equalsIgnoreCase(override)) {
                try {
                    provider = CaptionTranslateProvider.valueOf(override.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                    provider = mainProvider;
                }
            }
            String wordKey = Settings.CAPTION_WORD_AI_API_KEY.get().trim();
            String key = wordKey;
            if (key.isEmpty()) {
                key = Settings.CAPTION_TRANSLATE_API_KEY.get().trim();
            }
            if (key.isEmpty() && provider == CaptionTranslateProvider.OPENROUTER) {
                key = Settings.VOT_OPENROUTER_API_KEY.get().trim();
            }
            String baseUrl = provider == mainProvider ? Settings.CAPTION_TRANSLATE_BASE_URL.get().trim() : "";
            if (baseUrl.isEmpty()) baseUrl = provider.defaultBaseUrl();
            String model = provider == mainProvider ? Settings.CAPTION_TRANSLATE_MODEL.get().trim() : "";
            if (model.isEmpty()) model = provider.defaultModel();
            String prompt = Settings.CAPTION_WORD_AI_PROMPT.get().trim();
            if (prompt.isEmpty()) prompt = DEFAULT_PROMPT_TEMPLATE;
            int temp = Math.max(0, Math.min(100, Settings.CAPTION_TRANSLATE_TEMPERATURE.get()));
            return new AiConfig(provider, key, baseUrl, model, prompt, temp);
        }
    }

    /** Formats the user-editable prompt template with the tapped word, literal context, and target language. */
    public static String formatPrompt(@Nullable String template, String word, String context, String targetLang) {
        String base = template == null || template.trim().isEmpty() ? DEFAULT_PROMPT_TEMPLATE : template.trim();
        String safeWord = word == null ? "" : word.trim();
        String safeContext = context == null || context.trim().isEmpty() ? safeWord : context.trim();
        String safeTarget = targetLang == null || targetLang.trim().isEmpty() ? "ar" : targetLang.trim();
        String targetDisplay = "ar".equalsIgnoreCase(safeTarget) || safeTarget.toLowerCase(Locale.ROOT).startsWith("ar-")
                ? "العربية" : safeTarget;
        if (!base.contains("{word}") && !base.contains("{context}")) {
            return base + "\n\nWord: \"" + safeWord + "\"\nContext: \"" + safeContext
                    + "\"\nTarget language: " + targetDisplay;
        }
        return base.replace("{word}", safeWord)
                .replace("{context}", safeContext)
                .replace("{target}", targetDisplay);
    }

    /** Fast machine translation of a single word (cached, Google endpoint, fallback to MyMemory). */
    public String translateInstant(String word, String sourceLang, String targetLang) throws IOException {
        String cleanWord = word == null ? "" : word.trim();
        if (cleanWord.isEmpty()) return "";
        String src = sourceLang == null || sourceLang.isEmpty() || "auto".equalsIgnoreCase(sourceLang) ? "auto" : sourceLang;
        String dst = targetLang == null || targetLang.isEmpty() ? "ar" : targetLang;
        String cacheKey = src.toLowerCase(Locale.ROOT) + "|" + dst.toLowerCase(Locale.ROOT) + "|" + cleanWord.toLowerCase(Locale.ROOT);
        String cached = instantCache.get(cacheKey);
        if (cached != null) return cached;

        try {
            String url = GOOGLE_WORD_URL + "?client=gtx&sl=" + UrlEncoding.encode(src)
                    + "&tl=" + UrlEncoding.encode(dst)
                    + "&dt=t&dt=bd&q=" + UrlEncoding.encode(cleanWord);
            String body = sendRequest("GET", url, null, null, null, null, "GoogleWord");
            String parsed = parseGoogleWordResponse(body);
            if (!parsed.isEmpty()) {
                instantCache.put(cacheKey, parsed);
                return parsed;
            }
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Google word lookup failed, trying MyMemory: " + ex.getClass().getSimpleName());
        }

        String pairSrc = "auto".equals(src) ? "en" : src;
        String mmUrl = MYMEMORY_URL + "?q=" + UrlEncoding.encode(cleanWord)
                + "&langpair=" + UrlEncoding.encode(pairSrc + "|" + dst);
        String body = sendRequest("GET", mmUrl, null, null, null, null, "MyMemoryWord");
        try {
            JSONObject json = new JSONObject(body);
            String text = json.getJSONObject("responseData").getString("translatedText");
            return decodeEntities(text).trim();
        } catch (JSONException ex) {
            throw new IOException("Malformed MyMemory word response", ex);
        }
    }

    static String parseGoogleWordResponse(String body) throws JSONException {
        JSONArray root = new JSONArray(body);
        StringBuilder out = new StringBuilder();
        JSONArray sentences = root.optJSONArray(0);
        if (sentences != null) {
            for (int i = 0; i < sentences.length(); i++) {
                JSONArray part = sentences.optJSONArray(i);
                if (part != null && part.length() > 0 && !part.isNull(0)) {
                    out.append(part.optString(0, ""));
                }
            }
        }
        String primary = out.toString().trim();
        // Append concise alternate dictionary meanings when returned.
        JSONArray dict = root.optJSONArray(1);
        if (dict != null && dict.length() > 0) {
            StringBuilder extras = new StringBuilder();
            for (int i = 0; i < Math.min(2, dict.length()); i++) {
                JSONArray entry = dict.optJSONArray(i);
                if (entry == null) continue;
                String pos = entry.optString(0, "").trim();
                JSONArray terms = entry.optJSONArray(1);
                if (terms == null || terms.length() == 0) continue;
                StringBuilder list = new StringBuilder();
                for (int j = 0; j < Math.min(4, terms.length()); j++) {
                    String term = terms.optString(j, "").trim();
                    if (term.isEmpty()) continue;
                    if (list.length() > 0) list.append("، ");
                    list.append(term);
                }
                if (list.length() > 0) {
                    if (extras.length() > 0) extras.append('\n');
                    if (!pos.isEmpty()) extras.append('(').append(pos).append(") ");
                    extras.append(list);
                }
            }
            if (extras.length() > 0) {
                return primary.isEmpty() ? extras.toString() : primary + "\n" + extras;
            }
        }
        return primary;
    }

    /** Sends the clicked word + full literal sentence context to the configured AI provider (with LRU cache). */
    public String explainWithAi(AiConfig config, String word, String context, String targetLang) throws IOException {
        if (!config.isReady()) {
            throw new IOException("AI provider or API key is not configured");
        }
        String prompt = formatPrompt(config.promptTemplate(), word, context, targetLang);
        String cacheKey = config.provider().name() + "|" + config.model() + "|" + prompt.hashCode();
        String cached = aiCache.get(cacheKey);
        if (cached != null) return cached;
        String result = sendAiPrompt(config, prompt);
        if (!result.isEmpty()) aiCache.put(cacheKey, result);
        return result;
    }

    /** Quick contextual follow-up prompt (e.g. examples, synonyms, root). */
    public String explainFollowUp(AiConfig config, String word, String context, String kind) throws IOException {
        if (!config.isReady()) {
            throw new IOException("AI provider or API key is not configured");
        }
        String instruction = switch (kind) {
            case "examples" -> "أعطني 3 جمل إنجليزية بسيطة ومتنوعة تستخدم الكلمة \"" + word
                    + "\" بنفس المعنى الموجود في الجملة التالية مع ترجمة عربية واضحة لكل جملة.";
            case "synonyms" -> "أعطني أهم المرادفات (Synonyms) والعكس (Antonyms) للكلمة \"" + word
                    + "\" في سياق الجملة التالية مع الفرق الدقيق بالعربية بإيجاز.";
            case "root" -> "اشرح أصل الكلمة \"" + word
                    + "\" أو عائلتها اللغوية (الاسم، الفعل، الصفة، الظرف) بأسلوب بسيط بالعربية مع أمثلة سريعة.";
            default -> "اشرح الكلمة \"" + word + "\" بإيجاز بالعربية.";
        };
        String prompt = instruction + "\nالسياق الحرفي: \"" + context + "\"";
        String cacheKey = "FU|" + kind + "|" + config.provider().name() + "|" + prompt.hashCode();
        String cached = aiCache.get(cacheKey);
        if (cached != null) return cached;
        String result = sendAiPrompt(config, prompt);
        if (!result.isEmpty()) aiCache.put(cacheKey, result);
        return result;
    }

    private String sendAiPrompt(AiConfig config, String prompt) throws IOException {
        double temperature = Math.max(0, Math.min(100, config.temperaturePercent())) / 100.0;
        try {
            return switch (config.provider()) {
                case GEMINI -> callGemini(config, prompt, temperature);
                case CLAUDE -> callClaude(config, prompt, temperature);
                case OPENAI, GROQ, OPENROUTER, DEEPSEEK, OPENAI_COMPATIBLE ->
                        callOpenAi(config, prompt, temperature);
                default -> throw new IOException("Selected provider does not support AI word explanations");
            };
        } catch (JSONException ex) {
            throw new IOException("Malformed AI explanation response", ex);
        }
    }

    private String callGemini(AiConfig config, String prompt, double temperature) throws IOException, JSONException {
        String model = config.model().trim().isEmpty() ? config.provider().defaultModel() : config.model().trim();
        if (!model.matches("[A-Za-z0-9._:/-]+")) {
            throw new IOException("Invalid Gemini model name");
        }
        String url = GEMINI_BASE_URL + model + ":generateContent";
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(
                        new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                .put("generationConfig", new JSONObject()
                        .put("temperature", temperature)
                        .put("maxOutputTokens", 768));
        String resp = sendRequest("POST", url, body.toString(), "x-goog-api-key", config.apiKey(), null, "GeminiWord");
        JSONArray candidates = new JSONObject(resp).getJSONArray("candidates");
        if (candidates.length() == 0) throw new IOException("Gemini returned no candidates");
        JSONArray parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        if (parts.length() == 0) throw new IOException("Gemini returned empty parts");
        return parts.getJSONObject(0).getString("text").trim();
    }

    private String callClaude(AiConfig config, String prompt, double temperature) throws IOException, JSONException {
        String model = config.model().trim().isEmpty() ? config.provider().defaultModel() : config.model().trim();
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("max_tokens", 768)
                .put("temperature", temperature)
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user")
                        .put("content", prompt)));
        String resp = sendRequest("POST", CLAUDE_URL, body.toString(),
                "x-api-key", config.apiKey(),
                Map.of("anthropic-version", CLAUDE_API_VERSION),
                "ClaudeWord");
        JSONArray content = new JSONObject(resp).getJSONArray("content");
        if (content.length() == 0) throw new IOException("Claude returned empty content");
        return content.getJSONObject(0).getString("text").trim();
    }

    private String callOpenAi(AiConfig config, String prompt, double temperature) throws IOException, JSONException {
        String base = config.baseUrl().trim();
        if (base.isEmpty()) base = config.provider().defaultBaseUrl();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        String model = config.model().trim().isEmpty() ? config.provider().defaultModel() : config.model().trim();
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("temperature", temperature)
                .put("max_tokens", 768)
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user")
                        .put("content", prompt)));
        Map<String, String> extraHeaders = config.provider() == CaptionTranslateProvider.OPENROUTER
                ? Map.of("HTTP-Referer", "https://github.com/mazen1w2w3w4w-web/morphe-patches",
                "X-Title", "Morphe Dual Captions")
                : null;
        String resp = sendRequest("POST", url, body.toString(),
                "Authorization", "Bearer " + config.apiKey(),
                extraHeaders, config.provider().name() + "Word");
        JSONArray choices = new JSONObject(resp).getJSONArray("choices");
        if (choices.length() == 0) throw new IOException("AI returned no choices");
        return choices.getJSONObject(0).getJSONObject("message").getString("content").trim();
    }

    private String sendRequest(
            String method,
            String url,
            @Nullable String body,
            @Nullable String authHeader,
            @Nullable String authValue,
            @Nullable Map<String, String> extraHeaders,
            String label
    ) throws IOException {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw new IOException(label + " URL must start with http:// or https://");
        }
        long deadline = clock.millis() + TIMEOUT_MS;
        HttpURLConnection connection = connections.open(url);
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (authHeader != null && authValue != null) {
                connection.setRequestProperty(authHeader, authValue);
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                    connection.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(payload.length);
                connection.connect();
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(payload);
                }
            } else {
                connection.connect();
            }
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED || status == HttpURLConnection.HTTP_FORBIDDEN) {
                throw new IOException(label + " auth failed (HTTP " + status + ")");
            }
            if (status == 429) {
                throw new IOException(label + " rate limited (HTTP 429)");
            }
            if (status < 200 || status >= 300) {
                throw new IOException(label + " HTTP " + status);
            }
            try (InputStream in = connection.getInputStream();
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                while (true) {
                    if (clock.millis() >= deadline) throw new IOException(label + " timed out");
                    int n = in.read(buf);
                    if (n == -1) break;
                    if (bytes.size() + n > MAX_RESPONSE_BYTES) throw new IOException(label + " response too large");
                    bytes.write(buf, 0, n);
                }
                return bytes.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            try (InputStream ignored = connection.getErrorStream()) {
                // Drain/close error stream safely.
            } catch (IOException | RuntimeException ignored) {}
            connection.disconnect();
        }
    }

    private static String decodeEntities(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
    }
}

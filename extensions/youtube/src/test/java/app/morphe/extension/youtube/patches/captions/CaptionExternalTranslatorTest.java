/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CaptionExternalTranslatorTest {

    private static final class RecordedRequest {
        final String url;
        final Map<String, String> headers = new HashMap<>();
        String body = "";

        RecordedRequest(String url) {
            this.url = url;
        }
    }

    private static final class StubReply {
        final int status;
        final String body;

        StubReply(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static final class FakeConnection extends HttpURLConnection {
        final RecordedRequest recorded;
        final StubReply reply;
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        FakeConnection(RecordedRequest recorded, StubReply reply) throws IOException {
            super(new URL(recorded.url));
            this.recorded = recorded;
            this.reply = reply;
        }

        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }

        @Override
        public void setRequestProperty(String key, String value) {
            recorded.headers.put(key, value);
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {
                @Override public void write(int b) { out.write(b); }
                @Override public void close() {
                    recorded.body = out.toString(StandardCharsets.UTF_8);
                }
            };
        }

        @Override public int getResponseCode() { return reply.status; }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(reply.body.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public InputStream getErrorStream() {
            return reply.status >= 400
                    ? new ByteArrayInputStream(reply.body.getBytes(StandardCharsets.UTF_8))
                    : null;
        }
    }

    private static final class Harness {
        final Deque<StubReply> replies = new ArrayDeque<>();
        final List<RecordedRequest> requests = new ArrayList<>();
        long nowMs = 1_000L;

        final CaptionBlockTranslator.ConnectionFactory factory = url -> {
            RecordedRequest rec = new RecordedRequest(url);
            requests.add(rec);
            StubReply reply = replies.pollFirst();
            if (reply == null) throw new IOException("No stub reply queued for " + url);
            return new FakeConnection(rec, reply);
        };

        final CaptionBlockTranslator.Clock clock = () -> nowMs;
    }

    @Test
    public void deepLFreeUsesFreeEndpointAndAuthHeader() throws Exception {
        Harness h = new Harness();
        h.replies.add(new StubReply(200, "{\"translations\":[{\"text\":\"مرحبا\"},{\"text\":\"كيف حالك\"}]}"));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.DEEPL, "test-key:fx", "", "", true);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("Hello", "How are you"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("مرحبا", "كيف حالك"), out);
        assertEquals("https://api-free.deepl.com/v2/translate", h.requests.get(0).url);
        assertEquals("DeepL-Auth-Key test-key:fx", h.requests.get(0).headers.get("Authorization"));
    }

    @Test
    public void geminiUsesHeaderKeyAndParsesFencedJsonArray() throws Exception {
        Harness h = new Harness();
        String payload = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"```json\\n[\\\"أهلا\\\"]\\n```\"}]}}]}";
        h.replies.add(new StubReply(200, payload));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.GEMINI, "AIza-fake", "", "gemini-2.5-flash", true);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("Hello"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("أهلا"), out);
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
                h.requests.get(0).url);
        assertEquals("AIza-fake", h.requests.get(0).headers.get("x-goog-api-key"));
    }

    @Test
    public void openAiCompatibleAppendsChatCompletionsPath() throws Exception {
        Harness h = new Harness();
        String payload = "{\"choices\":[{\"message\":{\"content\":\"[\\\"واحد\\\",\\\"اثنان\\\"]\"}}]}";
        h.replies.add(new StubReply(200, payload));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.OPENAI_COMPATIBLE, "sk-test", "https://api.example.com/v1/", "custom-model", true);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("one", "two"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("واحد", "اثنان"), out);
        assertEquals("https://api.example.com/v1/chat/completions", h.requests.get(0).url);
        assertEquals("Bearer sk-test", h.requests.get(0).headers.get("Authorization"));
        assertTrue(h.requests.get(0).body.contains("\"custom-model\""));
    }

    @Test
    public void libreTranslateWorksWithoutApiKey() throws Exception {
        Harness h = new Harness();
        h.replies.add(new StubReply(200, "{\"translatedText\":[\"صباح الخير\"]}"));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.LIBRETRANSLATE, "", "https://lt.example.com/translate", "", true);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        assertTrue(cfg.isActive());
        List<String> out = ext.translate(cfg, "en", "ar", List.of("Good morning"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("صباح الخير"), out);
        assertEquals("https://lt.example.com/translate", h.requests.get(0).url);
    }

    @Test
    public void authFailureFallsBackToGoogleInCaptionBlockTranslator() throws Exception {
        Harness h = new Harness();
        h.replies.add(new StubReply(401, "{\"error\":\"bad key\"}"));
        h.replies.add(new StubReply(200, "[[\"ترجمة احتياطية\"]]"));

        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.OPENAI_COMPATIBLE, "bad-key", "https://api.openai.com/v1", "gpt-4o-mini", true);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);
        CaptionBlockTranslator translator = new CaptionBlockTranslator(h.factory, h.clock, ext);
        CaptionBlockTranslator.Source src = translator.forDocument(() -> true);

        CaptionSession.TranslationBatch batch = src.translateBatch(
                "en", "ar", List.of("Fallback test"), () -> true, () -> true, s -> {});

        assertEquals(List.of("ترجمة احتياطية"), batch.values());
        assertNull(batch.failures());
        assertEquals(2, h.requests.size());
        assertTrue(h.requests.get(1).url.contains("translate-pa.googleapis.com"));
        // External provider enters cooldown after HTTP 401.
        assertFalse(ext.isEnabledAndReady());
    }

    @Test
    public void myMemoryWorksWithoutKeyAndSupportsOptionalEmailAndEntities() throws Exception {
        Harness h = new Harness();
        h.replies.add(new StubReply(200, "{\"responseStatus\":200,\"responseData\":{\"translatedText\":\"أهلاً &amp; سهلاً\"}}"));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.MYMEMORY, "user@example.com", "", "", true);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        assertTrue(cfg.isActive());
        List<String> out = ext.translate(cfg, "en", "ar", List.of("Hello & welcome"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("أهلاً & سهلاً"), out);
        assertTrue(h.requests.get(0).url.startsWith("https://api.mymemory.translated.net/get?"));
        assertTrue(h.requests.get(0).url.contains("de=user%40example.com"));
    }

    @Test
    public void groqUsesDefaultEndpointAndEgyptianPromptStyle() throws Exception {
        Harness h = new Harness();
        String payload = "{\"choices\":[{\"message\":{\"content\":\"[\\\"ازيك يا صاحبي\\\"]\"}}]}";
        h.replies.add(new StubReply(200, payload));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.GROQ, "gsk-fake",
                CaptionTranslateProvider.GROQ.defaultBaseUrl(),
                CaptionTranslateProvider.GROQ.defaultModel(),
                true, CaptionTranslateStyle.EGYPTIAN, "", 35);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("How are you, my friend?"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("ازيك يا صاحبي"), out);
        assertEquals("https://api.groq.com/openai/v1/chat/completions", h.requests.get(0).url);
        assertEquals("Bearer gsk-fake", h.requests.get(0).headers.get("Authorization"));
        assertTrue(h.requests.get(0).body.contains("Egyptian Arabic"));
        assertTrue(h.requests.get(0).body.contains("0.35"));
    }

    @Test
    public void openRouterSendsRefererAndTitleHeaders() throws Exception {
        Harness h = new Harness();
        String payload = "{\"choices\":[{\"message\":{\"content\":\"[\\\"تمام\\\"]\"}}]}";
        h.replies.add(new StubReply(200, payload));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.OPENROUTER, "sk-or-fake",
                CaptionTranslateProvider.OPENROUTER.defaultBaseUrl(),
                "meta-llama/llama-3.3-70b-instruct:free",
                true, CaptionTranslateStyle.LITERAL, "", 0);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("Okay"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("تمام"), out);
        assertEquals("https://openrouter.ai/api/v1/chat/completions", h.requests.get(0).url);
        assertEquals("Morphe Dual Captions", h.requests.get(0).headers.get("X-Title"));
        assertEquals("https://github.com/mazen1w2w3w4w-web/morphe-patches",
                h.requests.get(0).headers.get("HTTP-Referer"));
        assertTrue(h.requests.get(0).body.contains("literally"));
    }

    @Test
    public void claudeUsesAnthropicHeadersAndCustomPrompt() throws Exception {
        Harness h = new Harness();
        String payload = "{\"content\":[{\"type\":\"text\",\"text\":\"[\\\"ترجمة مخصصة\\\"]\"}]}";
        h.replies.add(new StubReply(200, payload));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.CLAUDE, "sk-ant-fake",
                CaptionTranslateProvider.CLAUDE.defaultBaseUrl(),
                CaptionTranslateProvider.CLAUDE.defaultModel(),
                true, CaptionTranslateStyle.CUSTOM, "Keep sentences super short", 20);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("Custom translation"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("ترجمة مخصصة"), out);
        assertEquals("https://api.anthropic.com/v1/messages", h.requests.get(0).url);
        assertEquals("sk-ant-fake", h.requests.get(0).headers.get("x-api-key"));
        assertEquals("2023-06-01", h.requests.get(0).headers.get("anthropic-version"));
        assertTrue(h.requests.get(0).body.contains("Keep sentences super short"));
        assertTrue(h.requests.get(0).body.contains("0.2"));
    }

    @Test
    public void deepSeekAndProviderDefaultsAreConfigured() throws Exception {
        Harness h = new Harness();
        String payload = "{\"choices\":[{\"message\":{\"content\":\"[\\\"اختبار\\\"]\"}}]}";
        h.replies.add(new StubReply(200, payload));
        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                CaptionTranslateProvider.DEEPSEEK, "sk-ds-fake",
                CaptionTranslateProvider.DEEPSEEK.defaultBaseUrl(),
                CaptionTranslateProvider.DEEPSEEK.defaultModel(),
                false, CaptionTranslateStyle.TECHNICAL, "", 10);
        CaptionExternalTranslator ext = new CaptionExternalTranslator(h.factory, h.clock, () -> cfg);

        List<String> out = ext.translate(cfg, "en", "ar", List.of("Test"),
                h.nowMs + 8_000L, () -> true, null, null);

        assertEquals(List.of("اختبار"), out);
        assertEquals("https://api.deepseek.com/v1/chat/completions", h.requests.get(0).url);
        assertEquals(11, CaptionTranslateProvider.values().length);
        assertEquals(6, CaptionTranslateStyle.values().length);
        assertTrue(CaptionTranslateProvider.GOOGLE_EDGE.isFreeWithoutKey());
        assertTrue(CaptionTranslateProvider.MYMEMORY.isFreeWithoutKey());
        assertTrue(CaptionTranslateProvider.LIBRETRANSLATE.isFreeWithoutKey());
        assertTrue(CaptionTranslateProvider.CLAUDE.requiresApiKey());
    }
}

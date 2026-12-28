/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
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

public class CaptionWordTranslatorTest {

    private static final class Recorded {
        final String url;
        final Map<String, String> headers = new HashMap<>();
        String body = "";

        Recorded(String url) {
            this.url = url;
        }
    }

    private static final class Reply {
        final int status;
        final String body;

        Reply(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static final class FakeConn extends HttpURLConnection {
        final Recorded rec;
        final Reply reply;
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        FakeConn(Recorded rec, Reply reply) throws IOException {
            super(new URL(rec.url));
            this.rec = rec;
            this.reply = reply;
        }

        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }

        @Override
        public void setRequestProperty(String key, String value) {
            rec.headers.put(key, value);
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {
                @Override public void write(int b) { out.write(b); }
                @Override public void close() {
                    rec.body = out.toString(StandardCharsets.UTF_8);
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
        final Deque<Reply> replies = new ArrayDeque<>();
        final List<Recorded> requests = new ArrayList<>();
        final CaptionBlockTranslator.ConnectionFactory factory = url -> {
            Recorded r = new Recorded(url);
            requests.add(r);
            Reply reply = replies.pollFirst();
            if (reply == null) throw new IOException("No stub reply for " + url);
            return new FakeConn(r, reply);
        };
        final CaptionWordTranslator translator = new CaptionWordTranslator(factory, () -> 1_000L);
    }

    @Test
    public void formatPromptReplacesWordContextAndTarget() {
        String out = CaptionWordTranslator.formatPrompt(
                "Explain {word} inside [{context}] in {target}",
                "run", "Let's run a quick test", "ar");
        assertTrue(out.contains("run"));
        assertTrue(out.contains("Let's run a quick test"));
        assertTrue(out.contains("العربية"));
    }

    @Test
    public void instantLookupParsesGoogleDictionaryResponse() throws Exception {
        Harness h = new Harness();
        String json = "[[[\"استراحة\",\"break\",null,null,1]],[[\"noun\",[\"استراحة\",\"فسحة\"],null]]]";
        h.replies.add(new Reply(200, json));

        String res = h.translator.translateInstant("break", "en", "ar");

        assertTrue(res.contains("استراحة"));
        assertTrue(res.contains("noun"));
        assertTrue(res.contains("فسحة"));
        assertTrue(h.requests.get(0).url.contains("translate.googleapis.com"));
    }

    @Test
    public void geminiWordExplanationSendsContextAndHeaderKey() throws Exception {
        Harness h = new Harness();
        String json = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"المعنى في السياق: استراحة قصيرة\"}]}}]}";
        h.replies.add(new Reply(200, json));
        CaptionWordTranslator.AiConfig cfg = new CaptionWordTranslator.AiConfig(
                CaptionTranslateProvider.GEMINI, "AIza-test", "", "gemini-2.5-flash",
                CaptionWordTranslator.DEFAULT_PROMPT_TEMPLATE, 10);

        String out = h.translator.explainWithAi(cfg, "break", "Let's take a quick break.", "ar");

        assertEquals("المعنى في السياق: استراحة قصيرة", out);
        assertEquals("AIza-test", h.requests.get(0).headers.get("x-goog-api-key"));
        assertTrue(h.requests.get(0).body.contains("break"));
        assertTrue(h.requests.get(0).body.contains("Let's take a quick break."));
    }

    @Test
    public void claudeWordExplanationUsesAnthropicHeaders() throws Exception {
        Harness h = new Harness();
        String json = "{\"content\":[{\"type\":\"text\",\"text\":\"شرح كلود في السياق\"}]}";
        h.replies.add(new Reply(200, json));
        CaptionWordTranslator.AiConfig cfg = new CaptionWordTranslator.AiConfig(
                CaptionTranslateProvider.CLAUDE, "sk-ant-test",
                CaptionTranslateProvider.CLAUDE.defaultBaseUrl(),
                CaptionTranslateProvider.CLAUDE.defaultModel(),
                "Custom word prompt for {word} in {context}", 20);

        String out = h.translator.explainWithAi(cfg, "charge", "Take charge of the team", "ar");

        assertEquals("شرح كلود في السياق", out);
        assertEquals("https://api.anthropic.com/v1/messages", h.requests.get(0).url);
        assertEquals("sk-ant-test", h.requests.get(0).headers.get("x-api-key"));
        assertEquals("2023-06-01", h.requests.get(0).headers.get("anthropic-version"));
        assertTrue(h.requests.get(0).body.contains("Take charge of the team"));
    }

    @Test
    public void openAiWordExplanationSendsChatCompletionsRequest() throws Exception {
        Harness h = new Harness();
        String json = "{\"choices\":[{\"message\":{\"content\":\"شرح شات جي بي تي\"}}]}";
        h.replies.add(new Reply(200, json));
        CaptionWordTranslator.AiConfig cfg = new CaptionWordTranslator.AiConfig(
                CaptionTranslateProvider.OPENAI, "sk-oai-test",
                CaptionTranslateProvider.OPENAI.defaultBaseUrl(),
                CaptionTranslateProvider.OPENAI.defaultModel(),
                "", 15);

        String out = h.translator.explainWithAi(cfg, "pitch", "Nice pitch today", "ar");

        assertEquals("شرح شات جي بي تي", out);
        assertEquals("https://api.openai.com/v1/chat/completions", h.requests.get(0).url);
        assertEquals("Bearer sk-oai-test", h.requests.get(0).headers.get("Authorization"));
        assertTrue(h.requests.get(0).body.contains("Nice pitch today"));
    }

    @Test
    public void cleanWordStripsSurroundingPunctuationIncludingArabic() {
        assertEquals("hello", CaptionWordLookupDialog.cleanWord("\"hello,\""));
        assertEquals("كلمة", CaptionWordLookupDialog.cleanWord("«كلمة؟»"));
        assertEquals("don't", CaptionWordLookupDialog.cleanWord("(don't!)"));
    }

    @Test
    public void instantLookupUsesLruCacheOnSecondCall() throws Exception {
        CaptionWordTranslator.clearCache();
        Harness h = new Harness();
        String json = "[[[\"كتاب\",\"book\",null,null,1]]]";
        h.replies.add(new Reply(200, json));

        String first = h.translator.translateInstant("book", "en", "ar");
        String second = h.translator.translateInstant("book", "en", "ar");

        assertEquals("كتاب", first);
        assertEquals(first, second);
        assertEquals(1, h.requests.size());
    }

    @Test
    public void followUpPromptIncludesRequestedKindAndContext() throws Exception {
        CaptionWordTranslator.clearCache();
        Harness h = new Harness();
        h.replies.add(new Reply(200, "{\"choices\":[{\"message\":{\"content\":\"مرادفات: stop, pause\"}}]}"));
        CaptionWordTranslator.AiConfig cfg = new CaptionWordTranslator.AiConfig(
                CaptionTranslateProvider.OPENAI, "sk-test",
                CaptionTranslateProvider.OPENAI.defaultBaseUrl(),
                CaptionTranslateProvider.OPENAI.defaultModel(), "", 10);

        String out = h.translator.explainFollowUp(cfg, "break", "Take a quick break", "synonyms");
        assertTrue(out.contains("stop"));
        assertTrue(h.requests.get(0).body.contains("Synonyms"));
        assertTrue(CaptionWordLookupDialog.containsArabic(out));
    }
}

/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Persists tapped/saved vocabulary words (up to 250 entries) with their translation
 * and literal video sentence context, supporting TSV (Anki-ready) export.
 */
public final class CaptionVocabularyStore {
    private static final int MAX_ENTRIES = 250;

    public record Entry(
            String word,
            String translation,
            String context,
            String language,
            String videoId,
            long timestampMs,
            long savedAtMs,
            boolean mastered
    ) {
        public Entry(String word, String translation, String context, String language,
                     String videoId, long timestampMs, long savedAtMs) {
            this(word, translation, context, language, videoId, timestampMs, savedAtMs, false);
        }
    }

    private CaptionVocabularyStore() {}

    public static synchronized List<Entry> list() {
        String raw = Settings.CAPTION_SAVED_WORDS.get();
        if (raw == null || raw.isEmpty()) return new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            List<Entry> out = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String word = o.optString("w", "").trim();
                if (word.isEmpty()) continue;
                out.add(new Entry(
                        word,
                        o.optString("t", ""),
                        o.optString("c", ""),
                        o.optString("l", ""),
                        o.optString("v", ""),
                        o.optLong("ts", 0L),
                        o.optLong("sa", 0L),
                        o.optBoolean("m", false)
                ));
            }
            return out;
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Could not parse saved caption words: " + ex.getMessage());
            return new ArrayList<>();
        }
    }

    public static synchronized int count() {
        return list().size();
    }

    public static synchronized int masteredCount() {
        int n = 0;
        for (Entry e : list()) {
            if (e.mastered()) n++;
        }
        return n;
    }

    public static synchronized boolean contains(String word) {
        String target = normalize(word);
        if (target.isEmpty()) return false;
        for (Entry e : list()) {
            if (normalize(e.word()).equals(target)) return true;
        }
        return false;
    }

    public static synchronized void save(Entry entry) {
        String target = normalize(entry.word());
        if (target.isEmpty()) return;
        List<Entry> current = list();
        current.removeIf(e -> normalize(e.word()).equals(target));
        current.add(0, entry);
        while (current.size() > MAX_ENTRIES) {
            current.remove(current.size() - 1);
        }
        write(current);
    }

    public static synchronized void setMastered(String word, boolean mastered) {
        String target = normalize(word);
        List<Entry> current = list();
        boolean changed = false;
        for (int i = 0; i < current.size(); i++) {
            Entry e = current.get(i);
            if (normalize(e.word()).equals(target) && e.mastered() != mastered) {
                current.set(i, new Entry(e.word(), e.translation(), e.context(), e.language(),
                        e.videoId(), e.timestampMs(), e.savedAtMs(), mastered));
                changed = true;
                break;
            }
        }
        if (changed) write(current);
    }

    public static synchronized void remove(String word) {
        String target = normalize(word);
        List<Entry> current = list();
        current.removeIf(e -> normalize(e.word()).equals(target));
        write(current);
    }

    public static synchronized void clear() {
        Settings.CAPTION_SAVED_WORDS.save("");
    }

    /** Exports saved words as tab-separated lines (word, translation, context) for Anki or spreadsheets. */
    public static synchronized String exportTsv() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : list()) {
            sb.append(cleanTsv(e.word())).append('\t')
                    .append(cleanTsv(e.translation())).append('\t')
                    .append(cleanTsv(e.context())).append('\n');
        }
        return sb.toString();
    }

    /** Exports saved words as readable JSON array. */
    public static synchronized String exportJson() {
        JSONArray arr = new JSONArray();
        for (Entry e : list()) {
            try {
                arr.put(new JSONObject()
                        .put("word", e.word())
                        .put("translation", e.translation())
                        .put("context", e.context())
                        .put("language", e.language())
                        .put("mastered", e.mastered()));
            } catch (JSONException ignored) {}
        }
        try {
            return arr.toString(2);
        } catch (JSONException ignored) {
            return arr.toString();
        }
    }

    private static void write(List<Entry> entries) {
        JSONArray arr = new JSONArray();
        for (Entry e : entries) {
            try {
                arr.put(new JSONObject()
                        .put("w", e.word())
                        .put("t", e.translation())
                        .put("c", e.context())
                        .put("l", e.language())
                        .put("v", e.videoId())
                        .put("ts", e.timestampMs())
                        .put("sa", e.savedAtMs())
                        .put("m", e.mastered()));
            } catch (JSONException ignored) {}
        }
        Settings.CAPTION_SAVED_WORDS.save(arr.toString());
    }

    private static String normalize(String word) {
        return word == null ? "" : word.trim().toLowerCase(Locale.ROOT);
    }

    private static String cleanTsv(String value) {
        return value == null ? "" : value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }
}

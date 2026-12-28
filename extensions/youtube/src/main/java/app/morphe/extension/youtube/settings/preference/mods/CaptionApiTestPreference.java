/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.mods;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.captions.CaptionBlockTranslator;
import app.morphe.extension.youtube.patches.captions.CaptionExternalTranslator;
import app.morphe.extension.youtube.patches.captions.CaptionSession;
import app.morphe.extension.youtube.patches.captions.CaptionTranslateProvider;
import app.morphe.extension.youtube.settings.Settings;

/** Runs a quick live test against the configured translation/AI provider from Settings. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionApiTestPreference extends Preference {
    public CaptionApiTestPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        setSummary(str("morphe_dual_captions_testing_api"));
        CaptionTranslateProvider provider = Settings.CAPTION_TRANSLATE_PROVIDER.get();
        String key = Settings.CAPTION_TRANSLATE_API_KEY.get().trim();
        if (key.isEmpty()) {
            if (provider == CaptionTranslateProvider.DEEPL) key = Settings.TRANSLATE_DEEPL_API_KEY.get().trim();
            else if (provider == CaptionTranslateProvider.OPENROUTER) key = Settings.VOT_OPENROUTER_API_KEY.get().trim();
        }
        String baseUrl = Settings.CAPTION_TRANSLATE_BASE_URL.get().trim();
        if (baseUrl.isEmpty()) baseUrl = provider.defaultBaseUrl();
        String model = Settings.CAPTION_TRANSLATE_MODEL.get().trim();
        if (model.isEmpty()) model = provider.defaultModel();
        final CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                provider,
                key,
                baseUrl,
                model,
                false,
                Settings.CAPTION_TRANSLATE_STYLE.get(),
                Settings.CAPTION_TRANSLATE_CUSTOM_PROMPT.get().trim(),
                Settings.CAPTION_TRANSLATE_TEMPERATURE.get()
        );
        Utils.runOnBackgroundThread(() -> {
            long start = System.nanoTime() / 1_000_000L;
            try {
                String sample = "Hello, welcome to dual subtitles!";
                String translated;
                if (provider == CaptionTranslateProvider.GOOGLE_EDGE) {
                    CaptionBlockTranslator free = new CaptionBlockTranslator(
                            Requester::openConnection, () -> System.nanoTime() / 1_000_000L);
                    CaptionBlockTranslator.Source src = free.forDocument(() -> true);
                    CaptionSession.TranslationBatch batch = src.translateBatch(
                            "en", "ar", List.of(sample), () -> true, () -> true, s -> {});
                    translated = batch.values().get(0);
                    if (translated == null) throw new IllegalStateException("Empty response");
                } else {
                    if (!cfg.isActive()) throw new IllegalStateException("API key or URL is missing");
                    CaptionExternalTranslator ext = new CaptionExternalTranslator(
                            Requester::openConnection, () -> System.nanoTime() / 1_000_000L, () -> cfg);
                    long deadline = (System.nanoTime() / 1_000_000L) + 15_000L;
                    translated = ext.translate(cfg, "en", "ar", List.of(sample), deadline, () -> true, null, null).get(0);
                }
                long ms = (System.nanoTime() / 1_000_000L) - start;
                String msg = "✓ (" + ms + " ms) " + translated;
                Utils.runOnMainThread(() -> {
                    setSummary(msg);
                    Utils.showToastLong(msg);
                });
            } catch (Exception ex) {
                String err = "✕ " + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
                Utils.runOnMainThread(() -> {
                    setSummary(err);
                    Utils.showToastLong(err);
                });
            }
        });
    }
}

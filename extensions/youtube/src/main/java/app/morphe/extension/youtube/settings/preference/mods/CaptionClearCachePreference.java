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

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.captions.CaptionTracks;
import app.morphe.extension.youtube.patches.captions.CaptionWordTranslator;

/** Clears cached instant/AI word &amp; caption translations directly from Settings. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionClearCachePreference extends Preference {
    public CaptionClearCachePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        refresh();
    }

    private void refresh() {
        setSummary(str("morphe_dual_captions_clear_cache") + " (" + CaptionWordTranslator.cacheSize() + ")");
    }

    @Override
    protected void onClick() {
        CaptionWordTranslator.clearCache();
        CaptionTracks.resetCaptionTranslator();
        refresh();
        Utils.showToastShort(str("morphe_dual_captions_cache_cleared"));
    }
}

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

import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch;

/** Live hardware/software decoder status row inside Your Mods → Codecs. */
@SuppressWarnings({"unused", "deprecation"})
public final class CodecStatusPreference extends Preference {
    public CodecStatusPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        refresh();
    }

    private void refresh() {
        String text = DisableVideoCodecsPatch.describeAv1Decoders()
                + "\n" + DisableVideoCodecsPatch.describeAudioDecoders()
                + "\n" + str("morphe_codec_panel_quality_note");
        setSummary(text);
    }

    @Override
    protected void onClick() {
        DisableVideoCodecsPatch.resetCodecCache();
        refresh();
    }
}

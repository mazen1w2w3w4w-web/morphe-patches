/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.mods;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch;
import app.morphe.extension.youtube.patches.captions.CaptionAnimationStyle;
import app.morphe.extension.youtube.settings.Settings;

/** One-tap confirmation preference to disable all custom Your Mods features and return to stock Morphe behavior. */
@SuppressWarnings({"unused", "deprecation"})
public final class DisableAllModsPreference extends Preference {
    public DisableAllModsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        new AlertDialog.Builder(getContext())
                .setTitle(str("morphe_disable_all_mods_title"))
                .setMessage(str("morphe_disable_all_mods_confirm"))
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    Settings.YOUR_MODS_CAPTIONS_ENABLED.save(false);
                    Settings.DUAL_CAPTIONS_ENABLED.save(false);
                    Settings.DUAL_CAPTIONS_BUTTON.save(false);
                    Settings.FORCE_DUAL_TRANSLATION.save(false);
                    Settings.UNIFIED_SHORTS_CAPTIONS.save(false);
                    Settings.CAPTION_WORD_TAP_ENABLED.save(false);
                    Settings.CAPTION_ANIM_STYLE.save(CaptionAnimationStyle.NONE);
                    Settings.VIDEO_CODEC.save(DisableVideoCodecsPatch.VideoCodec.DEFAULT);
                    Settings.FORCE_AV1_CODEC.save(false);
                    Settings.FORCE_AV1_STRICT.save(false);
                    Settings.AUDIO_CODEC.save(DisableVideoCodecsPatch.AudioCodec.DEFAULT);
                    Settings.FORCE_OPUS_AUDIO.save(false);
                    Settings.DISABLE_HEAVY_AUDIO.save(false);
                    Settings.DATA_USAGE_TRACKING_ENABLED.save(false);
                    DisableVideoCodecsPatch.resetCodecCache();
                    Utils.showToastLong(str("morphe_disable_all_mods_done"));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}

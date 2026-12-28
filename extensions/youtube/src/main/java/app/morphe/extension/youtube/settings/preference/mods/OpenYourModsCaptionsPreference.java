/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.mods;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.settings.YouTubeActivityHook;

/** Shortcut row on upstream Captions screen jumping straight to Your Mods -> Dual Captions. */
@SuppressWarnings({"unused", "deprecation"})
public final class OpenYourModsCaptionsPreference extends Preference {
    public OpenYourModsCaptionsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        YouTubeActivityHook.openSettings(getContext(), "morphe_your_mods_captions_screen");
    }
}

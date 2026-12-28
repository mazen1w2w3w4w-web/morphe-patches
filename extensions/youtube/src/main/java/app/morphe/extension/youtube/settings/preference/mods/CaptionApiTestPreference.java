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
import app.morphe.extension.youtube.patches.captions.DualCaptionsPanel;

/** Runs a quick live test against the configured translation/AI provider from Settings. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionApiTestPreference extends Preference {
    public CaptionApiTestPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        setSummary(str("morphe_dual_captions_testing_api"));
        DualCaptionsPanel.testProviderAsync(msg -> {
            setSummary(msg);
            Utils.showToastLong(msg);
        });
    }
}

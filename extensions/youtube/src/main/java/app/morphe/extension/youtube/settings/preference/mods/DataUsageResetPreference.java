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
import app.morphe.extension.youtube.patches.DataUsageTracker;

/** Resets all tracked internet usage statistics after confirmation. */
@SuppressWarnings({"unused", "deprecation"})
public final class DataUsageResetPreference extends Preference {
    public DataUsageResetPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        new AlertDialog.Builder(getContext())
                .setTitle(str("morphe_usage_reset_btn"))
                .setMessage(str("morphe_usage_reset_confirm"))
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    DataUsageTracker.resetAll();
                    Utils.showToastShort(str("morphe_usage_reset_done"));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}

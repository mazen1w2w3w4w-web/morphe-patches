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

import app.morphe.extension.youtube.patches.DataUsageLedger;
import app.morphe.extension.youtube.patches.DataUsageReportDialog;
import app.morphe.extension.youtube.patches.DataUsageTracker;

/** Live summary row inside Your Mods -> Data Usage ("استهلاكك"); opens full report dialog. */
@SuppressWarnings({"unused", "deprecation"})
public final class DataUsageSummaryPreference extends Preference {
    public DataUsageSummaryPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        refresh();
    }

    public void refresh() {
        DataUsageLedger l = DataUsageTracker.sampleAndGet(false);
        String today = DataUsageTracker.todayIso();
        String month = today.length() >= 7 ? today.substring(0, 7) : today;
        DataUsageLedger.DayBucket t = l.today(today);
        setSummary(str("morphe_usage_today_total") + ": " + DataUsageLedger.formatBytes(t.total())
                + " (W: " + DataUsageLedger.formatBytes(t.wifiTotal())
                + " · M: " + DataUsageLedger.formatBytes(t.mobileTotal()) + ")\n"
                + str("morphe_usage_month") + ": " + DataUsageLedger.formatBytes(l.totalForMonth(month))
                + " · " + str("morphe_usage_all_time") + ": " + DataUsageLedger.formatBytes(l.allTimeTotal()));
    }

    @Override
    protected void onClick() {
        DataUsageReportDialog.show(getContext());
        refresh();
    }
}

/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DataUsageLedgerTest {

    @Test
    public void baselineThenWifiAndMobileDeltasAggregateCorrectly() {
        DataUsageLedger ledger = new DataUsageLedger();
        assertEquals(0L, ledger.recordSample("2026-12-28", 1_000_000L, 100_000L, false));
        assertEquals(550_000L, ledger.recordSample("2026-12-28", 1_500_000L, 150_000L, false));
        assertEquals(220_000L, ledger.recordSample("2026-12-28", 1_700_000L, 170_000L, true));

        DataUsageLedger.DayBucket today = ledger.today("2026-12-28");
        assertEquals(550_000L, today.wifiTotal());
        assertEquals(220_000L, today.mobileTotal());
        assertEquals(770_000L, today.total());
        assertEquals(770_000L, ledger.sessionTotal());
        assertEquals(770_000L, ledger.allTimeTotal());
    }

    @Test
    public void handlesDeviceRebootCounterResetWithoutNegativeDelta() {
        DataUsageLedger ledger = new DataUsageLedger();
        ledger.recordSample("2026-12-28", 5_000_000L, 500_000L, false);
        assertEquals(110_000L, ledger.recordSample("2026-12-28", 100_000L, 10_000L, true));
        assertEquals(110_000L, ledger.allMobileTotal());
    }

    @Test
    public void ignoresUnsupportedCountersAndTriggersMonthlyAlertsOnce() {
        DataUsageLedger ledger = new DataUsageLedger();
        assertEquals(0L, ledger.recordSample("2026-12-28", -1L, -1L, true));
        ledger.recordSample("2026-12-28", 0L, 0L, true);
        // 85 MB mobile against 100 MB limit -> triggers 80% alert once
        long mb = 1024L * 1024L;
        ledger.recordSample("2026-12-28", 85L * mb, 0L, true);
        assertEquals(80, ledger.checkMonthlyAlert("2026-12-28", 100L));
        assertEquals(0, ledger.checkMonthlyAlert("2026-12-28", 100L));
        // 105 MB mobile -> triggers 100% alert once
        ledger.recordSample("2026-12-28", 105L * mb, 0L, true);
        assertEquals(100, ledger.checkMonthlyAlert("2026-12-28", 100L));
        assertEquals(0, ledger.checkMonthlyAlert("2026-12-28", 100L));
    }

    @Test
    public void serializeRoundTripAndFormattingWork() {
        DataUsageLedger ledger = new DataUsageLedger();
        ledger.recordSample("2026-12-27", 1000L, 0L, false);
        ledger.recordSample("2026-12-27", 1000L + 2_097_152L, 0L, false);
        ledger.recordSample("2026-12-28", 1000L + 3_145_728L, 0L, true);
        String raw = ledger.serialize();
        DataUsageLedger restored = DataUsageLedger.deserialize(raw);
        assertEquals(ledger.allTimeTotal(), restored.allTimeTotal());
        assertEquals(ledger.allMobileTotal(), restored.allMobileTotal());
        assertEquals(2, restored.recentDays(7).size());
        assertEquals("2.00 MB", DataUsageLedger.formatBytes(2_097_152L));
        assertTrue(restored.formatReportText("2026-12-28").contains("2026-12-28"));
    }

    @Test
    public void prunesHistoryBeyondMaxDays() {
        DataUsageLedger ledger = new DataUsageLedger();
        ledger.recordSample("2026-01-01", 0L, 0L, false);
        long cur = 0L;
        for (int i = 1; i <= 35; i++) {
            cur += 1000L;
            String date = String.format("2026-01-%02d", Math.min(i, 31));
            if (i > 31) date = String.format("2026-02-%02d", i - 31);
            ledger.recordSample(date, cur, 0L, false);
        }
        assertEquals(DataUsageLedger.MAX_DAYS, ledger.recentDays(60).size());
    }
}

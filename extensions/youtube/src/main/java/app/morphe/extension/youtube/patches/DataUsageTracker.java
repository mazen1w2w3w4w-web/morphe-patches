/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.net.TrafficStats;
import android.os.Process;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Ultra-lightweight wrapper around Android's {@link TrafficStats} UID counters.
 * Uses zero background threads/timers: samples lazily on video change, throttled button refresh
 * (every 30s), or when the user opens the usage page / quick sheet.
 */
public final class DataUsageTracker {
    private static final long SAMPLE_THROTTLE_MS = 30_000L;
    private static final long PERSIST_MIN_BYTES = 16L * 1024L;

    private static volatile DataUsageLedger ledger;
    private static volatile long lastSampleElapsedMs;
    private static volatile long pendingPersistBytes;

    private DataUsageTracker() {}

    public static String todayIso() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    private static DataUsageLedger ensureLedger() {
        DataUsageLedger l = ledger;
        if (l == null) {
            synchronized (DataUsageTracker.class) {
                l = ledger;
                if (l == null) {
                    l = DataUsageLedger.deserialize(Settings.DATA_USAGE_LEDGER_JSON.get());
                    ledger = l;
                }
            }
        }
        return l;
    }

    /** Fast throttled sample safe to call from UI paths (1 clock check in the common case). */
    public static void maybeSample() {
        if (!Settings.DATA_USAGE_TRACKING_ENABLED.get()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastSampleElapsedMs < SAMPLE_THROTTLE_MS) return;
        lastSampleElapsedMs = now;
        Utils.runOnBackgroundThread(() -> sampleNow(false));
    }

    /** Samples immediately on a background thread (e.g., when switching videos). */
    public static void sampleOnVideoChange() {
        if (!Settings.DATA_USAGE_TRACKING_ENABLED.get()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastSampleElapsedMs < 5_000L) return;
        lastSampleElapsedMs = now;
        Utils.runOnBackgroundThread(() -> sampleNow(false));
    }

    /** Samples synchronously and flushes immediately (used when opening usage reports). */
    public static DataUsageLedger sampleAndGet(boolean flush) {
        sampleNow(flush);
        return ensureLedger();
    }

    public static void resetAll() {
        int uid = Process.myUid();
        long rx = safeRx(uid);
        long tx = safeTx(uid);
        DataUsageLedger l = ensureLedger();
        l.reset(rx, tx);
        pendingPersistBytes = 0L;
        lastSampleElapsedMs = SystemClock.elapsedRealtime();
        Settings.DATA_USAGE_LEDGER_JSON.save(l.serialize());
    }

    public static String compactTodaySummary() {
        DataUsageLedger l = ensureLedger();
        DataUsageLedger.DayBucket t = l.today(todayIso());
        return DataUsageLedger.formatBytes(t.total())
                + " (M: " + DataUsageLedger.formatBytes(t.mobileTotal()) + ")";
    }

    private static void sampleNow(boolean forceFlush) {
        if (!Settings.DATA_USAGE_TRACKING_ENABLED.get()) return;
        try {
            int uid = Process.myUid();
            long rx = safeRx(uid);
            long tx = safeTx(uid);
            if (rx < 0L || tx < 0L) return;
            boolean isMobile = Utils.getNetworkType() == Utils.NetworkType.MOBILE;
            String today = todayIso();
            DataUsageLedger l = ensureLedger();
            long delta = l.recordSample(today, rx, tx, isMobile);
            pendingPersistBytes += delta;
            if (forceFlush || pendingPersistBytes >= PERSIST_MIN_BYTES) {
                pendingPersistBytes = 0L;
                Settings.DATA_USAGE_LEDGER_JSON.save(l.serialize());
            }
            if (isMobile) {
                int limitMb = Settings.DATA_USAGE_MOBILE_LIMIT_MB.get();
                int alert = l.checkMonthlyAlert(today, limitMb);
                if (alert > 0) {
                    Settings.DATA_USAGE_LEDGER_JSON.save(l.serialize());
                    Utils.showToastLong(alert >= 100
                            ? "⚠ وصلت 100% من حد باقة الموبايل الشهري (" + limitMb + " MB)"
                            : "⚠ وصلت 80% من حد باقة الموبايل الشهري (" + limitMb + " MB)");
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "DataUsageTracker sample failure: " + ex.getMessage());
        }
    }

    private static long safeRx(int uid) {
        try { return TrafficStats.getUidRxBytes(uid); } catch (Exception e) { return -1L; }
    }

    private static long safeTx(int uid) {
        try { return TrafficStats.getUidTxBytes(uid); } catch (Exception e) { return -1L; }
    }
}

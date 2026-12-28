/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java, ultra-lightweight data usage ledger backed by delta snapshots from TrafficStats.
 * Keeps up to 30 daily buckets (Wi-Fi vs Mobile Rx/Tx), totals, and alert flags.
 * Uses zero Android dependencies so it is fully unit-testable.
 */
public final class DataUsageLedger {
    public static final int MAX_DAYS = 30;

    public static final class DayBucket {
        public final String date; // YYYY-MM-DD
        public long wifiRx;
        public long wifiTx;
        public long mobileRx;
        public long mobileTx;

        public DayBucket(String date, long wifiRx, long wifiTx, long mobileRx, long mobileTx) {
            this.date = date;
            this.wifiRx = Math.max(0L, wifiRx);
            this.wifiTx = Math.max(0L, wifiTx);
            this.mobileRx = Math.max(0L, mobileRx);
            this.mobileTx = Math.max(0L, mobileTx);
        }

        public long wifiTotal() { return wifiRx + wifiTx; }
        public long mobileTotal() { return mobileRx + mobileTx; }
        public long total() { return wifiTotal() + mobileTotal(); }
    }

    private final Map<String, DayBucket> days = new LinkedHashMap<>();
    private long lastRawRx = -1L;
    private long lastRawTx = -1L;
    private long allWifiRx;
    private long allWifiTx;
    private long allMobileRx;
    private long allMobileTx;
    private transient long sessionRx;
    private transient long sessionTx;
    private String lastAlertMonth = "";
    private int lastAlertPercent;

    /**
     * Records a raw cumulative UID byte counter sample.
     * Handles device reboots safely (if {@code raw < lastRaw}, treats {@code raw} as new delta).
     *
     * @return total delta bytes added (0 for the very first baseline sample or unsupported counters).
     */
    public synchronized long recordSample(String todayIso, long rawRx, long rawTx, boolean isMobile) {
        if (rawRx < 0L || rawTx < 0L) return 0L;
        if (lastRawRx < 0L || lastRawTx < 0L) {
            // Baseline snapshot only: avoid attributing pre-install traffic.
            lastRawRx = rawRx;
            lastRawTx = rawTx;
            return 0L;
        }
        long dRx = rawRx >= lastRawRx ? rawRx - lastRawRx : rawRx;
        long dTx = rawTx >= lastRawTx ? rawTx - lastRawTx : rawTx;
        lastRawRx = rawRx;
        lastRawTx = rawTx;

        long delta = dRx + dTx;
        if (delta <= 0L) return 0L;

        sessionRx += dRx;
        sessionTx += dTx;

        DayBucket bucket = getOrCreate(todayIso);
        if (isMobile) {
            bucket.mobileRx += dRx;
            bucket.mobileTx += dTx;
            allMobileRx += dRx;
            allMobileTx += dTx;
        } else {
            bucket.wifiRx += dRx;
            bucket.wifiTx += dTx;
            allWifiRx += dRx;
            allWifiTx += dTx;
        }
        prune();
        return delta;
    }

    /** Returns alert level (80 or 100) if monthly mobile data just crossed threshold, else 0. */
    public synchronized int checkMonthlyAlert(String todayIso, long limitMb) {
        if (limitMb <= 0L || todayIso == null || todayIso.length() < 7) return 0;
        String month = todayIso.substring(0, 7);
        if (!month.equals(lastAlertMonth)) {
            lastAlertMonth = month;
            lastAlertPercent = 0;
        }
        long used = mobileForMonth(month);
        long limitBytes = limitMb * 1024L * 1024L;
        int pct = (int) ((used * 100L) / Math.max(1L, limitBytes));
        if (pct >= 100 && lastAlertPercent < 100) {
            lastAlertPercent = 100;
            return 100;
        }
        if (pct >= 80 && lastAlertPercent < 80) {
            lastAlertPercent = 80;
            return 80;
        }
        return 0;
    }

    public synchronized DayBucket today(String todayIso) {
        DayBucket b = days.get(todayIso);
        return b == null ? new DayBucket(todayIso, 0, 0, 0, 0)
                : new DayBucket(b.date, b.wifiRx, b.wifiTx, b.mobileRx, b.mobileTx);
    }

    public synchronized List<DayBucket> recentDays(int maxCount) {
        List<String> keys = new ArrayList<>(days.keySet());
        Collections.sort(keys, Collections.reverseOrder());
        List<DayBucket> out = new ArrayList<>();
        for (int i = 0; i < keys.size() && i < maxCount; i++) {
            DayBucket b = days.get(keys.get(i));
            if (b != null) out.add(new DayBucket(b.date, b.wifiRx, b.wifiTx, b.mobileRx, b.mobileTx));
        }
        return out;
    }

    public synchronized long last7DaysTotal() {
        long sum = 0L;
        for (DayBucket b : recentDays(7)) sum += b.total();
        return sum;
    }

    public synchronized long mobileForMonth(String yyyyMm) {
        long sum = 0L;
        for (DayBucket b : days.values()) {
            if (b.date.startsWith(yyyyMm)) sum += b.mobileTotal();
        }
        return sum;
    }

    public synchronized long totalForMonth(String yyyyMm) {
        long sum = 0L;
        for (DayBucket b : days.values()) {
            if (b.date.startsWith(yyyyMm)) sum += b.total();
        }
        return sum;
    }

    public synchronized long allWifiTotal() { return allWifiRx + allWifiTx; }
    public synchronized long allMobileTotal() { return allMobileRx + allMobileTx; }
    public synchronized long allTimeTotal() { return allWifiTotal() + allMobileTotal(); }
    public synchronized long sessionTotal() { return sessionRx + sessionTx; }
    public synchronized long sessionRx() { return sessionRx; }
    public synchronized long sessionTx() { return sessionTx; }

    public synchronized void reset(long currentRawRx, long currentRawTx) {
        days.clear();
        allWifiRx = allWifiTx = allMobileRx = allMobileTx = 0L;
        sessionRx = sessionTx = 0L;
        lastAlertMonth = "";
        lastAlertPercent = 0;
        lastRawRx = currentRawRx >= 0L ? currentRawRx : -1L;
        lastRawTx = currentRawTx >= 0L ? currentRawTx : -1L;
    }

    /** Ultra-compact pipe/semicolon text serialization (smaller & faster than org.json in unit tests). */
    public synchronized String serialize() {
        StringBuilder sb = new StringBuilder(256);
        sb.append("v1|")
                .append(lastRawRx).append(',')
                .append(lastRawTx).append(',')
                .append(allWifiRx).append(',')
                .append(allWifiTx).append(',')
                .append(allMobileRx).append(',')
                .append(allMobileTx).append(',')
                .append(lastAlertMonth).append(',')
                .append(lastAlertPercent);
        List<String> keys = new ArrayList<>(days.keySet());
        Collections.sort(keys);
        for (String k : keys) {
            DayBucket b = days.get(k);
            if (b == null) continue;
            sb.append('|').append(b.date).append(',')
                    .append(b.wifiRx).append(',')
                    .append(b.wifiTx).append(',')
                    .append(b.mobileRx).append(',')
                    .append(b.mobileTx);
        }
        return sb.toString();
    }

    public static DataUsageLedger deserialize(String raw) {
        DataUsageLedger ledger = new DataUsageLedger();
        if (raw == null || raw.isEmpty() || !raw.startsWith("v1|")) return ledger;
        try {
            String[] parts = raw.split("\\|");
            if (parts.length < 2) return ledger;
            String[] hdr = parts[1].split(",", -1);
            if (hdr.length >= 6) {
                ledger.lastRawRx = Long.parseLong(hdr[0]);
                ledger.lastRawTx = Long.parseLong(hdr[1]);
                ledger.allWifiRx = Long.parseLong(hdr[2]);
                ledger.allWifiTx = Long.parseLong(hdr[3]);
                ledger.allMobileRx = Long.parseLong(hdr[4]);
                ledger.allMobileTx = Long.parseLong(hdr[5]);
                if (hdr.length >= 8) {
                    ledger.lastAlertMonth = hdr[6];
                    ledger.lastAlertPercent = Integer.parseInt(hdr[7]);
                }
            }
            for (int i = 2; i < parts.length; i++) {
                String[] d = parts[i].split(",", -1);
                if (d.length >= 5) {
                    ledger.days.put(d[0], new DayBucket(
                            d[0],
                            Long.parseLong(d[1]),
                            Long.parseLong(d[2]),
                            Long.parseLong(d[3]),
                            Long.parseLong(d[4])));
                }
            }
            ledger.prune();
        } catch (RuntimeException ignored) {
            return new DataUsageLedger();
        }
        return ledger;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0L) bytes = 0L;
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, mb < 10 ? "%.2f MB" : "%.1f MB", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    public synchronized String formatReportText(String todayIso) {
        String month = todayIso.length() >= 7 ? todayIso.substring(0, 7) : todayIso;
        DayBucket t = today(todayIso);
        StringBuilder sb = new StringBuilder(256);
        sb.append("YouTube Data Usage Report (").append(todayIso).append(")\n");
        sb.append("Today: ").append(formatBytes(t.total()))
                .append(" (Wi-Fi ").append(formatBytes(t.wifiTotal()))
                .append(" | Mobile ").append(formatBytes(t.mobileTotal())).append(")\n");
        sb.append("Session: ").append(formatBytes(sessionTotal()))
                .append(" (↓ ").append(formatBytes(sessionRx))
                .append(" | ↑ ").append(formatBytes(sessionTx)).append(")\n");
        sb.append("Last 7 days: ").append(formatBytes(last7DaysTotal())).append('\n');
        sb.append("Month (").append(month).append("): ").append(formatBytes(totalForMonth(month)))
                .append(" (Mobile ").append(formatBytes(mobileForMonth(month))).append(")\n");
        sb.append("All-time: ").append(formatBytes(allTimeTotal()))
                .append(" (Wi-Fi ").append(formatBytes(allWifiTotal()))
                .append(" | Mobile ").append(formatBytes(allMobileTotal())).append(")\n\n");
        for (DayBucket b : recentDays(14)) {
            sb.append(b.date).append(": ").append(formatBytes(b.total()))
                    .append(" [W ").append(formatBytes(b.wifiTotal()))
                    .append(" / M ").append(formatBytes(b.mobileTotal())).append("]\n");
        }
        return sb.toString().trim();
    }

    private DayBucket getOrCreate(String date) {
        DayBucket b = days.get(date);
        if (b == null) {
            b = new DayBucket(date, 0L, 0L, 0L, 0L);
            days.put(date, b);
        }
        return b;
    }

    private void prune() {
        while (days.size() > MAX_DAYS) {
            List<String> keys = new ArrayList<>(days.keySet());
            Collections.sort(keys);
            days.remove(keys.get(0));
        }
    }
}

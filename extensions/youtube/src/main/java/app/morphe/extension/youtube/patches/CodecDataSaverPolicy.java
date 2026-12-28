/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Pure-Java policy for codec priority, AV1 software forcing with automatic fallback
 * to VP9/AVC when a video lacks AV1, data-saver resolution caps, and rough MB/hour estimates.
 */
public final class CodecDataSaverPolicy {
    public static final String MIMETYPE_AV1 = "video/av01";
    public static final String MIMETYPE_VP9 = "video/x-vnd.on2.vp9";
    public static final String MIMETYPE_AVC = "video/avc";

    public enum DataSaverProfile {
        /** No automatic resolution cap. */
        MAX_QUALITY(0),
        /** Caps playback up to 720p. */
        BALANCED(720),
        /** Caps playback up to 480p and disables HDR when enabled. */
        DATA_SAVER(480),
        /** Caps playback up to 360p and disables HDR for maximum savings. */
        ULTRA_SAVER(360);

        public final int maxResolution;

        DataSaverProfile(int maxResolution) {
            this.maxResolution = maxResolution;
        }

        public boolean savesHdr() {
            return this == DATA_SAVER || this == ULTRA_SAVER;
        }
    }

    private CodecDataSaverPolicy() {}

    /**
     * Returns tri-state codec override for YouTube's capability check:
     * {@code 1} = force allow (even without hardware decoder),
     * {@code 0} = force block,
     * {@code -1} = let YouTube decide normally (allows graceful fallback).
     */
    public static int resolveCodecOverride(
            DisableVideoCodecsPatch.VideoCodec codec,
            @Nullable String mimeType,
            boolean forceAv1,
            boolean strictAv1
    ) {
        if (mimeType == null) return -1;
        String mime = mimeType.toLowerCase(Locale.ROOT);
        boolean isAv1 = MIMETYPE_AV1.equals(mime) || mime.contains("av01");
        boolean isVp9 = MIMETYPE_VP9.equals(mime) || mime.contains("vp9") || mime.contains("vp09");
        boolean isAvc = MIMETYPE_AVC.equals(mime) || mime.contains("avc1");

        if (codec == DisableVideoCodecsPatch.VideoCodec.SMART_SAVE) {
            // Try AV1 first for lowest bitrate/data; never block VP9/AVC so every video plays.
            if (isAv1) return 1;
            return strictAv1 && (isVp9 || isAvc) ? 0 : -1;
        }
        if (codec == DisableVideoCodecsPatch.VideoCodec.AV1 || (forceAv1 && codec == DisableVideoCodecsPatch.VideoCodec.DEFAULT)) {
            if (isAv1) return 1;
            if (strictAv1 && (isVp9 || isAvc)) return 0;
            return -1;
        }
        if (isAv1) {
            if (forceAv1) return 1;
            if (codec == DisableVideoCodecsPatch.VideoCodec.VP9 || codec == DisableVideoCodecsPatch.VideoCodec.AVC) {
                return 0;
            }
            return -1;
        }
        if (codec == DisableVideoCodecsPatch.VideoCodec.AVC && isVp9) {
            return 0;
        }
        return -1;
    }

    /**
     * Applies the data-saver ceiling to a configured resolution (-2 = automatic).
     */
    public static int effectiveQualityCap(
            int configuredResolution,
            DataSaverProfile profile,
            int explicitCapRes,
            boolean isMobile,
            boolean mobileOnlySaver
    ) {
        boolean saverActive = !mobileOnlySaver || isMobile;
        int cap = 0;
        if (saverActive) {
            if (explicitCapRes > 0) {
                cap = explicitCapRes;
            } else if (profile != null && profile.maxResolution > 0) {
                cap = profile.maxResolution;
            }
        }
        if (cap <= 0) return configuredResolution;
        if (configuredResolution <= 0) return cap;
        return Math.min(configuredResolution, cap);
    }

    /**
     * Approximate data consumption (MB per hour) for common YouTube resolutions and codecs.
     * Useful for showing users realistic savings in the Codec & Data Saver panel.
     */
    public static int estimateMbPerHour(int resolution, String codec, boolean hdr) {
        int res = resolution <= 0 ? 1080 : resolution;
        int baseAvc;
        if (res <= 144) baseAvc = 90;
        else if (res <= 240) baseAvc = 180;
        else if (res <= 360) baseAvc = 320;
        else if (res <= 480) baseAvc = 540;
        else if (res <= 720) baseAvc = 900;
        else if (res <= 1080) baseAvc = 1350;
        else if (res <= 1440) baseAvc = 2700;
        else baseAvc = 5200;

        String c = codec == null ? "" : codec.toUpperCase(Locale.ROOT);
        double factor;
        if (c.contains("AV1") || c.contains("SMART_SAVE")) factor = 0.56;
        else if (c.contains("VP9")) factor = 0.72;
        else if (c.contains("AVC")) factor = 1.0;
        else factor = 0.78;

        double hdrBoost = hdr ? 1.25 : 1.0;
        return Math.max(50, (int) Math.round(baseAvc * factor * hdrBoost));
    }

    /** Estimated percentage saved compared to AVC 1080p SDR baseline (1350 MB/h). */
    public static int estimateSavingsPercent(int resolution, String codec, boolean hdr) {
        int est = estimateMbPerHour(resolution, codec, hdr);
        int pct = (int) Math.round((1.0 - (est / 1350.0)) * 100.0);
        return Math.max(0, Math.min(95, pct));
    }
}

/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Pure-Java policy for Video &amp; Audio codec priority:
 * <ul>
 *     <li>Video "Most Efficient" (SMART_SAVE): AV1 (force software) → VP9 → AVC fallback</li>
 *     <li>Audio "Most Efficient" (SMART_SAVE): Opus → HE-AAC/AAC fallback</li>
 *     <li>Optional blocking of heavy surround/lossless audio (AC-3, E-AC-3, FLAC)</li>
 * </ul>
 * Video resolution stays completely managed by Morphe's official Remember video quality patch.
 */
public final class CodecDataSaverPolicy {
    public static final String MIMETYPE_AV1 = "video/av01";
    public static final String MIMETYPE_VP9 = "video/x-vnd.on2.vp9";
    public static final String MIMETYPE_AVC = "video/avc";

    public static final String MIMETYPE_OPUS = "audio/opus";
    public static final String MIMETYPE_MP4A = "audio/mp4a-latm";

    private CodecDataSaverPolicy() {}

    /** Video-only convenience overload kept for existing callers/tests. */
    public static int resolveCodecOverride(
            DisableVideoCodecsPatch.VideoCodec codec,
            @Nullable String mimeType,
            boolean forceAv1,
            boolean strictAv1
    ) {
        return resolveCodecOverride(
                codec,
                DisableVideoCodecsPatch.AudioCodec.DEFAULT,
                mimeType,
                forceAv1,
                strictAv1,
                false,
                false
        );
    }

    /**
     * Returns tri-state codec override for YouTube's capability check (video + audio MIME types):
     * {@code 1} = force allow (even without hardware decoder),
     * {@code 0} = force block,
     * {@code -1} = let YouTube decide normally (allows graceful fallback).
     */
    public static int resolveCodecOverride(
            DisableVideoCodecsPatch.VideoCodec videoCodec,
            DisableVideoCodecsPatch.AudioCodec audioCodec,
            @Nullable String mimeType,
            boolean forceAv1,
            boolean strictAv1,
            boolean forceOpus,
            boolean disableHeavyAudio
    ) {
        if (mimeType == null) return -1;
        String mime = mimeType.toLowerCase(Locale.ROOT);

        // --- Video codecs ---
        if (mime.startsWith("video/") || mime.contains("av01") || mime.contains("vp9")
                || mime.contains("vp09") || mime.contains("avc1")) {
            boolean isAv1 = MIMETYPE_AV1.equals(mime) || mime.contains("av01");
            boolean isVp9 = MIMETYPE_VP9.equals(mime) || mime.contains("vp9") || mime.contains("vp09");
            boolean isAvc = MIMETYPE_AVC.equals(mime) || mime.contains("avc1");

            if (videoCodec == DisableVideoCodecsPatch.VideoCodec.SMART_SAVE) {
                if (isAv1) return 1;
                return strictAv1 && (isVp9 || isAvc) ? 0 : -1;
            }
            if (videoCodec == DisableVideoCodecsPatch.VideoCodec.AV1
                    || (forceAv1 && videoCodec == DisableVideoCodecsPatch.VideoCodec.DEFAULT)) {
                if (isAv1) return 1;
                if (strictAv1 && (isVp9 || isAvc)) return 0;
                return -1;
            }
            if (isAv1) {
                if (forceAv1) return 1;
                if (videoCodec == DisableVideoCodecsPatch.VideoCodec.VP9
                        || videoCodec == DisableVideoCodecsPatch.VideoCodec.AVC) {
                    return 0;
                }
                return -1;
            }
            if (videoCodec == DisableVideoCodecsPatch.VideoCodec.AVC && isVp9) {
                return 0;
            }
            return -1;
        }

        // --- Audio codecs ---
        if (mime.startsWith("audio/") || mime.contains("opus") || mime.contains("mp4a")
                || mime.contains("ac-3") || mime.contains("ec-3") || mime.contains("eac3")
                || mime.contains("ac3") || mime.contains("flac")) {
            boolean isHeavy = mime.contains("eac3") || mime.contains("ec-3")
                    || mime.contains("ac3") || mime.contains("ac-3") || mime.contains("flac");
            if (isHeavy && disableHeavyAudio) return 0;

            boolean isOpus = MIMETYPE_OPUS.equals(mime) || mime.contains("opus");
            boolean isAac = MIMETYPE_MP4A.equals(mime) || mime.contains("mp4a") || mime.contains("aac");

            if (audioCodec == DisableVideoCodecsPatch.AudioCodec.SMART_SAVE
                    || audioCodec == DisableVideoCodecsPatch.AudioCodec.OPUS
                    || (forceOpus && audioCodec == DisableVideoCodecsPatch.AudioCodec.DEFAULT)) {
                if (isOpus) return 1;
                return -1; // Always allow AAC fallback when Opus is missing.
            }
            if (audioCodec == DisableVideoCodecsPatch.AudioCodec.AAC) {
                if (isOpus) return 0;
                if (isAac) return -1;
            }
        }
        return -1;
    }

    /**
     * Approximate data consumption (MB per hour) for common YouTube resolutions and video codecs.
     * Read-only informational estimate only (never changes video quality).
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

    /** Rough audio MB/hour estimate for Opus vs AAC vs surround. */
    public static int estimateAudioMbPerHour(String audioCodec) {
        if (audioCodec == null) return 56;
        String c = audioCodec.toUpperCase(Locale.ROOT);
        if (c.contains("SMART_SAVE") || c.contains("OPUS")) return 48; // ~110-128 kbps typical Opus / lower on speech
        if (c.contains("AAC")) return 58; // ~128-160 kbps AAC
        return 56;
    }
}

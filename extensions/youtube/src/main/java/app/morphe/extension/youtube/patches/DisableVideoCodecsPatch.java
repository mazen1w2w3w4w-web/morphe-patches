/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2634
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.view.Display;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation", "RedundantSuppression"})
public class DisableVideoCodecsPatch {

    public enum VideoCodec {
        DEFAULT,
        AV1,
        VP9,
        AVC
    }

    /**
     * Same as MediaFormat.MIMETYPE_VIDEO_AV1, which is only available with Android 10 and newer.
     */
    private static final String MIMETYPE_VIDEO_AV1 = "video/av01";
    private static final String MIMETYPE_VIDEO_VP9 = "video/x-vnd.on2.vp9";
    private static final String MIMETYPE_VIDEO_AVC = "video/avc";

    /**
     * Resolved on first use and not in a static initializer, because the default value of
     * {@link Settings#VIDEO_CODEC} comes from this class.
     */
    @Nullable
    private static volatile VideoCodec videoCodec;

    private static final int[] EMPTY_ARRAY_INT = new int[0];

    /**
     * HDR types YouTube checks via {@link Display.HdrCapabilities#getSupportedHdrTypes()}.
     * HLG is the type HyperOS often omits even when the decoder can play YouTube HDR.
     */
    private static final int[] HDR_TYPES = getHdrTypes();

    /**
     * @return Equivalent of Display.HdrCapabilities.HDR_TYPES
     */
    private static int[] getHdrTypes() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return new int[]{
                    Display.HdrCapabilities.HDR_TYPE_HLG,
                    Display.HdrCapabilities.HDR_TYPE_HDR10,
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS,
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
            };
        }

        return new int[]{
                Display.HdrCapabilities.HDR_TYPE_HLG,
                Display.HdrCapabilities.HDR_TYPE_HDR10,
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
        };
    }

    /**
     * Injection point.
     */
    public static int[] overrideSupportedHdrTypes(Display.HdrCapabilities capabilities) {
        if (Settings.DISABLE_HDR_VIDEO.get()) {
            return EMPTY_ARRAY_INT;
        }

        int[] original = capabilities == null
                ? EMPTY_ARRAY_INT
                : capabilities.getSupportedHdrTypes();
        if (!Settings.FORCE_HDR_VIDEO.get()) {
            return original;
        }

        return unionHdrTypes(original);
    }

    private static int[] unionHdrTypes(int[] original) {
        if (original.length == 0) {
            return HDR_TYPES.clone();
        }

        int missingCount = 0;
        for (int forced : HDR_TYPES) {
            if (!containsHdrType(original, forced)) {
                missingCount++;
            }
        }
        if (missingCount == 0) {
            return original;
        }

        int[] result = new int[original.length + missingCount];
        System.arraycopy(original, 0, result, 0, original.length);
        int index = original.length;
        for (int forced : HDR_TYPES) {
            if (!containsHdrType(original, forced)) {
                result[index++] = forced;
            }
        }
        return result;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean containsHdrType(int[] types, int type) {
        for (int existing : types) {
            if (existing == type) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If AVC can be forced, which needs spoofing to be off or a spoof client that has AVC formats.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean isAvcAvailable() {
        return !SpoofVideoStreamsPatch.isPatchIncluded()
                || !SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.get() || List.of(
                ClientType.ANDROID_CREATOR,
                ClientType.ANDROID_VR_DASH,
                ClientType.ANDROID_VR_SABR,
                ClientType.ANDROID_VR_EXPERIMENTAL,
                ClientType.VISIONOS_1_02).contains(Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get());
    }

    /**
     * @return Human-readable AV1 decoder summary for the settings screen.
     */
    public static String describeAv1Decoders() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return "Android < 10: SW fallback (dav1d/libgav1 if available)";
        }
        boolean hasHw = false;
        boolean hasSw = false;
        String firstSw = "";
        String firstHw = "";
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                boolean supportsAv1 = false;
                for (String type : info.getSupportedTypes()) {
                    if (MIMETYPE_VIDEO_AV1.equalsIgnoreCase(type)) {
                        supportsAv1 = true;
                        break;
                    }
                }
                if (!supportsAv1) continue;
                if (info.isHardwareAccelerated() && !info.getName().startsWith("c2.goldfish.")) {
                    hasHw = true;
                    if (firstHw.isEmpty()) firstHw = info.getName();
                } else {
                    hasSw = true;
                    if (firstSw.isEmpty()) firstSw = info.getName();
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "describeAv1Decoders failure: " + ex.getMessage());
        }
        if (hasHw) return "HW AV1: " + firstHw;
        if (hasSw) return "SW AV1: " + firstSw;
        return "No system AV1 decoder listed (YouTube built-in SW / force enabled)";
    }

    /**
     * @return The default codec setting, which is VP9 if the device can hardware decode VP9 but not AV1.
     */
    public static VideoCodec getDefaultVideoCodec() {
        // Android 9 and older cannot report if a decoder is hardware accelerated,
        // and devices with a hardware AV1 decoder all ship with Android 10 or newer.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return VideoCodec.VP9;
        }

        if (hasHardwareDecoder(MIMETYPE_VIDEO_AV1)) {
            return VideoCodec.DEFAULT;
        }

        // Without a hardware VP9 decoder VP9 is no better than the codec the app picks.
        return hasHardwareDecoder(MediaFormat.MIMETYPE_VIDEO_VP9)
                ? VideoCodec.VP9
                : VideoCodec.DEFAULT;
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    private static boolean hasHardwareDecoder(String mimeType) {
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                // The goldfish decoders of the Android emulator report hardware acceleration,
                // but their VP9 decoder fails on some streams.
                if (info.isEncoder() || !info.isHardwareAccelerated()
                        || info.getName().startsWith("c2.goldfish.")) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (mimeType.equalsIgnoreCase(type)) {
                        Logger.printDebug(() -> "Found hardware decoder: " + info.getName() + " for: " + mimeType);
                        return true;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hasHardwareDecoder failure: " + mimeType, ex);
        }

        Logger.printDebug(() -> "No hardware decoder found for: " + mimeType);
        return false;
    }

    private static VideoCodec resolveVideoCodec() {
        VideoCodec codec = Settings.VIDEO_CODEC.get();
        if (codec == VideoCodec.AVC && !isAvcAvailable()) {
            return VideoCodec.VP9;
        }
        return codec;
    }

    /**
     * @return The codec in use, which is VP9 if AVC is selected but cannot be forced.
     */
    public static VideoCodec getVideoCodec() {
        VideoCodec codec = videoCodec;
        if (codec == null) {
            codec = resolveVideoCodec();
            videoCodec = codec;
        }
        return codec;
    }

    /**
     * @return True when AV1 decoding should be forced even if hardware AV1 is unavailable.
     */
    public static boolean forceAv1Support() {
        return Settings.FORCE_AV1_CODEC.get() || getVideoCodec() == VideoCodec.AV1;
    }

    /**
     * Injection point.
     */
    public static boolean allowVP9() {
        final boolean strictAv1 = forceAv1Support() && Settings.FORCE_AV1_STRICT.get();
        final boolean allowed = getVideoCodec() != VideoCodec.AVC && !strictAv1;
        if (!allowed) {
            Logger.printVerbose(() -> "VP9 not allowed");
        }
        return allowed;
    }

    /**
     * Injection point returning a tri-state override for YouTube's codec support check:
     * {@code 1} = force allow (true), {@code 0} = force block (false), {@code -1} = use YouTube default.
     */
    public static int codecSupportOverride(String mimeType) {
        if (mimeType == null) return -1;
        boolean forceAv1 = forceAv1Support();
        VideoCodec codec = getVideoCodec();
        if (MIMETYPE_VIDEO_AV1.equalsIgnoreCase(mimeType)) {
            if (forceAv1) {
                Logger.printVerbose(() -> "Force-enabling AV1 codec support (SW/HW override)");
                return 1;
            }
            if (codec == VideoCodec.VP9 || codec == VideoCodec.AVC) {
                return 0;
            }
            return -1;
        }
        if (forceAv1 && Settings.FORCE_AV1_STRICT.get()
                && (MIMETYPE_VIDEO_VP9.equalsIgnoreCase(mimeType) || MIMETYPE_VIDEO_AVC.equalsIgnoreCase(mimeType))) {
            Logger.printVerbose(() -> "Strict AV1 blocking fallback codec: " + mimeType);
            return 0;
        }
        if (codec == VideoCodec.AVC && MIMETYPE_VIDEO_VP9.equalsIgnoreCase(mimeType)) {
            return 0;
        }
        return -1;
    }

    /**
     * Kept for compatibility with callers expecting a boolean result.
     */
    public static boolean allowCodec(String mimeType) {
        return codecSupportOverride(mimeType) != 0;
    }
}

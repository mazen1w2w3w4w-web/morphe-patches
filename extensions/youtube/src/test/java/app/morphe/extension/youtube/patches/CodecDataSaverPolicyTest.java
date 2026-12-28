/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionAnimationStyle;

public class CodecDataSaverPolicyTest {

    @Test
    public void smartSaveForcesAv1AndAllowsVp9AndAvcFallback() {
        assertEquals(1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.SMART_SAVE, "video/av01", true, false));
        assertEquals(-1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.SMART_SAVE, "video/x-vnd.on2.vp9", true, false));
        assertEquals(-1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.SMART_SAVE, "video/avc", true, false));
    }

    @Test
    public void strictAv1BlocksVp9AndAvcWhileNonStrictAllowsFallback() {
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.AV1, "video/x-vnd.on2.vp9", true, true));
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.AV1, "video/avc", true, true));
        assertEquals(1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.AV1, "video/av01", true, true));
        assertEquals(-1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.AV1, "video/x-vnd.on2.vp9", true, false));
    }

    @Test
    public void vp9AndAvcModesBlockHigherCodecs() {
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.VP9, "video/av01", false, false));
        assertEquals(-1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.VP9, "video/x-vnd.on2.vp9", false, false));
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.AVC, "video/x-vnd.on2.vp9", false, false));
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.AVC, "video/av01", false, false));
    }

    @Test
    public void audioCodecSmartSavePrefersOpusFallsBackToAacAndBlocksHeavyAudio() {
        assertEquals(1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.SMART_SAVE,
                DisableVideoCodecsPatch.AudioCodec.SMART_SAVE,
                "audio/opus", true, false, true, true));
        assertEquals(-1, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.SMART_SAVE,
                DisableVideoCodecsPatch.AudioCodec.SMART_SAVE,
                "audio/mp4a-latm", true, false, true, true));
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.SMART_SAVE,
                DisableVideoCodecsPatch.AudioCodec.SMART_SAVE,
                "audio/eac3", true, false, true, true));
        assertEquals(0, CodecDataSaverPolicy.resolveCodecOverride(
                DisableVideoCodecsPatch.VideoCodec.DEFAULT,
                DisableVideoCodecsPatch.AudioCodec.AAC,
                "audio/opus", false, false, false, false));
        assertTrue(CodecDataSaverPolicy.estimateAudioMbPerHour("OPUS")
                < CodecDataSaverPolicy.estimateAudioMbPerHour("AAC"));
    }

    @Test
    public void dataEstimateShowsAv1SavesSignificantlyOverAvc() {
        int avc1080 = CodecDataSaverPolicy.estimateMbPerHour(1080, "AVC", false);
        int av11080 = CodecDataSaverPolicy.estimateMbPerHour(1080, "AV1", false);
        int av1480 = CodecDataSaverPolicy.estimateMbPerHour(480, "AV1", false);
        assertTrue(av11080 < avc1080);
        assertTrue(av1480 < av11080);
        assertTrue(CodecDataSaverPolicy.estimateSavingsPercent(480, "SMART_SAVE", false) >= 70);
    }

    @Test
    public void captionAnimationCycleAndClampWork() {
        assertEquals(CaptionAnimationStyle.FADE, CaptionAnimationStyle.NONE.next());
        assertEquals(CaptionAnimationStyle.NONE, CaptionAnimationStyle.CINEMATIC_FOCUS.next());
        assertEquals(80, CaptionAnimationStyle.clampDurationMs(10));
        assertEquals(600, CaptionAnimationStyle.clampDurationMs(1500));
        assertEquals(220, CaptionAnimationStyle.clampDurationMs(220));
    }
}

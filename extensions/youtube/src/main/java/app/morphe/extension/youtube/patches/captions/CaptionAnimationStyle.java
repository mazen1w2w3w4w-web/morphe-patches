/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

/**
 * Animation presets for dual captions, word popups, and quick control dialogs.
 */
public enum CaptionAnimationStyle {
    NONE,
    FADE,
    SLIDE_UP,
    SLIDE_DOWN,
    POP_SCALE,
    SMOOTH_REVEAL,
    SPRING_BOUNCE,
    CINEMATIC_FOCUS;

    /** Cycles to the next style for one-tap preview inside the quick sheet. */
    public CaptionAnimationStyle next() {
        CaptionAnimationStyle[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    /** Clamps user-configured animation duration to a responsive range (80..600 ms). */
    public static int clampDurationMs(int rawMs) {
        if (rawMs < 80) return 80;
        return Math.min(rawMs, 600);
    }
}

/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Lightweight ViewPropertyAnimator helpers for captions, word popups, and the quick sheet.
 * Every call cancels any prior animation on the target view to prevent overlap or jank.
 */
public final class CaptionAnimator {
    private CaptionAnimator() {}

    /** Animates a caption text row when its text changes or first becomes visible. */
    public static void animateCaption(View view) {
        if (view == null || !Settings.YOUR_MODS_CAPTIONS_ENABLED.get() || !Settings.CAPTION_ANIM_ON_CHANGE.get()) return;
        CaptionAnimationStyle style = Settings.CAPTION_ANIM_STYLE.get();
        if (style == CaptionAnimationStyle.NONE) {
            reset(view);
            return;
        }
        int dur = CaptionAnimationStyle.clampDurationMs(Settings.CAPTION_ANIM_DURATION_MS.get());
        view.animate().cancel();
        reset(view);

        switch (style) {
            case FADE -> {
                view.setAlpha(0f);
                view.animate().alpha(1f).setDuration(dur)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            case SLIDE_UP -> {
                view.setAlpha(0f);
                view.setTranslationY(Dim.dp(12));
                view.animate().alpha(1f).translationY(0f).setDuration(dur)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            case SLIDE_DOWN -> {
                view.setAlpha(0f);
                view.setTranslationY(-Dim.dp(12));
                view.animate().alpha(1f).translationY(0f).setDuration(dur)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            case POP_SCALE -> {
                view.setAlpha(0f);
                view.setScaleX(0.90f);
                view.setScaleY(0.90f);
                view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(dur)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            case SMOOTH_REVEAL -> {
                view.setAlpha(0.15f);
                view.setTranslationY(Dim.dp(6));
                view.setScaleX(0.97f);
                view.setScaleY(0.97f);
                view.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                        .setDuration(Math.round(dur * 1.1f))
                        .setInterpolator(new AccelerateDecelerateInterpolator()).start();
            }
            case SPRING_BOUNCE -> {
                view.setAlpha(0f);
                view.setScaleX(0.86f);
                view.setScaleY(0.86f);
                view.setTranslationY(Dim.dp(8));
                view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(Math.min(650, Math.round(dur * 1.25f)))
                        .setInterpolator(new OvershootInterpolator(1.3f)).start();
            }
            case CINEMATIC_FOCUS -> {
                view.setAlpha(0f);
                view.setScaleX(1.06f);
                view.setScaleY(1.06f);
                view.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(Math.min(700, Math.round(dur * 1.3f)))
                        .setInterpolator(new AccelerateDecelerateInterpolator()).start();
            }
            default -> {}
        }
    }

    /** Soft spring entrance for dialogs (word popup / quick control panel). */
    public static void animateDialogEnter(View root, boolean isWordPopup) {
        if (root == null || !Settings.YOUR_MODS_CAPTIONS_ENABLED.get()) return;
        boolean enabled = isWordPopup
                ? Settings.CAPTION_ANIM_WORD_PULSE.get()
                : Settings.CAPTION_ANIM_PANEL_SPRING.get();
        if (!enabled) return;
        int dur = Math.min(260, CaptionAnimationStyle.clampDurationMs(Settings.CAPTION_ANIM_DURATION_MS.get()));
        root.animate().cancel();
        root.setAlpha(0f);
        root.setScaleX(0.93f);
        root.setScaleY(0.93f);
        root.setTranslationY(Dim.dp(10));
        root.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(dur)
                .setInterpolator(new OvershootInterpolator(0.9f))
                .start();
    }

    /** Quick subtle tap feedback pulse on mode chips / word buttons. */
    public static void pulseView(View view) {
        if (view == null || !Settings.YOUR_MODS_CAPTIONS_ENABLED.get() || !Settings.CAPTION_ANIM_WORD_PULSE.get()) return;
        view.animate().cancel();
        view.setScaleX(0.94f);
        view.setScaleY(0.94f);
        view.animate().scaleX(1f).scaleY(1f).setDuration(140)
                .setInterpolator(new OvershootInterpolator(1.6f)).start();
    }

    private static void reset(View view) {
        view.setAlpha(1f);
        view.setTranslationY(0f);
        view.setScaleX(1f);
        view.setScaleY(1f);
    }
}

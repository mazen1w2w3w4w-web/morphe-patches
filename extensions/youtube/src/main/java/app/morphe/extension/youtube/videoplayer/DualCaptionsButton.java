/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.captions.CaptionTracks;
import app.morphe.extension.youtube.patches.captions.DualCaptionsPanel;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Top player overlay button that opens the Language Reactor-style dual-captions control panel.
 * Long-press toggles dual captions on/off directly.
 */
@SuppressWarnings("unused")
public final class DualCaptionsButton {
    private static WeakReference<ImageView> buttonRef = new WeakReference<>(null);
    private static final Runnable STATE_LISTENER = () -> Utils.runOnMainThread(DualCaptionsButton::refreshState);
    private static boolean listenerRegistered;

    private DualCaptionsButton() {}

    /** Injection point called from {@code PlayerTopButtonsPatch}. */
    public static void initializeTopButton(View controlsView) {
        try {
            if (!listenerRegistered) {
                listenerRegistered = true;
                CaptionTracks.observeDualCaptionControls(STATE_LISTENER, true);
            }
            ImageView button = PlayerTopButtons.add(
                    controlsView,
                    PlayerButton.DUAL_CAPTIONS,
                    () -> Settings.YOUR_MODS_CAPTIONS_ENABLED.get() && Settings.DUAL_CAPTIONS_BUTTON.get(),
                    view -> {
                        DualCaptionsPanel.show(view.getContext());
                        refreshState();
                    },
                    view -> {
                        boolean enabled = CaptionTracks.toggleDualCaptionsQuick();
                        Utils.showToastShort(str(enabled
                                ? "morphe_dual_captions_quick_on_toast"
                                : "morphe_dual_captions_quick_off_toast"));
                        refreshState();
                        return true;
                    }
            );
            buttonRef = new WeakReference<>(button);
            button.setContentDescription(str("morphe_dual_captions_button_title"));
            refreshState();
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    public static void refreshState() {
        try {
            app.morphe.extension.youtube.patches.DataUsageTracker.maybeSample();
            ImageView button = buttonRef.get();
            if (button != null) {
                PlayerOverlayButton.setToggleState(button, CaptionTracks.isDualCaptionsActive());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refreshState failure", ex);
        }
    }
}

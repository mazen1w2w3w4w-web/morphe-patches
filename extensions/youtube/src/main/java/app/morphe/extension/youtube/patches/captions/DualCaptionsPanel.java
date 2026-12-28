/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.CodecDataSaverPolicy;
import app.morphe.extension.youtube.patches.CodecDataSaverPolicy.DataSaverProfile;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch.VideoCodec;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field;
import app.morphe.extension.youtube.patches.playback.quality.RememberVideoQualityPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.preference.captions.CaptionAppearanceEditor;

/**
 * Rich 4-tab floating control studio inspired by Language Reactor:
 * <ol>
 *     <li>Control: display mode, languages + swap, A-B shadowing loop, speed &amp; replay, live tappable words &amp; vocabulary</li>
 *     <li>Style: 6 instant presets, colors, live opacity/position/width/size/gap/popup sliders &amp; full editor</li>
 *     <li>AI &amp; API: 11 providers, 6 AI styles, custom prompts, dedicated word lookup AI, cache clear &amp; live tests</li>
 *     <li>Codec &amp; Data: Smart Save (AV1 → VP9 → AVC fallback), Force AV1, data-saver profiles, resolution caps &amp; MB/h meter</li>
 * </ol>
 */
@SuppressWarnings("deprecation")
public final class DualCaptionsPanel {
    private static final int SURFACE_BG = 0xEC12151C;
    private static final int CARD_BG = 0xFF1D222B;
    private static final int CHIP_BG = 0xFF28303C;
    private static final int ACCENT = 0xFF3EA6FF;
    private static final int ACCENT_DARK = 0xFF0E2A45;
    private static final int TEXT_PRIMARY = 0xFFF5F7FA;
    private static final int TEXT_SECONDARY = 0xFFAAB4C4;
    private static final int DIVIDER = 0x33FFFFFF;
    private static final int ERROR_COLOR = 0xFFFF6B6B;
    private static final int OK_COLOR = 0xFF5CE08A;

    private static final String[] PINNED_LANGUAGES = {
            "ar", "en", "fr", "de", "es", "tr", "ja", "ko", "zh-Hans", "ru", "it", "pt", "hi", "ur", "fa"
    };
    private static final float[] SPEED_PRESETS = {0.5f, 0.75f, 0.9f, 1.0f, 1.25f, 1.5f, 2.0f};

    // Matches CaptionAppearanceStyle.COLORS order: white, black, yellow, cyan, green, red, blue.
    private static final int[] SWATCH_COLORS = {
            0xFFFFFFFF, 0xFF000000, 0xFFFFFF00, 0xFF00FFFF, 0xFF00FF00, 0xFFFF0000, 0xFF0000FF
    };

    private enum DisplayMode {
        DUAL, PRIMARY_ONLY, SECONDARY_ONLY, OFF
    }

    private DualCaptionsPanel() {}

    public static void show(Context context) {
        showTab(context, 0);
    }

    /** Opens directly on the AI &amp; API configuration tab (also callable from Settings). */
    public static void showApiSettings(Context context) {
        showTab(context, 2);
    }

    /** Opens directly on the Codec &amp; Data Saver tab. */
    public static void showCodecSettings(Context context) {
        showTab(context, 3);
    }

    private static void showTab(Context context, int initialTab) {
        try {
            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout root = buildPanelView(dialog, context, initialTab);
            dialog.setContentView(root);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(20), Dim.dp(470));
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.CENTER;
                lp.dimAmount = 0.35f;
                window.setAttributes(lp);
            }
            CaptionDialogs.show(dialog, CaptionTracks::controlsChanged);
        } catch (Exception ex) {
            Logger.printException(() -> "DualCaptionsPanel.show failure", ex);
        }
    }

    private static LinearLayout buildPanelView(Dialog dialog, Context context, int initialTab) {
        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(roundedRect(SURFACE_BG, Dim.dp(18), 0x33FFFFFF, Dim.dp(1)));
        outer.setPadding(Dim.dp(14), Dim.dp(12), Dim.dp(14), Dim.dp(12));

        // Header
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleBox = new LinearLayout(context);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(context);
        title.setText(str("morphe_dual_captions_panel_title"));
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        TextView badge = makeHint(context,
                providerShortName(Settings.CAPTION_TRANSLATE_PROVIDER.get()) + " · "
                        + effectivePrimaryLanguage().toUpperCase(Locale.ROOT) + "/"
                        + effectiveSecondaryLanguage().toUpperCase(Locale.ROOT) + " · "
                        + DisableVideoCodecsPatch.getVideoCodec().name(),
                ACCENT);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        titleBox.addView(title);
        titleBox.addView(badge);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = makePillButton(context, "✕", false);
        close.setPadding(Dim.dp(12), Dim.dp(6), Dim.dp(12), Dim.dp(6));
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close);
        outer.addView(header);

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            outer.addView(makeHint(context, str("morphe_dual_captions_android_version_hint"), ERROR_COLOR));
        } else if (!StableCaptionBlocks.isEnabled()) {
            TextView warn = makeHint(context, str("morphe_dual_captions_restart_hint"), 0xFFFFCA58);
            warn.setPadding(Dim.dp(4), Dim.dp(6), Dim.dp(4), Dim.dp(2));
            warn.setOnClickListener(v -> {
                Settings.STABLE_CAPTION_BLOCKS.save(true);
                Settings.DUAL_CAPTIONS_ENABLED.save(true);
                Utils.showToastLong(str("morphe_settings_restart_dialog_message"));
            });
            outer.addView(warn);
        }

        // 4 Tabs
        LinearLayout tabRow = new LinearLayout(context);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setWeightSum(4f);
        tabRow.setPadding(0, Dim.dp(10), 0, Dim.dp(8));
        TextView tabControl = makeModeChip(context, str("morphe_dual_captions_tab_control"));
        TextView tabStyle = makeModeChip(context, str("morphe_dual_captions_tab_style"));
        TextView tabApi = makeModeChip(context, str("morphe_dual_captions_tab_api"));
        TextView tabCodec = makeModeChip(context, str("morphe_dual_captions_tab_codec"));
        for (TextView t : new TextView[]{tabControl, tabStyle, tabApi, tabCodec}) {
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t.setPadding(Dim.dp(2), Dim.dp(8), Dim.dp(2), Dim.dp(8));
        }
        addWeighted(tabRow, tabControl, 0, Dim.dp(2));
        addWeighted(tabRow, tabStyle, Dim.dp(2), Dim.dp(2));
        addWeighted(tabRow, tabApi, Dim.dp(2), Dim.dp(2));
        addWeighted(tabRow, tabCodec, Dim.dp(2), 0);
        outer.addView(tabRow);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout contentHost = new LinearLayout(context);
        contentHost.setOrientation(LinearLayout.VERTICAL);

        Runnable refreshBadge = () -> badge.setText(
                providerShortName(Settings.CAPTION_TRANSLATE_PROVIDER.get()) + " · "
                        + effectivePrimaryLanguage().toUpperCase(Locale.ROOT) + "/"
                        + effectiveSecondaryLanguage().toUpperCase(Locale.ROOT) + " · "
                        + DisableVideoCodecsPatch.getVideoCodec().name());

        LinearLayout[] styleTabHolder = new LinearLayout[1];
        LinearLayout controlTab = buildControlTab(context, refreshBadge);
        LinearLayout apiTab = buildApiTab(context, dialog, refreshBadge);
        LinearLayout codecTab = buildCodecTab(context, refreshBadge);
        styleTabHolder[0] = buildStyleTab(context, () -> {
            int idx = contentHost.indexOfChild(styleTabHolder[0]);
            if (idx >= 0) {
                LinearLayout rebuilt = buildStyleTab(context, () -> showTabRebuild(dialog, context, 1));
                contentHost.removeViewAt(idx);
                contentHost.addView(rebuilt, idx);
                styleTabHolder[0] = rebuilt;
            }
        });

        contentHost.addView(controlTab);
        contentHost.addView(styleTabHolder[0]);
        contentHost.addView(apiTab);
        contentHost.addView(codecTab);

        int maxHeight = Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.67f);
        scroll.addView(contentHost);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxHeight, Dim.dp(490))));

        TextView[] tabButtons = {tabControl, tabStyle, tabApi, tabCodec};
        Runnable[] selectTab = new Runnable[4];
        for (int i = 0; i < 4; i++) {
            final int tabIdx = i;
            selectTab[i] = () -> {
                for (int j = 0; j < 4; j++) styleModeChip(tabButtons[j], j == tabIdx);
                controlTab.setVisibility(tabIdx == 0 ? View.VISIBLE : View.GONE);
                styleTabHolder[0].setVisibility(tabIdx == 1 ? View.VISIBLE : View.GONE);
                apiTab.setVisibility(tabIdx == 2 ? View.VISIBLE : View.GONE);
                codecTab.setVisibility(tabIdx == 3 ? View.VISIBLE : View.GONE);
                scroll.scrollTo(0, 0);
            };
            tabButtons[i].setOnClickListener(v -> selectTab[tabIdx].run());
        }

        int clamped = Math.max(0, Math.min(3, initialTab));
        selectTab[clamped].run();
        return outer;
    }

    private static void showTabRebuild(Dialog oldDialog, Context context, int tab) {
        oldDialog.dismiss();
        showTab(context, tab);
    }

    // -------------------------------------------------------------------------
    // Tab 1: Quick Controls (Modes, Languages, Study Speed, Replay, Quick Pos)
    // -------------------------------------------------------------------------
    private static LinearLayout buildControlTab(Context context, Runnable refreshBadge) {
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        // Mode chips
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_mode_title")));
        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setWeightSum(4f);
        TextView btnDual = makeModeChip(context, str("morphe_dual_captions_mode_dual"));
        TextView btnPrimary = makeModeChip(context, str("morphe_dual_captions_mode_primary"));
        TextView btnSecondary = makeModeChip(context, str("morphe_dual_captions_mode_secondary"));
        TextView btnOff = makeModeChip(context, str("morphe_dual_captions_mode_off"));
        addWeighted(modeRow, btnDual, 0, Dim.dp(3));
        addWeighted(modeRow, btnPrimary, Dim.dp(2), Dim.dp(2));
        addWeighted(modeRow, btnSecondary, Dim.dp(2), Dim.dp(2));
        addWeighted(modeRow, btnOff, Dim.dp(3), 0);
        body.addView(modeRow);

        Runnable refreshModes = () -> {
            DisplayMode active = currentMode();
            styleModeChip(btnDual, active == DisplayMode.DUAL);
            styleModeChip(btnPrimary, active == DisplayMode.PRIMARY_ONLY);
            styleModeChip(btnSecondary, active == DisplayMode.SECONDARY_ONLY);
            styleModeChip(btnOff, active == DisplayMode.OFF);
        };

        // Languages card
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_languages_title")));
        LinearLayout langCard = makeCard(context);
        LinearLayout langRow = new LinearLayout(context);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView primaryBtn = makeLangButton(context);
        TextView swapBtn = makePillButton(context, "⇄", false);
        swapBtn.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
        TextView secondaryBtn = makeLangButton(context);
        addWeighted(langRow, primaryBtn, 0, Dim.dp(6));
        langRow.addView(swapBtn);
        addWeighted(langRow, secondaryBtn, Dim.dp(6), 0);
        langCard.addView(langRow);

        TextView orderLabel = makeHint(context, "", TEXT_SECONDARY);
        orderLabel.setGravity(Gravity.CENTER);
        orderLabel.setPadding(0, Dim.dp(6), 0, 0);
        langCard.addView(orderLabel);
        body.addView(langCard);

        Runnable refreshLanguages = () -> {
            String primary = effectivePrimaryLanguage();
            String secondary = effectiveSecondaryLanguage();
            primaryBtn.setText(str("morphe_dual_captions_primary_short") + "\n" + displayLanguageName(primary));
            secondaryBtn.setText(str("morphe_dual_captions_secondary_short") + "\n" + displayLanguageName(secondary));
            orderLabel.setText(str(Settings.BILINGUAL_PRIMARY_BELOW.get()
                    ? "morphe_caption_appearance_primary_below"
                    : "morphe_caption_appearance_primary_above"));
            refreshModes.run();
            refreshBadge.run();
        };

        btnDual.setOnClickListener(v -> { applyMode(DisplayMode.DUAL); refreshLanguages.run(); });
        btnPrimary.setOnClickListener(v -> { applyMode(DisplayMode.PRIMARY_ONLY); refreshLanguages.run(); });
        btnSecondary.setOnClickListener(v -> { applyMode(DisplayMode.SECONDARY_ONLY); refreshLanguages.run(); });
        btnOff.setOnClickListener(v -> { applyMode(DisplayMode.OFF); refreshLanguages.run(); });

        primaryBtn.setOnClickListener(v -> showLanguagePicker(context, true, effectivePrimaryLanguage(), code -> {
            Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
            CaptionTracks.applyLanguagesAndMode(code, effectiveSecondaryLanguage(), Settings.DUAL_CAPTIONS_ENABLED.get());
            refreshLanguages.run();
        }));
        secondaryBtn.setOnClickListener(v -> showLanguagePicker(context, false, effectiveSecondaryLanguage(), code -> {
            CaptionTracks.applyLanguagesAndMode(effectivePrimaryLanguage(), code,
                    !"off".equalsIgnoreCase(code) && Settings.DUAL_CAPTIONS_ENABLED.get());
            refreshLanguages.run();
        }));
        swapBtn.setOnClickListener(v -> {
            Settings.BILINGUAL_PRIMARY_BELOW.save(!Settings.BILINGUAL_PRIMARY_BELOW.get());
            Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
            CaptionTracks.refreshCaptionAppearance();
            refreshLanguages.run();
        });
        refreshLanguages.run();

        // Learning Tools: Playback Speed & Quick Replay
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_study_tools_title")));
        LinearLayout toolsCard = makeCard(context);

        LinearLayout speedRow = new LinearLayout(context);
        speedRow.setOrientation(LinearLayout.HORIZONTAL);
        speedRow.setWeightSum(SPEED_PRESETS.length);
        float currentSpeed = VideoInformation.getPlaybackSpeed();
        List<TextView> speedChips = new ArrayList<>();
        for (float spd : SPEED_PRESETS) {
            String label = spd == 1.0f ? "1x" : spd + "x";
            TextView chip = makeModeChip(context, label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            styleModeChip(chip, Math.abs(currentSpeed - spd) < 0.03f);
            speedChips.add(chip);
            chip.setOnClickListener(v -> {
                VideoInformation.changePlaybackSpeed(spd);
                for (int i = 0; i < SPEED_PRESETS.length; i++) {
                    styleModeChip(speedChips.get(i), SPEED_PRESETS[i] == spd);
                }
            });
            addWeighted(speedRow, chip, Dim.dp(2), Dim.dp(2));
        }
        toolsCard.addView(speedRow);

        LinearLayout skipRow = new LinearLayout(context);
        skipRow.setOrientation(LinearLayout.HORIZONTAL);
        skipRow.setWeightSum(4f);
        skipRow.setPadding(0, Dim.dp(8), 0, 0);
        TextView back10 = makePillButton(context, "↶ 10s", false);
        TextView back5 = makePillButton(context, "↶ 5s", false);
        TextView back3 = makePillButton(context, "↶ 3s", false);
        TextView fwd5 = makePillButton(context, "5s ↷", false);
        for (TextView b : new TextView[]{back10, back5, back3, fwd5}) {
            b.setGravity(Gravity.CENTER);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            b.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(8));
        }
        back10.setOnClickListener(v -> VideoInformation.seekToRelative(-10_000L));
        back5.setOnClickListener(v -> VideoInformation.seekToRelative(-5_000L));
        back3.setOnClickListener(v -> VideoInformation.seekToRelative(-3_000L));
        fwd5.setOnClickListener(v -> VideoInformation.seekToRelative(5_000L));
        addWeighted(skipRow, back10, 0, Dim.dp(2));
        addWeighted(skipRow, back5, Dim.dp(2), Dim.dp(2));
        addWeighted(skipRow, back3, Dim.dp(2), Dim.dp(2));
        addWeighted(skipRow, fwd5, Dim.dp(2), 0);
        toolsCard.addView(skipRow);

        // A-B Shadowing Loop controls
        LinearLayout loopRow = new LinearLayout(context);
        loopRow.setOrientation(LinearLayout.HORIZONTAL);
        loopRow.setWeightSum(4f);
        loopRow.setPadding(0, Dim.dp(8), 0, 0);
        TextView btnSetA = makeModeChip(context, "A ←");
        TextView btnSetB = makeModeChip(context, "→ B");
        TextView btnLoopToggle = makeModeChip(context, CaptionLoopController.statusText());
        TextView btnLoopClear = makeModeChip(context, "✕ A-B");
        for (TextView lb : new TextView[]{btnSetA, btnSetB, btnLoopToggle, btnLoopClear}) {
            lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            lb.setPadding(Dim.dp(2), Dim.dp(7), Dim.dp(2), Dim.dp(7));
        }
        Runnable refreshLoop = () -> {
            btnLoopToggle.setText(CaptionLoopController.statusText());
            styleModeChip(btnLoopToggle, CaptionLoopController.isActive());
        };
        refreshLoop.run();
        btnSetA.setOnClickListener(v -> { CaptionLoopController.setA(); refreshLoop.run(); });
        btnSetB.setOnClickListener(v -> { CaptionLoopController.setB(); refreshLoop.run(); });
        btnLoopToggle.setOnClickListener(v -> { CaptionLoopController.toggle(); refreshLoop.run(); });
        btnLoopClear.setOnClickListener(v -> { CaptionLoopController.clear(); refreshLoop.run(); });
        addWeighted(loopRow, btnSetA, 0, Dim.dp(2));
        addWeighted(loopRow, btnSetB, Dim.dp(2), Dim.dp(2));
        addWeighted(loopRow, btnLoopToggle, Dim.dp(2), Dim.dp(2));
        addWeighted(loopRow, btnLoopClear, Dim.dp(2), 0);
        toolsCard.addView(loopRow);
        body.addView(toolsCard);

        // Quick Position Presets
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_position")));
        LinearLayout quickPosRow = new LinearLayout(context);
        quickPosRow.setOrientation(LinearLayout.HORIZONTAL);
        quickPosRow.setWeightSum(5f);
        int curPos = Settings.BILINGUAL_CAPTION_POSITION.get();
        int[] presetVals = {0, 15, 50, 90, -1};
        String[] presetLabels = {
                str("morphe_dual_captions_pos_bottom"),
                str("morphe_dual_captions_pos_above_bar"),
                str("morphe_dual_captions_pos_center"),
                str("morphe_dual_captions_pos_top"),
                str("morphe_caption_position_automatic")
        };
        List<TextView> posChips = new ArrayList<>();
        for (int i = 0; i < presetVals.length; i++) {
            final int val = presetVals[i];
            TextView chip = makeModeChip(context, presetLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            chip.setPadding(Dim.dp(2), Dim.dp(8), Dim.dp(2), Dim.dp(8));
            styleModeChip(chip, curPos == val);
            posChips.add(chip);
            chip.setOnClickListener(v -> {
                Settings.BILINGUAL_CAPTION_POSITION.save(val);
                Settings.CAPTION_POSITION.save(val);
                CaptionTracks.refreshCaptionAppearance();
                for (int j = 0; j < presetVals.length; j++) {
                    styleModeChip(posChips.get(j), presetVals[j] == val);
                }
            });
            addWeighted(quickPosRow, chip, Dim.dp(1), Dim.dp(1));
        }
        body.addView(quickPosRow);

        // Force Dual Translation + Word Tap Study Card
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_word_panel_section_title")));
        LinearLayout wordCard = makeCard(context);

        Switch forceDualSwitch = new Switch(context);
        forceDualSwitch.setText(str("morphe_force_dual_translation_title"));
        forceDualSwitch.setTextColor(TEXT_PRIMARY);
        forceDualSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        forceDualSwitch.setChecked(Settings.FORCE_DUAL_TRANSLATION.get());
        forceDualSwitch.setOnCheckedChangeListener((btn, checked) -> {
            Settings.FORCE_DUAL_TRANSLATION.save(checked);
            CaptionTracks.resetCaptionTranslator();
        });
        wordCard.addView(forceDualSwitch);

        Switch wordTapSwitch = new Switch(context);
        wordTapSwitch.setText(str("morphe_word_tap_enabled_title"));
        wordTapSwitch.setTextColor(TEXT_PRIMARY);
        wordTapSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        wordTapSwitch.setChecked(Settings.CAPTION_WORD_TAP_ENABLED.get());
        wordTapSwitch.setPadding(0, Dim.dp(4), 0, 0);
        wordTapSwitch.setOnCheckedChangeListener((btn, checked) -> Settings.CAPTION_WORD_TAP_ENABLED.save(checked));
        wordCard.addView(wordTapSwitch);

        Switch autoPauseSwitch = new Switch(context);
        autoPauseSwitch.setText(str("morphe_word_auto_pause_title"));
        autoPauseSwitch.setTextColor(TEXT_PRIMARY);
        autoPauseSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        autoPauseSwitch.setChecked(Settings.CAPTION_WORD_AUTO_PAUSE.get());
        autoPauseSwitch.setPadding(0, Dim.dp(4), 0, Dim.dp(6));
        autoPauseSwitch.setOnCheckedChangeListener((btn, checked) -> Settings.CAPTION_WORD_AUTO_PAUSE.save(checked));
        wordCard.addView(autoPauseSwitch);

        // Live tappable words from current visible caption frame
        DualCaptionOverlay.LiveCue cue = DualCaptionOverlay.latestCue();
        String activeSentence = !cue.secondaryText().isEmpty() ? cue.secondaryText() : cue.primaryText();
        String activeLang = !cue.secondaryText().isEmpty() ? cue.secondaryLang() : cue.primaryLang();
        String replyLang = !cue.secondaryText().isEmpty() ? cue.primaryLang() : cue.secondaryLang();
        if (!activeSentence.isEmpty()) {
            wordCard.addView(makeHint(context, str("morphe_word_current_cue_hint"), ACCENT));
            HorizontalScrollView wordScroll = new HorizontalScrollView(context);
            wordScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout chipsRow = new LinearLayout(context);
            chipsRow.setOrientation(LinearLayout.HORIZONTAL);
            chipsRow.setPadding(0, Dim.dp(5), 0, Dim.dp(6));
            String[] tokens = activeSentence.split("\\s+");
            int added = 0;
            for (String tok : tokens) {
                String clean = CaptionWordLookupDialog.cleanWord(tok);
                if (clean.isEmpty() || added >= 24) continue;
                TextView wChip = makePillButton(context, clean, false);
                wChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                wChip.setPadding(Dim.dp(9), Dim.dp(6), Dim.dp(9), Dim.dp(6));
                LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                wp.setMargins(0, 0, Dim.dp(5), 0);
                wChip.setOnClickListener(v -> CaptionWordLookupDialog.show(context, clean, activeSentence, activeLang, replyLang));
                chipsRow.addView(wChip, wp);
                added++;
            }
            wordScroll.addView(chipsRow);
            wordCard.addView(wordScroll);
        }

        // Manual quick word lookup bar
        LinearLayout lookupRow = new LinearLayout(context);
        lookupRow.setOrientation(LinearLayout.HORIZONTAL);
        lookupRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText manualWord = makeInput(context, str("morphe_word_lookup_hint"), false);
        TextView lookupBtn = makePillButton(context, "🔍", true);
        lookupBtn.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
        lookupBtn.setOnClickListener(v -> {
            String typed = manualWord.getText().toString().trim();
            if (!typed.isEmpty()) {
                CaptionWordLookupDialog.show(context, typed,
                        activeSentence.isEmpty() ? typed : activeSentence,
                        activeLang.isEmpty() ? "en" : activeLang,
                        "ar");
            }
        });
        addWeighted(lookupRow, manualWord, 0, Dim.dp(5));
        lookupRow.addView(lookupBtn);
        wordCard.addView(lookupRow);

        TextView savedWordsBtn = makePillButton(context,
                "★ " + str("morphe_word_saved_btn") + " (" + CaptionVocabularyStore.count() + ")", false);
        savedWordsBtn.setGravity(Gravity.CENTER);
        savedWordsBtn.setPadding(Dim.dp(10), Dim.dp(9), Dim.dp(10), Dim.dp(9));
        LinearLayout.LayoutParams swp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swp.setMargins(0, Dim.dp(7), 0, 0);
        savedWordsBtn.setOnClickListener(v -> CaptionWordLookupDialog.showSavedWords(context));
        wordCard.addView(savedWordsBtn, swp);

        body.addView(wordCard);
        return body;
    }

    // -------------------------------------------------------------------------
    // Tab 2: Appearance Presets, Colors & Live Sliders
    // -------------------------------------------------------------------------
    private static LinearLayout buildStyleTab(Context context, Runnable rebuildStyle) {
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        // 6 Instant Presets
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_presets_title")));
        HorizontalScrollView presetScroll = new HorizontalScrollView(context);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetGrid = new LinearLayout(context);
        presetGrid.setOrientation(LinearLayout.HORIZONTAL);
        String[] presetNames = {
                str("morphe_dual_captions_preset_classic"),
                str("morphe_dual_captions_preset_study"),
                str("morphe_dual_captions_preset_cinema"),
                str("morphe_dual_captions_preset_soft"),
                str("morphe_dual_captions_preset_oled"),
                str("morphe_dual_captions_preset_minimal"),
        };
        for (int pi = 0; pi < presetNames.length; pi++) {
            final int pIdx = pi;
            TextView pv = makeModeChip(context, presetNames[pi]);
            pv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            pv.setPadding(Dim.dp(11), Dim.dp(8), Dim.dp(11), Dim.dp(8));
            pv.setOnClickListener(v -> { applyStylePreset(pIdx); rebuildStyle.run(); });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pp.setMargins(0, 0, Dim.dp(5), 0);
            presetGrid.addView(pv, pp);
        }
        presetScroll.addView(presetGrid);
        body.addView(presetScroll);

        // Color swatches card
        body.addView(spacer(context, 10));
        LinearLayout colorCard = makeCard(context);
        colorCard.addView(makeColorRow(context, str("morphe_dual_captions_primary_color"),
                readStyleField(Settings.BILINGUAL_CAPTION_STYLE.get(), Field.TEXT_COLOR, 0),
                idx -> {
                    savePrimaryStyleField(Field.TEXT_COLOR, idx);
                    CaptionTracks.refreshCaptionAppearance();
                }));
        colorCard.addView(makeColorRow(context, str("morphe_dual_captions_secondary_color"),
                readStyleField(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.get(), Field.TEXT_COLOR, 2),
                idx -> {
                    Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
                    CaptionAppearanceStyle sec = CaptionAppearanceStyle.decode(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.get());
                    Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.save(sec.with(Field.TEXT_COLOR, idx).encode());
                    CaptionTracks.refreshCaptionAppearance();
                }));
        colorCard.addView(makeColorRow(context, str("morphe_dual_captions_bg_color"),
                readStyleField(Settings.BILINGUAL_CAPTION_STYLE.get(), Field.LINE_COLOR, 1),
                idx -> {
                    saveSharedStyleField(Field.LINE_COLOR, idx);
                    CaptionTracks.refreshCaptionAppearance();
                }));
        body.addView(colorCard);

        // Sliders card
        body.addView(spacer(context, 10));
        LinearLayout sliderCard = makeCard(context);

        sliderCard.addView(makeSliderRow(context, str("morphe_dual_captions_bg_opacity"),
                0, 100, 10, readOpacityPercent(Field.LINE_OPACITY, 70), v -> v + "%", v -> {
                    saveSharedStyleField(Field.LINE_OPACITY, Math.round(v / 10f));
                    CaptionTracks.refreshCaptionAppearance();
                }));
        sliderCard.addView(makeSliderRow(context, str("morphe_dual_captions_text_opacity"),
                10, 100, 10, readOpacityPercent(Field.TEXT_OPACITY, 100), v -> v + "%", v -> {
                    saveSharedStyleField(Field.TEXT_OPACITY, Math.round(v / 10f));
                    CaptionTracks.refreshCaptionAppearance();
                }));

        int currentPos = Settings.BILINGUAL_CAPTION_POSITION.get();
        TextView[] posVal = new TextView[1];
        SeekBar[] posBar = new SeekBar[1];
        sliderCard.addView(makePositionSlider(context, currentPos, posVal, posBar));

        // Box width + Auto toggle
        Switch autoWidth = new Switch(context);
        autoWidth.setText(str("morphe_caption_appearance_automatic_width"));
        autoWidth.setTextColor(TEXT_PRIMARY);
        autoWidth.setChecked(Settings.BILINGUAL_CAPTION_WIDTH_MODE.get() == -1);
        autoWidth.setOnCheckedChangeListener((btn, checked) -> {
            Settings.BILINGUAL_CAPTION_WIDTH_MODE.save(checked ? -1 : 0);
            Settings.CAPTION_WIDTH_MODE.save(checked ? -1 : 0);
            CaptionTracks.refreshCaptionAppearance();
        });
        sliderCard.addView(autoWidth);

        int currentWidth = Math.max(50, Math.min(100, Settings.BILINGUAL_CAPTION_WIDTH.get()));
        sliderCard.addView(makeSliderRow(context, str("morphe_dual_captions_width"),
                50, 100, 5, currentWidth, v -> v + "%", v -> {
                    Settings.BILINGUAL_CAPTION_WIDTH_MODE.save(0);
                    Settings.BILINGUAL_CAPTION_WIDTH.save(v);
                    Settings.CAPTION_WIDTH_MODE.save(0);
                    Settings.CAPTION_WIDTH.save(v);
                    autoWidth.setChecked(false);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        int primarySize = Math.max(30, Math.min(150, Settings.BILINGUAL_CAPTION_SCALE.get()));
        sliderCard.addView(makeSliderRow(context, str("morphe_dual_captions_primary_size"),
                30, 150, 5, primarySize, v -> v + "%", v -> {
                    Settings.BILINGUAL_CAPTION_SCALE.save(v);
                    Settings.CAPTION_SCALE.save(v);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        int rawSecondary = Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.get();
        int secondarySize = rawSecondary < 0 ? primarySize : Math.max(30, Math.min(150, rawSecondary));
        sliderCard.addView(makeSliderRow(context, str("morphe_dual_captions_secondary_size"),
                30, 150, 5, secondarySize, v -> v + "%", v -> {
                    Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
                    Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.save(v);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        int rawGap = Settings.BILINGUAL_CAPTION_GAP.get();
        sliderCard.addView(makeSliderRow(context, str("morphe_caption_appearance_gap"),
                0, 32, 2, rawGap < 0 ? 4 : Math.min(32, rawGap), v -> v + " dp", v -> {
                    Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
                    Settings.BILINGUAL_CAPTION_GAP.save(v);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        int popupScale = Math.max(70, Math.min(180, Settings.CAPTION_WORD_POPUP_SCALE.get()));
        sliderCard.addView(makeSliderRow(context, str("morphe_word_popup_scale_title"),
                70, 180, 10, popupScale, v -> v + "%", Settings.CAPTION_WORD_POPUP_SCALE::save));

        int popupOpacity = Math.max(50, Math.min(100, Settings.CAPTION_WORD_POPUP_OPACITY.get()));
        sliderCard.addView(makeSliderRow(context, str("morphe_word_popup_opacity_title"),
                50, 100, 5, popupOpacity, v -> v + "%", Settings.CAPTION_WORD_POPUP_OPACITY::save));

        body.addView(sliderCard);

        // Actions
        body.addView(spacer(context, 10));
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setWeightSum(2f);
        TextView editorBtn = makePillButton(context, str("morphe_dual_captions_full_editor"), true);
        editorBtn.setGravity(Gravity.CENTER);
        editorBtn.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(10));
        editorBtn.setOnClickListener(v -> CaptionAppearanceEditor.show(context));

        TextView resetBtn = makePillButton(context, str("morphe_dual_captions_reset_style"), false);
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(10));
        resetBtn.setOnClickListener(v -> {
            Settings.BILINGUAL_CAPTION_STYLE.save("");
            Settings.CAPTION_STYLE.save("");
            Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.save("");
            Settings.BILINGUAL_CAPTION_SCALE.save(100);
            Settings.CAPTION_SCALE.save(100);
            Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.save(-1);
            Settings.BILINGUAL_CAPTION_POSITION.save(-1);
            Settings.CAPTION_POSITION.save(-1);
            Settings.BILINGUAL_CAPTION_WIDTH_MODE.save(-1);
            Settings.CAPTION_WIDTH_MODE.save(-1);
            Settings.BILINGUAL_CAPTION_GAP.save(-1);
            Settings.CAPTION_WORD_POPUP_SCALE.save(100);
            Settings.CAPTION_WORD_POPUP_OPACITY.save(94);
            CaptionTracks.refreshCaptionAppearance();
            Utils.showToastShort(str("morphe_dual_captions_reset_toast"));
            rebuildStyle.run();
        });
        addWeighted(actions, editorBtn, 0, Dim.dp(4));
        addWeighted(actions, resetBtn, Dim.dp(4), 0);
        body.addView(actions);
        return body;
    }

    private static void applyStylePreset(int preset) {
        Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
        CaptionAppearanceStyle primary = CaptionAppearanceStyle.DEFAULT;
        CaptionAppearanceStyle secondary = CaptionAppearanceStyle.DEFAULT;
        switch (preset) {
            case 0 -> { // Classic: white text, black 70% bg
                primary = primary.with(Field.TEXT_COLOR, 0).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 7).with(Field.TEXT_OPACITY, 10);
                secondary = secondary.with(Field.TEXT_COLOR, 0).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 7).with(Field.TEXT_OPACITY, 10);
            }
            case 1 -> { // Study (Language Reactor): white primary, yellow secondary, black 70% bg
                primary = primary.with(Field.TEXT_COLOR, 0).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 7).with(Field.TEXT_OPACITY, 10);
                secondary = secondary.with(Field.TEXT_COLOR, 2).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 7).with(Field.TEXT_OPACITY, 10);
            }
            case 2 -> { // Cinema: white text + strong outline, transparent bg
                primary = primary.with(Field.TEXT_COLOR, 0).with(Field.LINE_OPACITY, 0).with(Field.SHADOW, CaptionAppearanceStyle.OUTLINE).with(Field.TEXT_OPACITY, 10);
                secondary = secondary.with(Field.TEXT_COLOR, 2).with(Field.LINE_OPACITY, 0).with(Field.SHADOW, CaptionAppearanceStyle.OUTLINE).with(Field.TEXT_OPACITY, 10);
            }
            case 3 -> { // Soft: cyan secondary, black 40% bg
                primary = primary.with(Field.TEXT_COLOR, 0).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 4).with(Field.TEXT_OPACITY, 9);
                secondary = secondary.with(Field.TEXT_COLOR, 3).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 4).with(Field.TEXT_OPACITY, 9);
            }
            case 4 -> { // OLED: solid black 100% bg, high-contrast white & yellow text
                primary = primary.with(Field.TEXT_COLOR, 0).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 10).with(Field.TEXT_OPACITY, 10);
                secondary = secondary.with(Field.TEXT_COLOR, 2).with(Field.LINE_COLOR, 1).with(Field.LINE_OPACITY, 10).with(Field.TEXT_OPACITY, 10);
            }
            case 5 -> { // Minimal: clean transparent bg + outline, crisp white & cyan text
                primary = primary.with(Field.TEXT_COLOR, 0).with(Field.LINE_OPACITY, 0).with(Field.SHADOW, CaptionAppearanceStyle.OUTLINE).with(Field.TEXT_OPACITY, 9);
                secondary = secondary.with(Field.TEXT_COLOR, 3).with(Field.LINE_OPACITY, 0).with(Field.SHADOW, CaptionAppearanceStyle.OUTLINE).with(Field.TEXT_OPACITY, 8);
            }
        }
        Settings.BILINGUAL_CAPTION_STYLE.save(primary.encode());
        Settings.CAPTION_STYLE.save(primary.encode());
        Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.save(secondary.encode());
        CaptionTracks.refreshCaptionAppearance();
    }

    private static LinearLayout makeColorRow(Context context, String labelText, int activeIdx, IntAction onPick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, Dim.dp(3), 0, Dim.dp(6));
        row.addView(makeHint(context, labelText, TEXT_PRIMARY));

        LinearLayout swatches = new LinearLayout(context);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        swatches.setPadding(0, Dim.dp(4), 0, 0);
        List<View> views = new ArrayList<>();
        for (int i = 0; i < SWATCH_COLORS.length; i++) {
            final int idx = i;
            View circle = new View(context);
            circle.setBackground(makeSwatchDrawable(SWATCH_COLORS[i], i == activeIdx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Dim.dp(28), Dim.dp(28));
            lp.setMargins(0, 0, Dim.dp(8), 0);
            views.add(circle);
            circle.setOnClickListener(v -> {
                for (int j = 0; j < SWATCH_COLORS.length; j++) {
                    views.get(j).setBackground(makeSwatchDrawable(SWATCH_COLORS[j], j == idx));
                }
                onPick.accept(idx);
            });
            swatches.addView(circle, lp);
        }
        row.addView(swatches);
        return row;
    }

    private static GradientDrawable makeSwatchDrawable(int color, boolean selected) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(selected ? Dim.dp(3) : Dim.dp(1), selected ? ACCENT : 0x88FFFFFF);
        return d;
    }

    // -------------------------------------------------------------------------
    // Tab 3: AI & Free Translation API Settings + Live Tester
    // -------------------------------------------------------------------------
    @SuppressLint("SetTextI18n")
    private static LinearLayout buildApiTab(Context context, Dialog dialog, Runnable refreshBadge) {
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        body.addView(makeSectionLabel(context, str("morphe_caption_translate_provider_title")));
        CaptionTranslateProvider[] selected = {Settings.CAPTION_TRANSLATE_PROVIDER.get()};
        CaptionTranslateProvider[] providers = CaptionTranslateProvider.values();
        List<TextView> providerChips = new ArrayList<>();

        LinearLayout providerBox = makeCard(context);
        for (CaptionTranslateProvider p : providers) {
            TextView chip = makePillButton(context, providerFullName(p), p == selected[0]);
            chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setPadding(Dim.dp(10), Dim.dp(8), Dim.dp(10), Dim.dp(8));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.setMargins(0, Dim.dp(2), 0, Dim.dp(2));
            providerChips.add(chip);
            providerBox.addView(chip, cp);
        }
        body.addView(providerBox);

        // API Key + Show/Hide + Paste + Clear
        body.addView(spacer(context, 10));
        TextView keyLabel = makeSectionLabel(context, str("morphe_caption_translate_api_key_title"));
        body.addView(keyLabel);
        LinearLayout keyRow = new LinearLayout(context);
        keyRow.setOrientation(LinearLayout.HORIZONTAL);
        keyRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText keyInput = makeInput(context, str("morphe_caption_translate_api_key_hint"), true);
        keyInput.setText(loadInitialApiKey(selected[0]));
        boolean[] keyVisible = {false};

        TextView eyeBtn = makePillButton(context, "👁", false);
        eyeBtn.setPadding(Dim.dp(9), Dim.dp(10), Dim.dp(9), Dim.dp(10));
        eyeBtn.setOnClickListener(v -> {
            keyVisible[0] = !keyVisible[0];
            keyInput.setInputType(keyVisible[0]
                    ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            keyInput.setSelection(keyInput.getText().length());
        });

        TextView pasteBtn = makePillButton(context, str("morphe_dual_captions_paste"), false);
        pasteBtn.setPadding(Dim.dp(9), Dim.dp(10), Dim.dp(9), Dim.dp(10));
        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                    keyInput.setText(clip.getItemAt(0).getText().toString().trim());
                }
            }
        });

        TextView clearBtn = makePillButton(context, "✕", false);
        clearBtn.setPadding(Dim.dp(9), Dim.dp(10), Dim.dp(9), Dim.dp(10));
        clearBtn.setOnClickListener(v -> keyInput.setText(""));

        addWeighted(keyRow, keyInput, 0, Dim.dp(4));
        keyRow.addView(eyeBtn);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.setMargins(Dim.dp(4), 0, Dim.dp(4), 0);
        keyRow.addView(pasteBtn, pp);
        keyRow.addView(clearBtn);
        body.addView(keyRow);

        // Base URL
        TextView urlLabel = makeSectionLabel(context, str("morphe_caption_translate_base_url_title"));
        urlLabel.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
        EditText urlInput = makeInput(context, selected[0].defaultBaseUrl(), false);
        urlInput.setText(Settings.CAPTION_TRANSLATE_BASE_URL.get());
        body.addView(urlLabel);
        body.addView(urlInput);

        // Model + Suggested Model Chips
        TextView modelLabel = makeSectionLabel(context, str("morphe_caption_translate_model_title"));
        modelLabel.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
        EditText modelInput = makeInput(context, selected[0].defaultModel(), false);
        modelInput.setText(Settings.CAPTION_TRANSLATE_MODEL.get());
        HorizontalScrollView modelScroll = new HorizontalScrollView(context);
        modelScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout modelChipsRow = new LinearLayout(context);
        modelChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        modelChipsRow.setPadding(0, Dim.dp(4), 0, Dim.dp(4));
        modelScroll.addView(modelChipsRow);
        body.addView(modelLabel);
        body.addView(modelInput);
        body.addView(modelScroll);

        // AI Style & Prompt section
        TextView styleLabel = makeSectionLabel(context, str("morphe_caption_translate_style_title"));
        styleLabel.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
        body.addView(styleLabel);
        CaptionTranslateStyle[] selectedStyle = {Settings.CAPTION_TRANSLATE_STYLE.get()};
        CaptionTranslateStyle[] allStyles = CaptionTranslateStyle.values();
        List<TextView> styleChips = new ArrayList<>();
        HorizontalScrollView styleScroll = new HorizontalScrollView(context);
        styleScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout styleRow = new LinearLayout(context);
        styleRow.setOrientation(LinearLayout.HORIZONTAL);
        for (CaptionTranslateStyle st : allStyles) {
            TextView chip = makeModeChip(context, styleDisplayName(st));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setPadding(Dim.dp(10), Dim.dp(7), Dim.dp(10), Dim.dp(7));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.setMargins(0, 0, Dim.dp(6), 0);
            styleChips.add(chip);
            styleRow.addView(chip, sp);
        }
        styleScroll.addView(styleRow);
        body.addView(styleScroll);

        EditText customPromptInput = makeInput(context, str("morphe_caption_translate_custom_prompt_hint"), false);
        customPromptInput.setSingleLine(false);
        customPromptInput.setMinLines(2);
        customPromptInput.setText(Settings.CAPTION_TRANSLATE_CUSTOM_PROMPT.get());
        LinearLayout.LayoutParams cpp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cpp.setMargins(0, Dim.dp(6), 0, Dim.dp(4));
        body.addView(customPromptInput, cpp);

        // Temperature slider
        int[] tempVal = {Math.max(0, Math.min(100, Settings.CAPTION_TRANSLATE_TEMPERATURE.get()))};
        LinearLayout tempRow = makeSliderRow(context, str("morphe_caption_translate_temperature_title"),
                0, 100, 5, tempVal[0], v -> String.format(Locale.ROOT, "%.2f", v / 100.0), v -> tempVal[0] = v);
        body.addView(tempRow);

        // Fallback switch
        Switch fallbackSwitch = new Switch(context);
        fallbackSwitch.setText(str("morphe_caption_translate_fallback_title"));
        fallbackSwitch.setTextColor(TEXT_PRIMARY);
        fallbackSwitch.setChecked(Settings.CAPTION_TRANSLATE_FALLBACK.get());
        fallbackSwitch.setPadding(0, Dim.dp(6), 0, Dim.dp(6));
        body.addView(fallbackSwitch);

        // Word Lookup AI & Custom Prompt Card
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_word_ai_section_title")));
        LinearLayout wordAiCard = makeCard(context);

        Switch wordUseAiSwitch = new Switch(context);
        wordUseAiSwitch.setText(str("morphe_word_use_ai_title"));
        wordUseAiSwitch.setTextColor(TEXT_PRIMARY);
        wordUseAiSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        wordUseAiSwitch.setChecked(Settings.CAPTION_WORD_USE_AI.get());
        wordAiCard.addView(wordUseAiSwitch);

        String[] wordProviderOpts = {"", "GEMINI", "CLAUDE", "OPENAI", "GROQ", "OPENROUTER", "DEEPSEEK", "OPENAI_COMPATIBLE"};
        String[] wordProviderLabels = {
                str("morphe_word_ai_same_provider"), "Gemini", "Claude", "ChatGPT", "Groq", "OpenRouter", "DeepSeek", "Custom"
        };
        String[] selectedWordProvider = {Settings.CAPTION_WORD_AI_PROVIDER.get().trim().toUpperCase(Locale.ROOT)};
        HorizontalScrollView wpScroll = new HorizontalScrollView(context);
        wpScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout wpRow = new LinearLayout(context);
        wpRow.setOrientation(LinearLayout.HORIZONTAL);
        wpRow.setPadding(0, Dim.dp(6), 0, Dim.dp(6));
        List<TextView> wpChips = new ArrayList<>();
        for (int i = 0; i < wordProviderOpts.length; i++) {
            final String code = wordProviderOpts[i];
            TextView chip = makeModeChip(context, wordProviderLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setPadding(Dim.dp(9), Dim.dp(6), Dim.dp(9), Dim.dp(6));
            styleModeChip(chip, code.equals(selectedWordProvider[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, Dim.dp(5), 0);
            wpChips.add(chip);
            chip.setOnClickListener(v -> {
                selectedWordProvider[0] = code;
                for (int j = 0; j < wordProviderOpts.length; j++) {
                    styleModeChip(wpChips.get(j), wordProviderOpts[j].equals(code));
                }
            });
            wpRow.addView(chip, lp);
        }
        wpScroll.addView(wpRow);
        wordAiCard.addView(wpScroll);

        LinearLayout wordKeyRow = new LinearLayout(context);
        wordKeyRow.setOrientation(LinearLayout.HORIZONTAL);
        wordKeyRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText wordKeyInput = makeInput(context, str("morphe_word_ai_key_hint"), true);
        wordKeyInput.setText(Settings.CAPTION_WORD_AI_API_KEY.get());
        TextView wordPasteBtn = makePillButton(context, str("morphe_dual_captions_paste"), false);
        wordPasteBtn.setPadding(Dim.dp(9), Dim.dp(10), Dim.dp(9), Dim.dp(10));
        wordPasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                    wordKeyInput.setText(clip.getItemAt(0).getText().toString().trim());
                }
            }
        });
        TextView wordClearBtn = makePillButton(context, "✕", false);
        wordClearBtn.setPadding(Dim.dp(9), Dim.dp(10), Dim.dp(9), Dim.dp(10));
        wordClearBtn.setOnClickListener(v -> wordKeyInput.setText(""));
        addWeighted(wordKeyRow, wordKeyInput, 0, Dim.dp(4));
        wordKeyRow.addView(wordPasteBtn);
        LinearLayout.LayoutParams wcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wcp.setMargins(Dim.dp(4), 0, 0, 0);
        wordKeyRow.addView(wordClearBtn, wcp);
        wordAiCard.addView(wordKeyRow);

        TextView wordPromptLabel = makeHint(context, str("morphe_word_ai_prompt_title"), TEXT_SECONDARY);
        wordPromptLabel.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
        wordAiCard.addView(wordPromptLabel);

        EditText wordPromptInput = makeInput(context, CaptionWordTranslator.DEFAULT_PROMPT_TEMPLATE, false);
        wordPromptInput.setSingleLine(false);
        wordPromptInput.setMinLines(4);
        wordPromptInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        wordPromptInput.setText(Settings.CAPTION_WORD_AI_PROMPT.get());
        wordAiCard.addView(wordPromptInput);

        LinearLayout wordPromptActions = new LinearLayout(context);
        wordPromptActions.setOrientation(LinearLayout.HORIZONTAL);
        wordPromptActions.setPadding(0, Dim.dp(6), 0, 0);
        TextView resetPromptBtn = makePillButton(context, str("morphe_word_ai_prompt_reset"), false);
        resetPromptBtn.setGravity(Gravity.CENTER);
        resetPromptBtn.setPadding(Dim.dp(8), Dim.dp(7), Dim.dp(8), Dim.dp(7));
        resetPromptBtn.setOnClickListener(v -> wordPromptInput.setText(CaptionWordTranslator.DEFAULT_PROMPT_TEMPLATE));

        TextView testWordAiBtn = makePillButton(context, str("morphe_word_ai_test_btn"), true);
        testWordAiBtn.setGravity(Gravity.CENTER);
        testWordAiBtn.setPadding(Dim.dp(8), Dim.dp(7), Dim.dp(8), Dim.dp(7));
        addWeighted(wordPromptActions, resetPromptBtn, 0, Dim.dp(4));
        addWeighted(wordPromptActions, testWordAiBtn, Dim.dp(4), 0);
        wordAiCard.addView(wordPromptActions);
        body.addView(wordAiCard);

        // Status text for live API test
        TextView statusText = makeHint(context, "", TEXT_SECONDARY);
        statusText.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(6));
        body.addView(statusText);

        testWordAiBtn.setOnClickListener(v -> {
            CaptionTranslateProvider mainP = selected[0];
            CaptionTranslateProvider wordP = mainP;
            if (!selectedWordProvider[0].isEmpty()) {
                try {
                    wordP = CaptionTranslateProvider.valueOf(selectedWordProvider[0]);
                } catch (IllegalArgumentException ignored) {}
            }
            String wKey = wordKeyInput.getText().toString().trim();
            if (wKey.isEmpty()) wKey = keyInput.getText().toString().trim();
            String wUrl = wordP == mainP ? urlInput.getText().toString().trim() : "";
            if (wUrl.isEmpty()) wUrl = wordP.defaultBaseUrl();
            String wModel = wordP == mainP ? modelInput.getText().toString().trim() : "";
            if (wModel.isEmpty()) wModel = wordP.defaultModel();
            String wPrompt = wordPromptInput.getText().toString().trim();
            if (wPrompt.isEmpty()) wPrompt = CaptionWordTranslator.DEFAULT_PROMPT_TEMPLATE;
            CaptionWordTranslator.AiConfig cfg = new CaptionWordTranslator.AiConfig(
                    wordP, wKey, wUrl, wModel, wPrompt, tempVal[0]);
            if (!cfg.isReady()) {
                statusText.setTextColor(ERROR_COLOR);
                statusText.setText("✕ " + str("morphe_word_ai_missing_key"));
                return;
            }
            statusText.setTextColor(TEXT_SECONDARY);
            statusText.setText(str("morphe_word_ai_loading"));
            testWordAiBtn.setEnabled(false);
            Utils.runOnBackgroundThread(() -> {
                long startMs = System.nanoTime() / 1_000_000L;
                try {
                    CaptionWordTranslator wt = new CaptionWordTranslator(
                            Requester::openConnection, () -> System.nanoTime() / 1_000_000L);
                    String ans = wt.explainWithAi(cfg, "break", "Let's take a quick break before continuing.", "ar");
                    long elapsed = (System.nanoTime() / 1_000_000L) - startMs;
                    final String out = "✓ (" + elapsed + " ms)\n" + ans;
                    Utils.runOnMainThread(() -> {
                        statusText.setTextColor(OK_COLOR);
                        statusText.setText(out);
                        testWordAiBtn.setEnabled(true);
                    });
                } catch (Exception ex) {
                    String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                    Utils.runOnMainThread(() -> {
                        statusText.setTextColor(ERROR_COLOR);
                        statusText.setText("✕ " + msg);
                        testWordAiBtn.setEnabled(true);
                    });
                }
            });
        });

        Runnable syncFields = () -> {
            CaptionTranslateProvider p = selected[0];
            for (int i = 0; i < providers.length; i++) {
                styleModeChip(providerChips.get(i), providers[i] == p);
            }
            boolean showKey = p != CaptionTranslateProvider.GOOGLE_EDGE;
            keyLabel.setVisibility(showKey ? View.VISIBLE : View.GONE);
            keyRow.setVisibility(showKey ? View.VISIBLE : View.GONE);
            keyInput.setHint(p == CaptionTranslateProvider.MYMEMORY
                    ? str("morphe_dual_captions_mymemory_email_hint")
                    : str("morphe_caption_translate_api_key_hint"));
            urlLabel.setVisibility(p.usesBaseUrl() ? View.VISIBLE : View.GONE);
            urlInput.setVisibility(p.usesBaseUrl() ? View.VISIBLE : View.GONE);
            urlInput.setHint(p.defaultBaseUrl());

            boolean isLlm = p.isLlm();
            modelLabel.setVisibility(isLlm ? View.VISIBLE : View.GONE);
            modelInput.setVisibility(isLlm ? View.VISIBLE : View.GONE);
            modelInput.setHint(p.defaultModel());
            modelScroll.setVisibility(isLlm && p.suggestedModels().length > 0 ? View.VISIBLE : View.GONE);
            modelChipsRow.removeAllViews();
            for (String m : p.suggestedModels()) {
                TextView mChip = makePillButton(context, m, m.equals(modelInput.getText().toString().trim()));
                mChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                mChip.setPadding(Dim.dp(8), Dim.dp(5), Dim.dp(8), Dim.dp(5));
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mp.setMargins(0, 0, Dim.dp(5), 0);
                mChip.setOnClickListener(v -> {
                    modelInput.setText(m);
                    for (int k = 0; k < modelChipsRow.getChildCount(); k++) {
                        View child = modelChipsRow.getChildAt(k);
                        if (child instanceof TextView tv) {
                            styleModeChip(tv, tv == mChip);
                        }
                    }
                });
                modelChipsRow.addView(mChip, mp);
            }

            styleLabel.setVisibility(isLlm ? View.VISIBLE : View.GONE);
            styleScroll.setVisibility(isLlm ? View.VISIBLE : View.GONE);
            customPromptInput.setVisibility(isLlm && selectedStyle[0] == CaptionTranslateStyle.CUSTOM ? View.VISIBLE : View.GONE);
            tempRow.setVisibility(isLlm ? View.VISIBLE : View.GONE);
            fallbackSwitch.setVisibility(showKey ? View.VISIBLE : View.GONE);

            for (int i = 0; i < allStyles.length; i++) {
                styleModeChip(styleChips.get(i), allStyles[i] == selectedStyle[0]);
            }
        };

        for (int i = 0; i < providers.length; i++) {
            final CaptionTranslateProvider p = providers[i];
            providerChips.get(i).setOnClickListener(v -> {
                CaptionTranslateProvider prev = selected[0];
                selected[0] = p;
                if (prev != p && prev.usesBaseUrl()) {
                    urlInput.setText("");
                }
                urlInput.setHint(p.defaultBaseUrl());
                if (prev != p && p.isLlm()) {
                    modelInput.setText(p.defaultModel());
                }
                syncFields.run();
            });
        }
        for (int i = 0; i < allStyles.length; i++) {
            final CaptionTranslateStyle st = allStyles[i];
            styleChips.get(i).setOnClickListener(v -> {
                selectedStyle[0] = st;
                syncFields.run();
            });
        }
        syncFields.run();

        // Test & Save buttons
        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setWeightSum(2f);
        btnRow.setPadding(0, Dim.dp(6), 0, Dim.dp(6));

        Button testBtn = new Button(context);
        testBtn.setText(str("morphe_dual_captions_test_api"));
        testBtn.setAllCaps(false);
        testBtn.setTextColor(TEXT_PRIMARY);
        testBtn.setBackground(roundedRect(CHIP_BG, Dim.dp(10), 0, 0));

        Button saveBtn = new Button(context);
        saveBtn.setText(str("morphe_dual_captions_save"));
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setBackground(roundedRect(ACCENT, Dim.dp(10), 0, 0));

        testBtn.setOnClickListener(v -> {
            CaptionTranslateProvider p = selected[0];
            String key = keyInput.getText().toString().trim();
            String url = urlInput.getText().toString().trim();
            if (url.isEmpty()) url = p.defaultBaseUrl();
            String model = modelInput.getText().toString().trim();
            if (model.isEmpty()) model = p.defaultModel();
            String target = effectivePrimaryLanguage();
            if ("video".equalsIgnoreCase(target) || "default".equalsIgnoreCase(target)) target = "ar";
            CaptionTranslateStyle st = selectedStyle[0];
            String customPrompt = customPromptInput.getText().toString().trim();
            int temperature = tempVal[0];

            statusText.setTextColor(TEXT_SECONDARY);
            statusText.setText(str("morphe_dual_captions_testing_api"));
            testBtn.setEnabled(false);

            final String fUrl = url;
            final String fModel = model;
            final String fTarget = target;
            Utils.runOnBackgroundThread(() -> {
                long startMs = System.nanoTime() / 1_000_000L;
                try {
                    String sample = "Hello, welcome to dual subtitles!";
                    String translated;
                    if (p == CaptionTranslateProvider.GOOGLE_EDGE) {
                        CaptionBlockTranslator freeOnly = new CaptionBlockTranslator(
                                Requester::openConnection, () -> System.nanoTime() / 1_000_000L);
                        CaptionBlockTranslator.Source src = freeOnly.forDocument(() -> true);
                        CaptionSession.TranslationBatch batch = src.translateBatch(
                                "en", fTarget, List.of(sample), () -> true, () -> true, s -> {});
                        translated = batch.values().get(0);
                        if (translated == null) throw new Exception("Free endpoint returned empty result");
                    } else {
                        CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                                p, key, fUrl, fModel, false, st, customPrompt, temperature);
                        if (!cfg.isActive()) {
                            throw new IllegalStateException("API key or URL is missing");
                        }
                        CaptionExternalTranslator ext = new CaptionExternalTranslator(
                                Requester::openConnection, () -> System.nanoTime() / 1_000_000L, () -> cfg);
                        long deadline = (System.nanoTime() / 1_000_000L) + 15_000L;
                        translated = ext.translate(cfg, "en", fTarget, List.of(sample), deadline, () -> true, null, null).get(0);
                    }
                    long elapsed = (System.nanoTime() / 1_000_000L) - startMs;
                    final String out = "✓ (" + elapsed + " ms) " + translated;
                    Utils.runOnMainThread(() -> {
                        statusText.setTextColor(OK_COLOR);
                        statusText.setText(out);
                        testBtn.setEnabled(true);
                    });
                } catch (Exception ex) {
                    String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                    Utils.runOnMainThread(() -> {
                        statusText.setTextColor(ERROR_COLOR);
                        statusText.setText("✕ " + msg);
                        testBtn.setEnabled(true);
                    });
                }
            });
        });

        saveBtn.setOnClickListener(v -> {
            Settings.CAPTION_TRANSLATE_PROVIDER.save(selected[0]);
            Settings.CAPTION_TRANSLATE_API_KEY.save(keyInput.getText().toString().trim());
            Settings.CAPTION_TRANSLATE_BASE_URL.save(urlInput.getText().toString().trim());
            Settings.CAPTION_TRANSLATE_MODEL.save(modelInput.getText().toString().trim());
            Settings.CAPTION_TRANSLATE_STYLE.save(selectedStyle[0]);
            Settings.CAPTION_TRANSLATE_CUSTOM_PROMPT.save(customPromptInput.getText().toString().trim());
            Settings.CAPTION_TRANSLATE_TEMPERATURE.save(tempVal[0]);
            Settings.CAPTION_TRANSLATE_FALLBACK.save(fallbackSwitch.isChecked());
            Settings.CAPTION_WORD_USE_AI.save(wordUseAiSwitch.isChecked());
            Settings.CAPTION_WORD_AI_PROVIDER.save(selectedWordProvider[0]);
            Settings.CAPTION_WORD_AI_API_KEY.save(wordKeyInput.getText().toString().trim());
            Settings.CAPTION_WORD_AI_PROMPT.save(wordPromptInput.getText().toString().trim());
            CaptionTracks.resetCaptionTranslator();
            refreshBadge.run();
            Utils.showToastShort(str("morphe_dual_captions_api_saved_toast"));
        });

        addWeighted(btnRow, testBtn, 0, Dim.dp(4));
        addWeighted(btnRow, saveBtn, Dim.dp(4), 0);
        body.addView(btnRow);

        TextView clearCacheBtn = makePillButton(context,
                "🗑 " + str("morphe_dual_captions_clear_cache") + " (" + CaptionWordTranslator.cacheSize() + ")", false);
        clearCacheBtn.setGravity(Gravity.CENTER);
        clearCacheBtn.setPadding(Dim.dp(10), Dim.dp(8), Dim.dp(10), Dim.dp(8));
        LinearLayout.LayoutParams ccp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ccp.setMargins(0, Dim.dp(4), 0, 0);
        clearCacheBtn.setOnClickListener(v -> {
            CaptionWordTranslator.clearCache();
            CaptionTracks.resetCaptionTranslator();
            clearCacheBtn.setText("🗑 " + str("morphe_dual_captions_clear_cache") + " (0)");
            Utils.showToastShort(str("morphe_dual_captions_cache_cleared"));
        });
        body.addView(clearCacheBtn, ccp);
        return body;
    }

    // -------------------------------------------------------------------------
    // Tab 4: Codec & Data Saver (Smart Save AV1->VP9->AVC, Encoding Cap, MB/h)
    // -------------------------------------------------------------------------
    @SuppressLint("SetTextI18n")
    private static LinearLayout buildCodecTab(Context context, Runnable refreshBadge) {
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        VideoCodec[] selectedCodec = {Settings.VIDEO_CODEC.get()};
        DataSaverProfile[] selectedProfile = {Settings.DATA_SAVER_PROFILE.get()};
        int[] selectedCap = {Settings.CODEC_BITRATE_CAP_RES.get()};

        // Live status card
        body.addView(makeSectionLabel(context, str("morphe_codec_panel_status_title")));
        LinearLayout statusCard = makeCard(context);
        TextView netLine = makeHint(context, "", TEXT_PRIMARY);
        TextView decoderLine = makeHint(context, DisableVideoCodecsPatch.describeAv1Decoders(), TEXT_SECONDARY);
        decoderLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        TextView videoCodecLine = makeHint(context,
                RememberVideoQualityPatch.describeCurrentVideoCodecs(VideoInformation.getVideoId()), ACCENT);
        videoCodecLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        TextView estimateLine = makeHint(context, "", OK_COLOR);
        estimateLine.setTypeface(Typeface.DEFAULT_BOLD);
        statusCard.addView(netLine);
        statusCard.addView(decoderLine);
        statusCard.addView(videoCodecLine);
        statusCard.addView(estimateLine);
        body.addView(statusCard);

        // Switches (declared before refreshStatus so live estimate reflects HDR/mobile toggles)
        Switch forceAv1Switch = new Switch(context);
        Switch autoFallbackSwitch = new Switch(context);
        Switch mobileOnlySwitch = new Switch(context);
        Switch autoNoHdrSwitch = new Switch(context);

        Runnable refreshStatus = () -> {
            boolean isMobile = Utils.getNetworkType() == Utils.NetworkType.MOBILE;
            netLine.setText(isMobile ? "📶 Mobile data (metered)" : "📡 Wi-Fi");
            videoCodecLine.setText("Video: " + RememberVideoQualityPatch.describeCurrentVideoCodecs(VideoInformation.getVideoId()));
            int effRes = CodecDataSaverPolicy.effectiveQualityCap(
                    -2, selectedProfile[0], selectedCap[0], isMobile, mobileOnlySwitch.isChecked());
            int estRes = effRes > 0 ? effRes : 1080;
            boolean hdrOn = !Settings.DISABLE_HDR_VIDEO.get()
                    && !(autoNoHdrSwitch.isChecked() && selectedProfile[0].savesHdr()
                    && (!mobileOnlySwitch.isChecked() || isMobile));
            int mb = CodecDataSaverPolicy.estimateMbPerHour(estRes, selectedCodec[0].name(), hdrOn);
            int savedPct = CodecDataSaverPolicy.estimateSavingsPercent(estRes, selectedCodec[0].name(), hdrOn);
            estimateLine.setText("≈ " + mb + " MB/h  (" + (effRes > 0 ? effRes + "p" : "Auto")
                    + " · " + selectedCodec[0].name() + (savedPct > 0 ? " · −" + savedPct + "%" : "") + ")");
        };

        // Codec mode chips
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_codec_panel_mode_title")));
        LinearLayout codecBox = makeCard(context);
        VideoCodec[] codecValues = VideoCodec.values();
        String[] codecLabels = {
                str("morphe_video_codec_entry_default"),
                str("morphe_video_codec_entry_smart_save"),
                str("morphe_video_codec_entry_av1"),
                "VP9",
                "AVC (H.264)"
        };
        List<TextView> codecChips = new ArrayList<>();
        for (int i = 0; i < codecValues.length; i++) {
            final VideoCodec vc = codecValues[i];
            TextView chip = makePillButton(context, codecLabels[i], vc == selectedCodec[0]);
            chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setPadding(Dim.dp(10), Dim.dp(8), Dim.dp(10), Dim.dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, Dim.dp(2), 0, Dim.dp(2));
            codecChips.add(chip);
            chip.setOnClickListener(v -> {
                selectedCodec[0] = vc;
                for (int j = 0; j < codecValues.length; j++) {
                    styleModeChip(codecChips.get(j), codecValues[j] == vc);
                }
                if (vc == VideoCodec.SMART_SAVE || vc == VideoCodec.AV1) {
                    forceAv1Switch.setChecked(true);
                }
                refreshStatus.run();
            });
            codecBox.addView(chip, lp);
        }
        body.addView(codecBox);

        // Data Saver Profile chips (encoding / quality cap)
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_codec_panel_profile_title")));
        HorizontalScrollView profScroll = new HorizontalScrollView(context);
        profScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout profRow = new LinearLayout(context);
        profRow.setOrientation(LinearLayout.HORIZONTAL);
        DataSaverProfile[] profValues = DataSaverProfile.values();
        String[] profLabels = {
                str("morphe_saver_profile_max"),
                str("morphe_saver_profile_balanced"),
                str("morphe_saver_profile_saver"),
                str("morphe_saver_profile_ultra")
        };
        List<TextView> profChips = new ArrayList<>();
        for (int i = 0; i < profValues.length; i++) {
            final DataSaverProfile pr = profValues[i];
            TextView chip = makeModeChip(context, profLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setPadding(Dim.dp(10), Dim.dp(7), Dim.dp(10), Dim.dp(7));
            styleModeChip(chip, pr == selectedProfile[0]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, Dim.dp(5), 0);
            profChips.add(chip);
            chip.setOnClickListener(v -> {
                selectedProfile[0] = pr;
                selectedCap[0] = 0; // Let profile govern cap unless user overrides below.
                for (int j = 0; j < profValues.length; j++) {
                    styleModeChip(profChips.get(j), profValues[j] == pr);
                }
                refreshStatus.run();
            });
            profRow.addView(chip, lp);
        }
        profScroll.addView(profRow);
        body.addView(profScroll);

        // Explicit Resolution Cap chips
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_codec_panel_res_cap_title")));
        HorizontalScrollView resScroll = new HorizontalScrollView(context);
        resScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout resRow = new LinearLayout(context);
        resRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] resCaps = {0, 1080, 720, 480, 360, 240, 144};
        List<TextView> resChips = new ArrayList<>();
        for (int r : resCaps) {
            final int capVal = r;
            TextView chip = makeModeChip(context, r == 0 ? "Auto" : r + "p");
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setPadding(Dim.dp(10), Dim.dp(7), Dim.dp(10), Dim.dp(7));
            styleModeChip(chip, capVal == selectedCap[0]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, Dim.dp(5), 0);
            resChips.add(chip);
            chip.setOnClickListener(v -> {
                selectedCap[0] = capVal;
                for (int j = 0; j < resCaps.length; j++) {
                    styleModeChip(resChips.get(j), resCaps[j] == capVal);
                }
                refreshStatus.run();
            });
            resRow.addView(chip, lp);
        }
        resScroll.addView(resRow);
        body.addView(resScroll);

        // Toggles card
        body.addView(spacer(context, 10));
        LinearLayout toggleCard = makeCard(context);
        forceAv1Switch.setText(str("morphe_force_av1_codec_title"));
        forceAv1Switch.setTextColor(TEXT_PRIMARY);
        forceAv1Switch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        forceAv1Switch.setChecked(Settings.FORCE_AV1_CODEC.get());
        autoFallbackSwitch.setText(str("morphe_codec_panel_autofallback_title"));
        autoFallbackSwitch.setTextColor(TEXT_PRIMARY);
        autoFallbackSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        autoFallbackSwitch.setChecked(!Settings.FORCE_AV1_STRICT.get());
        autoFallbackSwitch.setPadding(0, Dim.dp(6), 0, 0);
        mobileOnlySwitch.setText(str("morphe_data_saver_mobile_only_title"));
        mobileOnlySwitch.setTextColor(TEXT_PRIMARY);
        mobileOnlySwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mobileOnlySwitch.setChecked(Settings.DATA_SAVER_MOBILE_ONLY.get());
        mobileOnlySwitch.setPadding(0, Dim.dp(6), 0, 0);
        autoNoHdrSwitch.setText(str("morphe_data_saver_auto_no_hdr_title"));
        autoNoHdrSwitch.setTextColor(TEXT_PRIMARY);
        autoNoHdrSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        autoNoHdrSwitch.setChecked(Settings.DATA_SAVER_AUTO_NO_HDR.get());
        autoNoHdrSwitch.setPadding(0, Dim.dp(6), 0, 0);

        mobileOnlySwitch.setOnCheckedChangeListener((b, c) -> refreshStatus.run());
        autoNoHdrSwitch.setOnCheckedChangeListener((b, c) -> refreshStatus.run());

        toggleCard.addView(forceAv1Switch);
        toggleCard.addView(autoFallbackSwitch);
        toggleCard.addView(mobileOnlySwitch);
        toggleCard.addView(autoNoHdrSwitch);
        body.addView(toggleCard);

        refreshStatus.run();

        Button applyBtn = new Button(context);
        applyBtn.setText(str("morphe_codec_panel_apply"));
        applyBtn.setAllCaps(false);
        applyBtn.setTextColor(Color.WHITE);
        applyBtn.setBackground(roundedRect(ACCENT, Dim.dp(10), 0, 0));
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abp.setMargins(0, Dim.dp(10), 0, Dim.dp(4));
        applyBtn.setOnClickListener(v -> {
            Settings.VIDEO_CODEC.save(selectedCodec[0]);
            Settings.DATA_SAVER_PROFILE.save(selectedProfile[0]);
            Settings.CODEC_BITRATE_CAP_RES.save(selectedCap[0]);
            Settings.FORCE_AV1_CODEC.save(forceAv1Switch.isChecked());
            Settings.FORCE_AV1_STRICT.save(!autoFallbackSwitch.isChecked());
            Settings.DATA_SAVER_MOBILE_ONLY.save(mobileOnlySwitch.isChecked());
            Settings.DATA_SAVER_AUTO_NO_HDR.save(autoNoHdrSwitch.isChecked());
            // Mirror cap directly onto YouTube's default quality setting for immediate effect.
            int effectiveCap = CodecDataSaverPolicy.effectiveQualityCap(
                    -2, selectedProfile[0], selectedCap[0], true, false);
            int targetQuality = effectiveCap > 0 ? effectiveCap : -2;
            Settings.VIDEO_QUALITY_DEFAULT_MOBILE.save(targetQuality);
            if (!mobileOnlySwitch.isChecked()) {
                Settings.VIDEO_QUALITY_DEFAULT_WIFI.save(targetQuality);
            }
            DisableVideoCodecsPatch.resetCodecCache();
            refreshBadge.run();
            refreshStatus.run();
            Utils.showToastLong(str("morphe_codec_panel_applied_toast"));
        });
        body.addView(applyBtn, abp);
        return body;
    }

    private static String loadInitialApiKey(CaptionTranslateProvider provider) {
        String key = Settings.CAPTION_TRANSLATE_API_KEY.get();
        if (key.isEmpty()) {
            if (provider == CaptionTranslateProvider.DEEPL) return Settings.TRANSLATE_DEEPL_API_KEY.get();
            if (provider == CaptionTranslateProvider.OPENROUTER) return Settings.VOT_OPENROUTER_API_KEY.get();
        }
        return key;
    }

    // -------------------------------------------------------------------------
    // Shared helpers
    // -------------------------------------------------------------------------
    private static DisplayMode currentMode() {
        String savedPrimary = Settings.DUAL_CAPTIONS_SAVED_PRIMARY.get();
        String secondary = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        boolean dualOn = Settings.DUAL_CAPTIONS_ENABLED.get();
        if (dualOn && CaptionLanguage.hasSecondaryPreference(secondary)) return DisplayMode.DUAL;
        if (!savedPrimary.isEmpty()) return DisplayMode.SECONDARY_ONLY;
        return dualOn ? DisplayMode.PRIMARY_ONLY : DisplayMode.OFF;
    }

    private static void applyMode(DisplayMode mode) {
        String savedPrimary = Settings.DUAL_CAPTIONS_SAVED_PRIMARY.get();
        String currentPrimary = effectivePrimaryLanguage();
        String secondary = effectiveSecondaryLanguage();
        switch (mode) {
            case DUAL -> {
                String restoredPrimary = savedPrimary.isEmpty() ? currentPrimary : savedPrimary;
                Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
                if (!CaptionLanguage.hasSecondaryPreference(secondary)) secondary = "en";
                Settings.STABLE_CAPTION_BLOCKS.save(true);
                CaptionTracks.applyLanguagesAndMode(restoredPrimary, secondary, true);
            }
            case PRIMARY_ONLY -> {
                String restoredPrimary = savedPrimary.isEmpty() ? currentPrimary : savedPrimary;
                Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
                CaptionTracks.applyLanguagesAndMode(restoredPrimary, secondary, false);
            }
            case SECONDARY_ONLY -> {
                String originalPrimary = savedPrimary.isEmpty() ? currentPrimary : savedPrimary;
                if (!CaptionLanguage.hasSecondaryPreference(secondary)) secondary = "en";
                Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save(originalPrimary);
                CaptionTracks.applyLanguagesAndMode(secondary, secondary, false);
            }
            case OFF -> {
                if (!savedPrimary.isEmpty()) {
                    Settings.CAPTION_LANGUAGE_ORDER.save(savedPrimary);
                    Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
                }
                CaptionTracks.setDualCaptionsEnabled(false);
            }
        }
    }

    private static String effectivePrimaryLanguage() {
        String saved = Settings.DUAL_CAPTIONS_SAVED_PRIMARY.get();
        if (!saved.isEmpty()) return saved;
        String first = CaptionLanguageChoices.primaryPreference();
        return "off".equalsIgnoreCase(first) ? "ar" : first;
    }

    private static String effectiveSecondaryLanguage() {
        String sec = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        return CaptionLanguage.hasSecondaryPreference(sec) ? sec : "en";
    }

    private static void savePrimaryStyleField(Field field, int step) {
        int clamped = Math.max(0, Math.min(field.max, step));
        CaptionAppearanceStyle bi = CaptionAppearanceStyle.decode(Settings.BILINGUAL_CAPTION_STYLE.get());
        Settings.BILINGUAL_CAPTION_STYLE.save(bi.with(field, clamped).encode());
        CaptionAppearanceStyle single = CaptionAppearanceStyle.decode(Settings.CAPTION_STYLE.get());
        Settings.CAPTION_STYLE.save(single.with(field, clamped).encode());
    }

    private static void saveSharedStyleField(Field field, int step) {
        savePrimaryStyleField(field, step);
        if (Settings.BILINGUAL_CAPTION_INDEPENDENT.get()
                && !Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.get().isEmpty()) {
            int clamped = Math.max(0, Math.min(field.max, step));
            CaptionAppearanceStyle sec = CaptionAppearanceStyle.decode(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.get());
            Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.save(sec.with(field, clamped).encode());
        }
    }

    private static int readStyleField(String encoded, Field field, int fallback) {
        int v = CaptionAppearanceStyle.decode(encoded).get(field);
        return v < 0 ? fallback : v;
    }

    private static int readOpacityPercent(Field field, int fallback) {
        int v = CaptionAppearanceStyle.decode(Settings.BILINGUAL_CAPTION_STYLE.get()).get(field);
        return v < 0 ? fallback : Math.min(100, v * 10);
    }

    private static LinearLayout makePositionSlider(Context context, int currentPos,
                                                   TextView[] valueRef, SeekBar[] seekRef) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Dim.dp(4), 0, Dim.dp(4));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView label = makeHint(context, str("morphe_dual_captions_position"), TEXT_PRIMARY);
        TextView val = makeHint(context, formatPos(currentPos), ACCENT);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(val);
        box.addView(top);

        SeekBar bar = new SeekBar(context);
        bar.setMax(101);
        bar.setProgress(currentPos < 0 ? 0 : Math.min(100, currentPos) + 1);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pos = progress == 0 ? -1 : progress - 1;
                val.setText(formatPos(pos));
                if (fromUser) {
                    Settings.BILINGUAL_CAPTION_POSITION.save(pos);
                    Settings.CAPTION_POSITION.save(pos);
                    CaptionTracks.refreshCaptionAppearance();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(bar);
        valueRef[0] = val;
        seekRef[0] = bar;
        return box;
    }

    private static String formatPos(int pos) {
        return pos < 0 ? str("morphe_caption_position_automatic") : pos + "%";
    }

    private interface IntAction { void accept(int value); }
    private interface IntFormatter { String format(int value); }
    private interface StringAction { void accept(String value); }

    private static LinearLayout makeSliderRow(Context context, String title, int min, int max, int step,
                                              int initial, IntFormatter fmt, IntAction onChange) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Dim.dp(4), 0, Dim.dp(4));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView label = makeHint(context, title, TEXT_PRIMARY);
        TextView val = makeHint(context, fmt.format(initial), ACCENT);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(val);
        box.addView(top);

        int steps = Math.max(1, (max - min) / step);
        SeekBar bar = new SeekBar(context);
        bar.setMax(steps);
        bar.setProgress(Math.max(0, Math.min(steps, Math.round((initial - min) / (float) step))));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int value = min + progress * step;
                val.setText(fmt.format(value));
                if (fromUser) onChange.accept(value);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(bar);
        return box;
    }

    private static void showLanguagePicker(Context context, boolean isPrimary, String current, StringAction onPick) {
        Dialog picker = new Dialog(context);
        picker.requestWindowFeature(Window.FEATURE_NO_TITLE);
        picker.setCanceledOnTouchOutside(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(roundedRect(SURFACE_BG, Dim.dp(16), 0x33FFFFFF, Dim.dp(1)));
        root.setPadding(Dim.dp(14), Dim.dp(12), Dim.dp(14), Dim.dp(12));

        TextView heading = new TextView(context);
        heading.setText(str(isPrimary ? "morphe_dual_captions_pick_primary" : "morphe_dual_captions_pick_secondary"));
        heading.setTextColor(TEXT_PRIMARY);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(heading);

        EditText search = makeInput(context, str("morphe_dual_captions_search_language"), false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.setMargins(0, Dim.dp(8), 0, Dim.dp(8));
        root.addView(search, sp);

        Set<String> all = new LinkedHashSet<>();
        all.add("video");
        all.add("default");
        Collections.addAll(all, PINNED_LANGUAGES);
        all.addAll(CaptionLanguage.pickerValues(List.of(current)));
        List<String> codes = new ArrayList<>(all);

        ScrollView scroll = new ScrollView(context);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(340)));

        Runnable[] populate = new Runnable[1];
        populate[0] = () -> {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            list.removeAllViews();
            for (String code : codes) {
                String name = displayLanguageName(code);
                if (!query.isEmpty()
                        && !code.toLowerCase(Locale.ROOT).contains(query)
                        && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
                TextView row = makePillButton(context, name + "  (" + code + ")", code.equalsIgnoreCase(current));
                row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                row.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.setMargins(0, Dim.dp(3), 0, Dim.dp(3));
                row.setOnClickListener(v -> { onPick.accept(code); picker.dismiss(); });
                list.addView(row, rp);
            }
        };
        populate[0].run();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { populate[0].run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        picker.setContentView(root);
        Window w = picker.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(32), Dim.dp(380));
            w.setAttributes(lp);
        }
        CaptionDialogs.show(picker, () -> {});
    }

    private static String providerShortName(CaptionTranslateProvider p) {
        return switch (p) {
            case GOOGLE_EDGE -> "Google/Edge";
            case MYMEMORY -> "MyMemory";
            case DEEPL -> "DeepL";
            case GEMINI -> "Gemini";
            case OPENAI -> "OpenAI";
            case GROQ -> "Groq";
            case OPENROUTER -> "OpenRouter";
            case DEEPSEEK -> "DeepSeek";
            case CLAUDE -> "Claude";
            case OPENAI_COMPATIBLE -> "Custom AI";
            case LIBRETRANSLATE -> "Libre";
        };
    }

    private static String providerFullName(CaptionTranslateProvider p) {
        return switch (p) {
            case GOOGLE_EDGE -> str("morphe_caption_translate_provider_google_edge");
            case MYMEMORY -> str("morphe_caption_translate_provider_mymemory");
            case DEEPL -> "DeepL API";
            case GEMINI -> "Google Gemini AI";
            case OPENAI -> "OpenAI (ChatGPT)";
            case GROQ -> str("morphe_caption_translate_provider_groq");
            case OPENROUTER -> str("morphe_caption_translate_provider_openrouter");
            case DEEPSEEK -> "DeepSeek AI";
            case CLAUDE -> "Anthropic Claude";
            case OPENAI_COMPATIBLE -> str("morphe_caption_translate_provider_openai");
            case LIBRETRANSLATE -> "LibreTranslate";
        };
    }

    private static String styleDisplayName(CaptionTranslateStyle st) {
        return switch (st) {
            case NATURAL -> str("morphe_caption_translate_style_natural");
            case LITERAL -> str("morphe_caption_translate_style_literal");
            case SIMPLE_ARABIC -> str("morphe_caption_translate_style_simple_ar");
            case EGYPTIAN -> str("morphe_caption_translate_style_egyptian");
            case TECHNICAL -> str("morphe_caption_translate_style_technical");
            case CUSTOM -> str("morphe_caption_translate_style_custom");
        };
    }

    private static String displayLanguageName(String code) {
        if ("video".equalsIgnoreCase(code)) return str("morphe_dual_captions_lang_video");
        if ("default".equalsIgnoreCase(code)) return str("morphe_dual_captions_lang_app");
        Locale locale = Locale.forLanguageTag(code);
        String name = locale.getDisplayName(locale);
        return name == null || name.isEmpty() ? code : name;
    }

    private static TextView makeSectionLabel(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(TEXT_SECONDARY);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(Dim.dp(2), Dim.dp(2), Dim.dp(2), Dim.dp(6));
        return view;
    }

    private static TextView makeHint(Context context, String text, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        return view;
    }

    private static LinearLayout makeCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedRect(CARD_BG, Dim.dp(12), DIVIDER, Dim.dp(1)));
        card.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
        return card;
    }

    private static TextView makeLangButton(Context context) {
        TextView btn = new TextView(context);
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(TEXT_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setBackground(roundedRect(CHIP_BG, Dim.dp(10), DIVIDER, Dim.dp(1)));
        btn.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(10));
        return btn;
    }

    private static TextView makeModeChip(Context context, String label) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setGravity(Gravity.CENTER);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(8));
        styleModeChip(chip, false);
        return chip;
    }

    private static void styleModeChip(TextView chip, boolean active) {
        chip.setTextColor(active ? ACCENT : TEXT_PRIMARY);
        chip.setBackground(roundedRect(active ? ACCENT_DARK : CHIP_BG, Dim.dp(10),
                active ? ACCENT : DIVIDER, Dim.dp(1)));
    }

    private static TextView makePillButton(Context context, String text, boolean accent) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setTextColor(accent ? ACCENT : TEXT_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setBackground(roundedRect(accent ? ACCENT_DARK : CHIP_BG, Dim.dp(10),
                accent ? ACCENT : DIVIDER, Dim.dp(1)));
        return btn;
    }

    private static EditText makeInput(Context context, String hint, boolean secret) {
        EditText input = new EditText(context);
        input.setHint(hint);
        input.setHintTextColor(0x88AAB4C4);
        input.setTextColor(TEXT_PRIMARY);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        input.setSingleLine(true);
        if (secret) input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setBackground(roundedRect(CARD_BG, Dim.dp(10), DIVIDER, Dim.dp(1)));
        input.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
        return input;
    }

    private static View spacer(Context context, int dp) {
        View v = new View(context);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(dp)));
        return v;
    }

    private static void addWeighted(LinearLayout row, View child, int leftMargin, int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(leftMargin, 0, rightMargin, 0);
        row.addView(child, lp);
    }

    private static GradientDrawable roundedRect(int fill, int radius, int strokeColor, int strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(strokeWidth, strokeColor);
        return d;
    }
}

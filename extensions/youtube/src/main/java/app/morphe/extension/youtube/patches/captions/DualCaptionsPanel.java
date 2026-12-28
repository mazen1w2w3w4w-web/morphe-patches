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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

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
import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.preference.captions.CaptionAppearanceEditor;

/**
 * In-player floating control panel inspired by Language Reactor.
 * Provides instant mode switching (Dual / Primary / Secondary / Off), language selection
 * (default Arabic primary + English secondary), live opacity/position/width/size/gap sliders,
 * and an inline Translation API configuration + live test dialog.
 */
@SuppressWarnings("deprecation")
public final class DualCaptionsPanel {
    private static final int SURFACE_BG = 0xE614161B;
    private static final int CARD_BG = 0xFF1F232B;
    private static final int CHIP_BG = 0xFF2B313C;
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

    private enum DisplayMode {
        DUAL, PRIMARY_ONLY, SECONDARY_ONLY, OFF
    }

    private DualCaptionsPanel() {}

    public static void show(Context context) {
        try {
            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout root = buildPanelView(dialog, context);
            dialog.setContentView(root);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(24), Dim.dp(440));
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

    /** Opens only the Translation API configuration dialog (also callable from Settings). */
    public static void showApiSettings(Context context) {
        try {
            showApiDialog(context, () -> {});
        } catch (Exception ex) {
            Logger.printException(() -> "DualCaptionsPanel.showApiSettings failure", ex);
        }
    }

    private static LinearLayout buildPanelView(Dialog dialog, Context context) {
        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(roundedRect(SURFACE_BG, Dim.dp(18), 0x33FFFFFF, Dim.dp(1)));
        outer.setPadding(Dim.dp(16), Dim.dp(14), Dim.dp(16), Dim.dp(14));

        // Header
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText(str("morphe_dual_captions_panel_title"));
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = makePillButton(context, "✕", false);
        close.setPadding(Dim.dp(12), Dim.dp(6), Dim.dp(12), Dim.dp(6));
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close);
        outer.addView(header);

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            outer.addView(makeHint(context, str("morphe_dual_captions_android_version_hint"), ERROR_COLOR));
        } else if (!StableCaptionBlocks.isEnabled()) {
            TextView warn = makeHint(context, str("morphe_dual_captions_restart_hint"), 0xFFFFCA58);
            warn.setOnClickListener(v -> {
                Settings.STABLE_CAPTION_BLOCKS.save(true);
                Settings.DUAL_CAPTIONS_ENABLED.save(true);
                Utils.showToastLong(str("morphe_settings_restart_dialog_message"));
            });
            outer.addView(warn);
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Dim.dp(10), 0, Dim.dp(4));

        // Display mode selector
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_mode_title")));
        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setWeightSum(4f);
        TextView btnDual = makeModeChip(context, str("morphe_dual_captions_mode_dual"));
        TextView btnPrimary = makeModeChip(context, str("morphe_dual_captions_mode_primary"));
        TextView btnSecondary = makeModeChip(context, str("morphe_dual_captions_mode_secondary"));
        TextView btnOff = makeModeChip(context, str("morphe_dual_captions_mode_off"));
        addWeighted(modeRow, btnDual, 0, Dim.dp(4));
        addWeighted(modeRow, btnPrimary, Dim.dp(2), Dim.dp(2));
        addWeighted(modeRow, btnSecondary, Dim.dp(2), Dim.dp(2));
        addWeighted(modeRow, btnOff, Dim.dp(4), 0);
        body.addView(modeRow);

        Runnable refreshModes = () -> {
            DisplayMode active = currentMode();
            styleModeChip(btnDual, active == DisplayMode.DUAL);
            styleModeChip(btnPrimary, active == DisplayMode.PRIMARY_ONLY);
            styleModeChip(btnSecondary, active == DisplayMode.SECONDARY_ONLY);
            styleModeChip(btnOff, active == DisplayMode.OFF);
        };

        // Language selectors card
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
        langRow.addView(swapBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
            boolean below = Settings.BILINGUAL_PRIMARY_BELOW.get();
            orderLabel.setText(str(below
                    ? "morphe_caption_appearance_primary_below"
                    : "morphe_caption_appearance_primary_above"));
            refreshModes.run();
        };

        btnDual.setOnClickListener(v -> {
            applyMode(DisplayMode.DUAL);
            refreshLanguages.run();
        });
        btnPrimary.setOnClickListener(v -> {
            applyMode(DisplayMode.PRIMARY_ONLY);
            refreshLanguages.run();
        });
        btnSecondary.setOnClickListener(v -> {
            applyMode(DisplayMode.SECONDARY_ONLY);
            refreshLanguages.run();
        });
        btnOff.setOnClickListener(v -> {
            applyMode(DisplayMode.OFF);
            refreshLanguages.run();
        });

        primaryBtn.setOnClickListener(v -> showLanguagePicker(context, true, effectivePrimaryLanguage(), code -> {
            Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
            String secondary = effectiveSecondaryLanguage();
            CaptionTracks.applyLanguagesAndMode(code, secondary, Settings.DUAL_CAPTIONS_ENABLED.get());
            refreshLanguages.run();
        }));
        secondaryBtn.setOnClickListener(v -> showLanguagePicker(context, false, effectiveSecondaryLanguage(), code -> {
            String primary = effectivePrimaryLanguage();
            CaptionTracks.applyLanguagesAndMode(primary, code,
                    !"off".equalsIgnoreCase(code) && Settings.DUAL_CAPTIONS_ENABLED.get());
            refreshLanguages.run();
        }));
        swapBtn.setOnClickListener(v -> {
            boolean next = !Settings.BILINGUAL_PRIMARY_BELOW.get();
            Settings.BILINGUAL_PRIMARY_BELOW.save(next);
            Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
            CaptionTracks.refreshCaptionAppearance();
            refreshLanguages.run();
        });

        refreshLanguages.run();

        // Appearance sliders card (opacity, position/center, width, text size, gap)
        body.addView(spacer(context, 10));
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_appearance_title")));
        LinearLayout styleCard = makeCard(context);

        // Background / line opacity (0..100%)
        int currentBgOpacity = readOpacityPercent(Field.LINE_OPACITY, 70);
        styleCard.addView(makeSliderRow(context, str("morphe_dual_captions_bg_opacity"),
                0, 100, 10, currentBgOpacity, value -> value + "%", value -> {
                    saveStyleField(Field.LINE_OPACITY, Math.round(value / 10f));
                    CaptionTracks.refreshCaptionAppearance();
                }));

        // Text opacity (0..100%)
        int currentTextOpacity = readOpacityPercent(Field.TEXT_OPACITY, 100);
        styleCard.addView(makeSliderRow(context, str("morphe_dual_captions_text_opacity"),
                10, 100, 10, currentTextOpacity, value -> value + "%", value -> {
                    saveStyleField(Field.TEXT_OPACITY, Math.round(value / 10f));
                    CaptionTracks.refreshCaptionAppearance();
                }));

        // Vertical position / center (-1 auto, 0..100%)
        int currentPos = Settings.BILINGUAL_CAPTION_POSITION.get();
        TextView[] posValueRef = new TextView[1];
        SeekBar[] posSeekRef = new SeekBar[1];
        LinearLayout posSlider = makePositionSlider(context, currentPos, posValueRef, posSeekRef);
        styleCard.addView(posSlider);

        // Position presets: Bottom / Center / Top / Auto
        LinearLayout presetRow = new LinearLayout(context);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setWeightSum(4f);
        presetRow.setPadding(0, Dim.dp(2), 0, Dim.dp(8));
        addPresetButton(context, presetRow, str("morphe_dual_captions_pos_bottom"), 0, posSeekRef[0], posValueRef[0]);
        addPresetButton(context, presetRow, str("morphe_dual_captions_pos_center"), 50, posSeekRef[0], posValueRef[0]);
        addPresetButton(context, presetRow, str("morphe_dual_captions_pos_top"), 90, posSeekRef[0], posValueRef[0]);
        addPresetButton(context, presetRow, str("morphe_caption_position_automatic"), -1, posSeekRef[0], posValueRef[0]);
        styleCard.addView(presetRow);

        // Width (50..100%)
        int currentWidth = Math.max(50, Math.min(100, Settings.BILINGUAL_CAPTION_WIDTH.get()));
        styleCard.addView(makeSliderRow(context, str("morphe_dual_captions_width"),
                50, 100, 5, currentWidth, value -> value + "%", value -> {
                    Settings.BILINGUAL_CAPTION_WIDTH_MODE.save(0);
                    Settings.BILINGUAL_CAPTION_WIDTH.save(value);
                    Settings.CAPTION_WIDTH_MODE.save(0);
                    Settings.CAPTION_WIDTH.save(value);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        // Primary size (30..150%)
        int primarySize = Math.max(30, Math.min(150, Settings.BILINGUAL_CAPTION_SCALE.get()));
        styleCard.addView(makeSliderRow(context, str("morphe_dual_captions_primary_size"),
                30, 150, 5, primarySize, value -> value + "%", value -> {
                    Settings.BILINGUAL_CAPTION_SCALE.save(value);
                    Settings.CAPTION_SCALE.save(value);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        // Secondary size (30..150%)
        int rawSecondary = Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.get();
        int secondarySize = rawSecondary < 0 ? primarySize : Math.max(30, Math.min(150, rawSecondary));
        styleCard.addView(makeSliderRow(context, str("morphe_dual_captions_secondary_size"),
                30, 150, 5, secondarySize, value -> value + "%", value -> {
                    Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
                    Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.save(value);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        // Gap between languages (0..32dp)
        int rawGap = Settings.BILINGUAL_CAPTION_GAP.get();
        int gapVal = rawGap < 0 ? 4 : Math.min(32, rawGap);
        styleCard.addView(makeSliderRow(context, str("morphe_caption_appearance_gap"),
                0, 32, 2, gapVal, value -> value + " dp", value -> {
                    Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
                    Settings.BILINGUAL_CAPTION_GAP.save(value);
                    CaptionTracks.refreshCaptionAppearance();
                }));

        body.addView(styleCard);

        // Action row: Full Appearance Editor + Translation API Settings
        body.addView(spacer(context, 10));
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setWeightSum(2f);

        TextView editorBtn = makePillButton(context, str("morphe_dual_captions_full_editor"), false);
        editorBtn.setGravity(Gravity.CENTER);
        editorBtn.setPadding(Dim.dp(10), Dim.dp(10), Dim.dp(10), Dim.dp(10));
        editorBtn.setOnClickListener(v -> CaptionAppearanceEditor.show(context));

        TextView apiBtn = makePillButton(context, "", true);
        apiBtn.setGravity(Gravity.CENTER);
        apiBtn.setPadding(Dim.dp(10), Dim.dp(10), Dim.dp(10), Dim.dp(10));
        Runnable refreshApiLabel = () -> apiBtn.setText(
                str("morphe_dual_captions_api_button") + " · " + providerShortName(Settings.CAPTION_TRANSLATE_PROVIDER.get()));
        refreshApiLabel.run();
        apiBtn.setOnClickListener(v -> showApiDialog(context, refreshApiLabel));

        addWeighted(actions, editorBtn, 0, Dim.dp(6));
        addWeighted(actions, apiBtn, Dim.dp(6), 0);
        body.addView(actions);

        scroll.addView(body);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return outer;
    }

    private static DisplayMode currentMode() {
        String savedPrimary = Settings.DUAL_CAPTIONS_SAVED_PRIMARY.get();
        String secondary = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        boolean dualOn = Settings.DUAL_CAPTIONS_ENABLED.get();
        if (dualOn && CaptionLanguage.hasSecondaryPreference(secondary)) {
            return DisplayMode.DUAL;
        }
        if (!savedPrimary.isEmpty()) {
            return DisplayMode.SECONDARY_ONLY;
        }
        if (!dualOn) {
            return DisplayMode.OFF;
        }
        return DisplayMode.PRIMARY_ONLY;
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

    private static void saveStyleField(Field field, int step) {
        int clamped = Math.max(0, Math.min(field.max, step));
        CaptionAppearanceStyle bi = CaptionAppearanceStyle.decode(Settings.BILINGUAL_CAPTION_STYLE.get());
        Settings.BILINGUAL_CAPTION_STYLE.save(bi.with(field, clamped).encode());
        CaptionAppearanceStyle single = CaptionAppearanceStyle.decode(Settings.CAPTION_STYLE.get());
        Settings.CAPTION_STYLE.save(single.with(field, clamped).encode());
    }

    private static int readOpacityPercent(Field field, int fallback) {
        CaptionAppearanceStyle style = CaptionAppearanceStyle.decode(Settings.BILINGUAL_CAPTION_STYLE.get());
        int val = style.get(field);
        return val < 0 ? fallback : Math.min(100, val * 10);
    }

    private static LinearLayout makePositionSlider(Context context, int currentPos,
                                                   TextView[] valueRef, SeekBar[] seekRef) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Dim.dp(4), 0, Dim.dp(2));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView label = makeHint(context, str("morphe_dual_captions_position"), TEXT_PRIMARY);
        TextView val = makeHint(context, formatPos(currentPos), ACCENT);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(val);
        box.addView(top);

        // Progress 0 = auto (-1), 1..101 = 0%..100%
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

    private static void addPresetButton(Context context, LinearLayout row, String label, int pos,
                                        SeekBar bar, TextView valueText) {
        TextView btn = makePillButton(context, label, false);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btn.setPadding(Dim.dp(4), Dim.dp(6), Dim.dp(4), Dim.dp(6));
        btn.setOnClickListener(v -> {
            Settings.BILINGUAL_CAPTION_POSITION.save(pos);
            Settings.CAPTION_POSITION.save(pos);
            bar.setProgress(pos < 0 ? 0 : pos + 1);
            valueText.setText(formatPos(pos));
            CaptionTracks.refreshCaptionAppearance();
        });
        addWeighted(row, btn, Dim.dp(2), Dim.dp(2));
    }

    private static String formatPos(int pos) {
        return pos < 0 ? str("morphe_caption_position_automatic") : pos + "%";
    }

    private interface IntAction {
        void accept(int value);
    }

    private interface IntFormatter {
        String format(int value);
    }

    private interface StringAction {
        void accept(String value);
    }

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
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(340)));

        Runnable[] populate = new Runnable[1];
        populate[0] = () -> {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            list.removeAllViews();
            for (String code : codes) {
                String name = displayLanguageName(code);
                if (!query.isEmpty()
                        && !code.toLowerCase(Locale.ROOT).contains(query)
                        && !name.toLowerCase(Locale.ROOT).contains(query)) {
                    continue;
                }
                boolean selected = code.equalsIgnoreCase(current);
                TextView row = makePillButton(context, name + "  (" + code + ")", selected);
                row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                row.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.setMargins(0, Dim.dp(3), 0, Dim.dp(3));
                row.setOnClickListener(v -> {
                    onPick.accept(code);
                    picker.dismiss();
                });
                list.addView(row, rp);
            }
        };
        populate[0].run();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                populate[0].run();
            }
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

    @SuppressLint("SetTextI18n")
    private static void showApiDialog(Context context, Runnable onSaved) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(roundedRect(SURFACE_BG, Dim.dp(18), 0x33FFFFFF, Dim.dp(1)));
        root.setPadding(Dim.dp(16), Dim.dp(14), Dim.dp(16), Dim.dp(14));

        TextView title = new TextView(context);
        title.setText(str("morphe_caption_translation_api_title"));
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        ScrollView scroll = new ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Dim.dp(10), 0, Dim.dp(4));

        // Provider selector chips
        body.addView(makeSectionLabel(context, str("morphe_caption_translate_provider_title")));
        CaptionTranslateProvider[] selected = {Settings.CAPTION_TRANSLATE_PROVIDER.get()};
        CaptionTranslateProvider[] allProviders = CaptionTranslateProvider.values();
        List<TextView> chips = new ArrayList<>();

        LinearLayout chipBox = new LinearLayout(context);
        chipBox.setOrientation(LinearLayout.VERTICAL);
        for (CaptionTranslateProvider p : allProviders) {
            TextView chip = makePillButton(context, providerFullName(p), p == selected[0]);
            chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            chip.setPadding(Dim.dp(12), Dim.dp(9), Dim.dp(12), Dim.dp(9));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.setMargins(0, Dim.dp(3), 0, Dim.dp(3));
            chips.add(chip);
            chipBox.addView(chip, cp);
        }
        body.addView(chipBox);

        // API Key input + paste button
        body.addView(spacer(context, 8));
        body.addView(makeSectionLabel(context, str("morphe_caption_translate_api_key_title")));
        LinearLayout keyRow = new LinearLayout(context);
        keyRow.setOrientation(LinearLayout.HORIZONTAL);
        keyRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText keyInput = makeInput(context, str("morphe_caption_translate_api_key_hint"), true);
        String savedKey = Settings.CAPTION_TRANSLATE_API_KEY.get();
        if (savedKey.isEmpty() && selected[0] == CaptionTranslateProvider.DEEPL) {
            savedKey = Settings.TRANSLATE_DEEPL_API_KEY.get();
        }
        keyInput.setText(savedKey);
        TextView pasteBtn = makePillButton(context, str("morphe_dual_captions_paste"), false);
        pasteBtn.setPadding(Dim.dp(10), Dim.dp(10), Dim.dp(10), Dim.dp(10));
        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                    keyInput.setText(clip.getItemAt(0).getText().toString().trim());
                }
            }
        });
        addWeighted(keyRow, keyInput, 0, Dim.dp(6));
        keyRow.addView(pasteBtn);
        body.addView(keyRow);

        // Base URL input
        TextView urlLabel = makeSectionLabel(context, str("morphe_caption_translate_base_url_title"));
        urlLabel.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
        body.addView(urlLabel);
        EditText urlInput = makeInput(context, selected[0].defaultBaseUrl(), false);
        urlInput.setText(Settings.CAPTION_TRANSLATE_BASE_URL.get());
        body.addView(urlInput);

        // Model input
        TextView modelLabel = makeSectionLabel(context, str("morphe_caption_translate_model_title"));
        modelLabel.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
        body.addView(modelLabel);
        EditText modelInput = makeInput(context, selected[0].defaultModel(), false);
        modelInput.setText(Settings.CAPTION_TRANSLATE_MODEL.get());
        body.addView(modelInput);

        // Fallback toggle
        Switch fallbackSwitch = new Switch(context);
        fallbackSwitch.setText(str("morphe_caption_translate_fallback_title"));
        fallbackSwitch.setTextColor(TEXT_PRIMARY);
        fallbackSwitch.setChecked(Settings.CAPTION_TRANSLATE_FALLBACK.get());
        fallbackSwitch.setPadding(0, Dim.dp(10), 0, Dim.dp(6));
        body.addView(fallbackSwitch);

        // Status label for live API test
        TextView statusText = makeHint(context, "", TEXT_SECONDARY);
        statusText.setPadding(Dim.dp(4), Dim.dp(6), Dim.dp(4), Dim.dp(6));
        body.addView(statusText);

        Runnable syncFields = () -> {
            CaptionTranslateProvider p = selected[0];
            for (int i = 0; i < allProviders.length; i++) {
                styleModeChip(chips.get(i), allProviders[i] == p);
            }
            boolean needsKey = p != CaptionTranslateProvider.GOOGLE_EDGE;
            keyRow.setVisibility(needsKey ? View.VISIBLE : View.GONE);
            urlLabel.setVisibility(p.usesBaseUrl() ? View.VISIBLE : View.GONE);
            urlInput.setVisibility(p.usesBaseUrl() ? View.VISIBLE : View.GONE);
            urlInput.setHint(p.defaultBaseUrl());
            modelLabel.setVisibility(p.usesModel() ? View.VISIBLE : View.GONE);
            modelInput.setVisibility(p.usesModel() ? View.VISIBLE : View.GONE);
            modelInput.setHint(p.defaultModel());
            fallbackSwitch.setVisibility(needsKey ? View.VISIBLE : View.GONE);
        };
        for (int i = 0; i < allProviders.length; i++) {
            final CaptionTranslateProvider p = allProviders[i];
            chips.get(i).setOnClickListener(v -> {
                selected[0] = p;
                syncFields.run();
            });
        }
        syncFields.run();

        // Test & Save buttons
        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setWeightSum(2f);
        btnRow.setPadding(0, Dim.dp(6), 0, 0);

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
                                p, key, fUrl, fModel, false);
                        if (!cfg.isActive()) {
                            throw new IllegalStateException("API key or URL is missing");
                        }
                        CaptionExternalTranslator ext = new CaptionExternalTranslator(
                                Requester::openConnection, () -> System.nanoTime() / 1_000_000L, () -> cfg);
                        long deadline = (System.nanoTime() / 1_000_000L) + 12_000L;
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
            Settings.CAPTION_TRANSLATE_FALLBACK.save(fallbackSwitch.isChecked());
            onSaved.run();
            Utils.showToastShort(str("morphe_dual_captions_api_saved_toast"));
            dialog.dismiss();
        });

        addWeighted(btnRow, testBtn, 0, Dim.dp(6));
        addWeighted(btnRow, saveBtn, Dim.dp(6), 0);
        body.addView(btnRow);

        scroll.addView(body);
        root.addView(scroll);

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(24), Dim.dp(420));
            w.setAttributes(lp);
        }
        CaptionDialogs.show(dialog, () -> {});
    }

    private static String providerShortName(CaptionTranslateProvider p) {
        return switch (p) {
            case GOOGLE_EDGE -> "Google/Edge";
            case DEEPL -> "DeepL";
            case GEMINI -> "Gemini";
            case OPENAI_COMPATIBLE -> "OpenAI";
            case LIBRETRANSLATE -> "Libre";
        };
    }

    private static String providerFullName(CaptionTranslateProvider p) {
        return switch (p) {
            case GOOGLE_EDGE -> str("morphe_caption_translate_provider_google_edge");
            case DEEPL -> "DeepL API";
            case GEMINI -> "Google Gemini API";
            case OPENAI_COMPATIBLE -> str("morphe_caption_translate_provider_openai");
            case LIBRETRANSLATE -> "LibreTranslate";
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
        chip.setPadding(Dim.dp(4), Dim.dp(9), Dim.dp(4), Dim.dp(9));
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
        if (secret) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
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

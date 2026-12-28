/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.DataUsageReportDialog;
import app.morphe.extension.youtube.patches.DataUsageTracker;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;

/**
 * Ultra-fast, lightweight in-player Quick Control Sheet.
 * Heavy configuration (11 AI providers, prompts, styles, animations, video/audio codecs, usage report)
 * now lives cleanly inside Morphe Settings -> "تعديلاتك" (Your Mods).
 *
 * Mode switches update chip UI on frame 0 and coalesce track switching via a short Handler delay
 * so tapping Primary / Dual / Secondary / Off never stalls or lags the player.
 */
@SuppressWarnings("deprecation")
public final class DualCaptionsPanel {
    private static final int SURFACE_BG = 0xF5141820;
    private static final int CARD_BG = 0xFF1F2530;
    private static final int CHIP_BG = 0xFF28303C;
    private static final int ACCENT = 0xFF3EA6FF;
    private static final int ACCENT_DARK = 0xFF0E2A45;
    private static final int TEXT_PRIMARY = 0xFFF5F7FA;
    private static final int TEXT_SECONDARY = 0xFFAAB4C4;
    private static final int ERROR_COLOR = 0xFFFF6B6B;
    private static final int OK_COLOR = 0xFF5CE08A;

    private static final float[] SPEED_PRESETS = {0.5f, 0.75f, 0.9f, 1.0f, 1.25f, 1.5f, 2.0f};
    private static final Handler MODE_HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable pendingModeSwitch;

    private enum DisplayMode { DUAL, PRIMARY_ONLY, SECONDARY_ONLY, OFF }

    private DualCaptionsPanel() {}

    public static void show(Context context) {
        try {
            DataUsageTracker.maybeSample();
            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout root = buildQuickSheet(dialog, context);
            dialog.setContentView(root);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(24), Dim.dp(430));
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.CENTER;
                lp.dimAmount = 0.35f;
                window.setAttributes(lp);
            }
            CaptionDialogs.show(dialog, CaptionTracks::controlsChanged);
            CaptionAnimator.animateDialogEnter(root, false);
        } catch (Exception ex) {
            Logger.printException(() -> "DualCaptionsPanel.show failure", ex);
        }
    }

    /** Routes straight to Morphe Settings -> Your Mods -> Dual Captions (AI & API). */
    public static void showApiSettings(Context context) {
        YouTubeActivityHook.openSettings(context, "morphe_your_mods_captions_screen");
    }

    /** Routes straight to Morphe Settings -> Your Mods -> Codecs. */
    public static void showCodecSettings(Context context) {
        YouTubeActivityHook.openSettings(context, "morphe_your_mods_codecs_screen");
    }

    /** Runs a quick live translation test in the background and delivers the result text on main thread. */
    public static void testProviderAsync(java.util.function.Consumer<String> onResult) {
        CaptionTranslateProvider provider = Settings.CAPTION_TRANSLATE_PROVIDER.get();
        String key = Settings.CAPTION_TRANSLATE_API_KEY.get().trim();
        if (key.isEmpty()) {
            if (provider == CaptionTranslateProvider.DEEPL) key = Settings.TRANSLATE_DEEPL_API_KEY.get().trim();
            else if (provider == CaptionTranslateProvider.OPENROUTER) key = Settings.VOT_OPENROUTER_API_KEY.get().trim();
        }
        String baseUrl = Settings.CAPTION_TRANSLATE_BASE_URL.get().trim();
        if (baseUrl.isEmpty()) baseUrl = provider.defaultBaseUrl();
        String model = Settings.CAPTION_TRANSLATE_MODEL.get().trim();
        if (model.isEmpty()) model = provider.defaultModel();
        final CaptionExternalTranslator.Config cfg = new CaptionExternalTranslator.Config(
                provider,
                key,
                baseUrl,
                model,
                false,
                Settings.CAPTION_TRANSLATE_STYLE.get(),
                Settings.CAPTION_TRANSLATE_CUSTOM_PROMPT.get().trim(),
                Settings.CAPTION_TRANSLATE_TEMPERATURE.get()
        );
        Utils.runOnBackgroundThread(() -> {
            long start = System.nanoTime() / 1_000_000L;
            String msg;
            try {
                String sample = "Hello, welcome to dual subtitles!";
                String translated;
                if (provider == CaptionTranslateProvider.GOOGLE_EDGE) {
                    CaptionBlockTranslator free = new CaptionBlockTranslator(
                            app.morphe.extension.shared.requests.Requester::openConnection,
                            () -> System.nanoTime() / 1_000_000L);
                    CaptionBlockTranslator.Source src = free.forDocument(() -> true);
                    CaptionSession.TranslationBatch batch = src.translateBatch(
                            "en", "ar", List.of(sample), () -> true, () -> true, s -> {});
                    translated = batch.values().get(0);
                    if (translated == null) throw new IllegalStateException("Empty response");
                } else {
                    if (!cfg.isActive()) throw new IllegalStateException("API key or URL is missing");
                    CaptionExternalTranslator ext = new CaptionExternalTranslator(
                            app.morphe.extension.shared.requests.Requester::openConnection,
                            () -> System.nanoTime() / 1_000_000L, () -> cfg);
                    long deadline = (System.nanoTime() / 1_000_000L) + 15_000L;
                    translated = ext.translate(cfg, "en", "ar", List.of(sample), deadline, () -> true, null, null).get(0);
                }
                long ms = (System.nanoTime() / 1_000_000L) - start;
                msg = "✓ (" + ms + " ms) " + translated;
            } catch (Exception ex) {
                msg = "✕ " + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            }
            final String finalMsg = msg;
            Utils.runOnMainThread(() -> onResult.accept(finalMsg));
        });
    }

    @SuppressLint("SetTextI18n")
    private static LinearLayout buildQuickSheet(Dialog dialog, Context context) {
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
                effectivePrimaryLanguage().toUpperCase(Locale.ROOT) + "/"
                        + effectiveSecondaryLanguage().toUpperCase(Locale.ROOT)
                        + " · " + DisableVideoCodecsPatch.getVideoCodec().name()
                        + "/" + DisableVideoCodecsPatch.getAudioCodec().name(),
                ACCENT);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        titleBox.addView(title);
        titleBox.addView(badge);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = makePill(context, "✕", false);
        close.setPadding(Dim.dp(12), Dim.dp(6), Dim.dp(12), Dim.dp(6));
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close);
        outer.addView(header);

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            outer.addView(makeHint(context, str("morphe_dual_captions_android_version_hint"), ERROR_COLOR));
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Dim.dp(8), 0, Dim.dp(4));

        // 1) Instant Mode Row (debounced switch eliminates lag/hang!)
        body.addView(makeSectionLabel(context, str("morphe_dual_captions_mode_title")));
        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setWeightSum(4f);
        TextView btnDual = makeChip(context, str("morphe_dual_captions_mode_dual"));
        TextView btnPrimary = makeChip(context, str("morphe_dual_captions_mode_primary"));
        TextView btnSecondary = makeChip(context, str("morphe_dual_captions_mode_secondary"));
        TextView btnOff = makeChip(context, str("morphe_dual_captions_mode_off"));
        addWeighted(modeRow, btnDual, 0, Dim.dp(3));
        addWeighted(modeRow, btnPrimary, Dim.dp(2), Dim.dp(2));
        addWeighted(modeRow, btnSecondary, Dim.dp(2), Dim.dp(2));
        addWeighted(modeRow, btnOff, Dim.dp(3), 0);
        body.addView(modeRow);

        DisplayMode[] uiMode = {currentMode()};
        Runnable paintModes = () -> {
            styleChip(btnDual, uiMode[0] == DisplayMode.DUAL);
            styleChip(btnPrimary, uiMode[0] == DisplayMode.PRIMARY_ONLY);
            styleChip(btnSecondary, uiMode[0] == DisplayMode.SECONDARY_ONLY);
            styleChip(btnOff, uiMode[0] == DisplayMode.OFF);
        };
        paintModes.run();

        View.OnClickListener modeClick = v -> {
            DisplayMode next = v == btnDual ? DisplayMode.DUAL
                    : v == btnPrimary ? DisplayMode.PRIMARY_ONLY
                    : v == btnSecondary ? DisplayMode.SECONDARY_ONLY
                    : DisplayMode.OFF;
            if (uiMode[0] == next) return;
            uiMode[0] = next;
            paintModes.run();
            CaptionAnimator.pulseView(v);
            scheduleModeApply(next);
        };
        btnDual.setOnClickListener(modeClick);
        btnPrimary.setOnClickListener(modeClick);
        btnSecondary.setOnClickListener(modeClick);
        btnOff.setOnClickListener(modeClick);

        // 2) Quick Swap + Animation Cycle + Live Usage Mini Bar
        body.addView(spacer(context, 8));
        LinearLayout quickBar = new LinearLayout(context);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);
        quickBar.setWeightSum(3f);

        TextView swapBtn = makePill(context, "⇄ " + str("morphe_caption_appearance_swap_languages"), false);
        swapBtn.setGravity(Gravity.CENTER);
        swapBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        swapBtn.setOnClickListener(v -> {
            Settings.BILINGUAL_PRIMARY_BELOW.save(!Settings.BILINGUAL_PRIMARY_BELOW.get());
            Settings.BILINGUAL_CAPTION_INDEPENDENT.save(true);
            CaptionTracks.refreshCaptionAppearance();
            CaptionAnimator.pulseView(v);
        });

        TextView animBtn = makePill(context, "✨ " + animLabel(Settings.CAPTION_ANIM_STYLE.get()), false);
        animBtn.setGravity(Gravity.CENTER);
        animBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        animBtn.setOnClickListener(v -> {
            CaptionAnimationStyle next = Settings.CAPTION_ANIM_STYLE.get().next();
            Settings.CAPTION_ANIM_STYLE.save(next);
            animBtn.setText("✨ " + animLabel(next));
            CaptionAnimator.pulseView(v);
        });

        TextView usagePill = makePill(context, "📊 " + DataUsageTracker.compactTodaySummary(), false);
        usagePill.setTextColor(OK_COLOR);
        usagePill.setGravity(Gravity.CENTER);
        usagePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        usagePill.setOnClickListener(v -> {
            dialog.dismiss();
            DataUsageReportDialog.show(context);
        });

        addWeighted(quickBar, swapBtn, 0, Dim.dp(3));
        addWeighted(quickBar, animBtn, Dim.dp(2), Dim.dp(3));
        addWeighted(quickBar, usagePill, Dim.dp(2), 0);
        body.addView(quickBar);

        // 3) Speed, Replay & A-B Loop
        body.addView(spacer(context, 10));
        LinearLayout toolsCard = makeCard(context);
        LinearLayout speedRow = new LinearLayout(context);
        speedRow.setOrientation(LinearLayout.HORIZONTAL);
        speedRow.setWeightSum(SPEED_PRESETS.length);
        float curSpeed = VideoInformation.getPlaybackSpeed();
        List<TextView> speedChips = new ArrayList<>();
        for (float spd : SPEED_PRESETS) {
            TextView chip = makeChip(context, spd == 1.0f ? "1x" : spd + "x");
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            chip.setPadding(Dim.dp(2), Dim.dp(6), Dim.dp(2), Dim.dp(6));
            styleChip(chip, Math.abs(curSpeed - spd) < 0.03f);
            speedChips.add(chip);
            chip.setOnClickListener(v -> {
                VideoInformation.changePlaybackSpeed(spd);
                for (int i = 0; i < SPEED_PRESETS.length; i++) {
                    styleChip(speedChips.get(i), SPEED_PRESETS[i] == spd);
                }
                CaptionAnimator.pulseView(v);
            });
            addWeighted(speedRow, chip, Dim.dp(2), Dim.dp(2));
        }
        toolsCard.addView(speedRow);

        LinearLayout skipRow = new LinearLayout(context);
        skipRow.setOrientation(LinearLayout.HORIZONTAL);
        skipRow.setWeightSum(4f);
        skipRow.setPadding(0, Dim.dp(7), 0, 0);
        TextView back10 = makePill(context, "↶10s", false);
        TextView back5 = makePill(context, "↶5s", false);
        TextView back3 = makePill(context, "↶3s", false);
        TextView fwd5 = makePill(context, "5s↷", false);
        for (TextView b : new TextView[]{back10, back5, back3, fwd5}) {
            b.setGravity(Gravity.CENTER);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            b.setPadding(Dim.dp(4), Dim.dp(7), Dim.dp(4), Dim.dp(7));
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

        LinearLayout loopRow = new LinearLayout(context);
        loopRow.setOrientation(LinearLayout.HORIZONTAL);
        loopRow.setWeightSum(4f);
        loopRow.setPadding(0, Dim.dp(7), 0, 0);
        TextView btnA = makeChip(context, "A ←");
        TextView btnB = makeChip(context, "→ B");
        TextView btnLoop = makeChip(context, CaptionLoopController.statusText());
        TextView btnClear = makeChip(context, "✕ A-B");
        for (TextView lb : new TextView[]{btnA, btnB, btnLoop, btnClear}) {
            lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            lb.setPadding(Dim.dp(2), Dim.dp(6), Dim.dp(2), Dim.dp(6));
        }
        Runnable refreshLoop = () -> {
            btnLoop.setText(CaptionLoopController.statusText());
            styleChip(btnLoop, CaptionLoopController.isActive());
        };
        refreshLoop.run();
        btnA.setOnClickListener(v -> { CaptionLoopController.setA(); refreshLoop.run(); });
        btnB.setOnClickListener(v -> { CaptionLoopController.setB(); refreshLoop.run(); });
        btnLoop.setOnClickListener(v -> { CaptionLoopController.toggle(); refreshLoop.run(); });
        btnClear.setOnClickListener(v -> { CaptionLoopController.clear(); refreshLoop.run(); });
        addWeighted(loopRow, btnA, 0, Dim.dp(2));
        addWeighted(loopRow, btnB, Dim.dp(2), Dim.dp(2));
        addWeighted(loopRow, btnLoop, Dim.dp(2), Dim.dp(2));
        addWeighted(loopRow, btnClear, Dim.dp(2), 0);
        toolsCard.addView(loopRow);
        body.addView(toolsCard);

        // 4) Live Tappable Cue Words + Manual Word Lookup + Vocabulary
        DualCaptionOverlay.LiveCue cue = DualCaptionOverlay.latestCue();
        String cueLine = !cue.secondaryText().isEmpty() ? cue.secondaryText() : cue.primaryText();
        if (cueLine != null && !cueLine.isBlank()) {
            body.addView(spacer(context, 8));
            HorizontalScrollView hs = new HorizontalScrollView(context);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout chipRow = new LinearLayout(context);
            chipRow.setOrientation(LinearLayout.HORIZONTAL);
            Set<String> unique = new LinkedHashSet<>();
            for (String token : cueLine.split("\\s+")) {
                String clean = token.replaceAll("^[\\p{Punct}]+|[\\p{Punct}]+$", "");
                if (!clean.isEmpty() && unique.size() < 16) unique.add(clean);
            }
            for (String word : unique) {
                TextView wc = makePill(context, word, false);
                wc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                wc.setPadding(Dim.dp(9), Dim.dp(5), Dim.dp(9), Dim.dp(5));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginEnd(Dim.dp(5));
                String wLang = !cue.secondaryText().isEmpty() ? cue.secondaryLang() : cue.primaryLang();
                String tLang = !cue.secondaryText().isEmpty() ? cue.primaryLang() : effectivePrimaryLanguage();
                wc.setOnClickListener(v -> {
                    CaptionAnimator.pulseView(v);
                    CaptionWordLookupDialog.show(context, word, cueLine, wLang, tLang);
                });
                chipRow.addView(wc, lp);
            }
            hs.addView(chipRow);
            body.addView(hs);
        }

        body.addView(spacer(context, 8));
        LinearLayout lookupRow = new LinearLayout(context);
        lookupRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText manualWord = new EditText(context);
        manualWord.setHint(str("morphe_word_manual_hint"));
        manualWord.setHintTextColor(TEXT_SECONDARY);
        manualWord.setTextColor(TEXT_PRIMARY);
        manualWord.setSingleLine(true);
        manualWord.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        manualWord.setBackground(roundedRect(CARD_BG, Dim.dp(10), 0x33FFFFFF, Dim.dp(1)));
        manualWord.setPadding(Dim.dp(10), Dim.dp(7), Dim.dp(10), Dim.dp(7));
        TextView lookupBtn = makePill(context, "🔍", true);
        lookupBtn.setPadding(Dim.dp(12), Dim.dp(7), Dim.dp(12), Dim.dp(7));
        lookupBtn.setOnClickListener(v -> {
            String w = manualWord.getText().toString().trim();
            if (!w.isEmpty()) {
                CaptionWordLookupDialog.show(context, w, cueLine == null ? w : cueLine, "auto", effectivePrimaryLanguage());
            }
        });
        TextView vocabBtn = makePill(context, "★ " + CaptionVocabularyStore.count(), false);
        vocabBtn.setPadding(Dim.dp(10), Dim.dp(7), Dim.dp(10), Dim.dp(7));
        vocabBtn.setOnClickListener(v -> CaptionWordLookupDialog.showSavedWords(context));
        lookupRow.addView(manualWord, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbp.setMarginStart(Dim.dp(5));
        lookupRow.addView(lookupBtn, lbp);
        lookupRow.addView(vocabBtn, lbp);
        body.addView(lookupRow);

        scroll.addView(body);
        int maxH = Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.56f);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxH, Dim.dp(370))));

        // 5) Direct Jump Buttons to Morphe Settings -> تعديلاتك
        outer.addView(spacer(context, 8));
        LinearLayout settingsBar = new LinearLayout(context);
        settingsBar.setOrientation(LinearLayout.HORIZONTAL);
        settingsBar.setWeightSum(3f);

        TextView goCodecs = makePill(context, "🎛 " + str("morphe_your_mods_codecs_title"), false);
        TextView goCaptions = makePill(context, "⚙ " + str("morphe_your_mods_captions_title"), true);
        TextView goUsage = makePill(context, "📊 " + str("morphe_your_mods_usage_title"), false);
        for (TextView sb : new TextView[]{goCodecs, goCaptions, goUsage}) {
            sb.setGravity(Gravity.CENTER);
            sb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            sb.setSingleLine(true);
            sb.setPadding(Dim.dp(4), Dim.dp(9), Dim.dp(4), Dim.dp(9));
        }
        goCodecs.setOnClickListener(v -> {
            dialog.dismiss();
            YouTubeActivityHook.openSettings(context, "morphe_your_mods_codecs_screen");
        });
        goCaptions.setOnClickListener(v -> {
            dialog.dismiss();
            YouTubeActivityHook.openSettings(context, "morphe_your_mods_captions_screen");
        });
        goUsage.setOnClickListener(v -> {
            dialog.dismiss();
            YouTubeActivityHook.openSettings(context, "morphe_your_mods_usage_screen");
        });
        addWeighted(settingsBar, goCodecs, 0, Dim.dp(3));
        addWeighted(settingsBar, goCaptions, Dim.dp(2), Dim.dp(2));
        addWeighted(settingsBar, goUsage, Dim.dp(3), 0);
        outer.addView(settingsBar);

        return outer;
    }

    /** Coalesces rapid mode taps into a single deferred CaptionTracks call so UI never freezes. */
    private static void scheduleModeApply(DisplayMode mode) {
        if (pendingModeSwitch != null) MODE_HANDLER.removeCallbacks(pendingModeSwitch);
        pendingModeSwitch = () -> {
            pendingModeSwitch = null;
            applyMode(mode);
        };
        MODE_HANDLER.postDelayed(pendingModeSwitch, 45L);
    }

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
                if (!savedPrimary.isEmpty()) Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
                if (!CaptionLanguage.hasSecondaryPreference(secondary)) secondary = "en";
                if (!Settings.STABLE_CAPTION_BLOCKS.get()) Settings.STABLE_CAPTION_BLOCKS.save(true);
                CaptionTracks.applyLanguagesAndMode(restoredPrimary, secondary, true);
            }
            case PRIMARY_ONLY -> {
                String restoredPrimary = savedPrimary.isEmpty() ? currentPrimary : savedPrimary;
                if (!savedPrimary.isEmpty()) Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save("");
                CaptionTracks.applyLanguagesAndMode(restoredPrimary, secondary, false);
            }
            case SECONDARY_ONLY -> {
                String originalPrimary = savedPrimary.isEmpty() ? currentPrimary : savedPrimary;
                if (!CaptionLanguage.hasSecondaryPreference(secondary)) secondary = "en";
                if (!originalPrimary.equals(savedPrimary)) Settings.DUAL_CAPTIONS_SAVED_PRIMARY.save(originalPrimary);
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

    private static String animLabel(CaptionAnimationStyle style) {
        return switch (style) {
            case NONE -> "Off";
            case FADE -> "Fade";
            case SLIDE_UP -> "Slide↑";
            case SLIDE_DOWN -> "Slide↓";
            case POP_SCALE -> "Pop";
            case SMOOTH_REVEAL -> "Reveal";
            case SPRING_BOUNCE -> "Bounce";
            case CINEMATIC_FOCUS -> "Focus";
        };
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

    private static TextView makeSectionLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(Dim.dp(2), Dim.dp(2), Dim.dp(2), Dim.dp(5));
        return tv;
    }

    private static TextView makeHint(Context ctx, String text, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        return tv;
    }

    private static LinearLayout makeCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedRect(CARD_BG, Dim.dp(12), 0x22FFFFFF, Dim.dp(1)));
        card.setPadding(Dim.dp(10), Dim.dp(9), Dim.dp(10), Dim.dp(9));
        return card;
    }

    private static TextView makeChip(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(8));
        styleChip(tv, false);
        return tv;
    }

    private static void styleChip(TextView tv, boolean active) {
        tv.setTextColor(active ? ACCENT : TEXT_PRIMARY);
        tv.setBackground(roundedRect(active ? ACCENT_DARK : CHIP_BG, Dim.dp(10), active ? ACCENT : 0x22FFFFFF, Dim.dp(1)));
    }

    private static TextView makePill(Context ctx, String text, boolean accent) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(accent ? Color.WHITE : TEXT_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding(Dim.dp(8), Dim.dp(7), Dim.dp(8), Dim.dp(7));
        tv.setBackground(roundedRect(accent ? ACCENT : CHIP_BG, Dim.dp(10), accent ? ACCENT : 0x22FFFFFF, Dim.dp(1)));
        return tv;
    }

    private static void addWeighted(LinearLayout row, View child, int startDp, int endDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(startDp);
        lp.setMarginEnd(endDp);
        row.addView(child, lp);
    }

    private static View spacer(Context ctx, int dp) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, Dim.dp(dp)));
        return v;
    }

    private static GradientDrawable roundedRect(int fill, int radius, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }
}

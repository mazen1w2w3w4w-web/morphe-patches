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
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Pro Language Reactor-style popup for tapped caption words:
 * <ul>
 *     <li>Instant machine translation (cached, Google + MyMemory fallback)</li>
 *     <li>Deep AI context explanation (Gemini, Claude, ChatGPT/OpenAI, Groq, OpenRouter, DeepSeek, Custom)</li>
 *     <li>Quick follow-up AI chips: more examples, synonyms/antonyms, word family/root</li>
 *     <li>Clean Markdown-to-Spannable formatting with automatic RTL detection for Arabic</li>
 *     <li>Normal (1.0x) &amp; slow (0.65x) TTS pronunciation + Replay 3s</li>
 *     <li>Live popup text size (−A / A+), Saved Vocabulary with Mastery tracking, Flashcards Quiz mode &amp; TSV/JSON export</li>
 * </ul>
 */
@SuppressWarnings("deprecation")
public final class CaptionWordLookupDialog {
    private static final int ACCENT = 0xFF3EA6FF;
    private static final int ACCENT_DARK = 0xFF102C48;
    private static final int HIGHLIGHT_BG = 0x55FFD54F;
    private static final int HIGHLIGHT_FG = 0xFFFFE57F;
    private static final int CARD_BG = 0xFF1B212D;
    private static final int CHIP_BG = 0xFF283142;
    private static final int TEXT_PRIMARY = 0xFFF5F7FA;
    private static final int TEXT_SECONDARY = 0xFFAAB4C4;
    private static final int DIVIDER = 0x33FFFFFF;
    private static final int OK_COLOR = 0xFF5CE08A;
    private static final int STAR_COLOR = 0xFFFFD54F;
    private static final int ERROR_COLOR = 0xFFFF7575;

    private CaptionWordLookupDialog() {}

    @SuppressLint("SetTextI18n")
    public static void show(
            Context context,
            String rawWord,
            String rawContext,
            String sourceLang,
            String targetLang
    ) {
        String word = cleanWord(rawWord);
        if (word.isEmpty()) return;
        String sentence = rawContext == null || rawContext.trim().isEmpty() ? word : rawContext.trim();
        String src = sourceLang == null || sourceLang.isEmpty() ? "auto" : sourceLang;
        String dst = resolveTargetLanguage(src, targetLang);

        try {
            boolean pausedByUs = false;
            if (Settings.CAPTION_WORD_AUTO_PAUSE.get() && VideoState.getCurrent() == VideoState.PLAYING) {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE);
                pausedByUs = true;
            }
            final boolean resumeOnDismiss = pausedByUs;

            TextToSpeech[] ttsHolder = new TextToSpeech[1];
            boolean[] ttsReady = {false};
            try {
                ttsHolder[0] = new TextToSpeech(context.getApplicationContext(), status -> {
                    ttsReady[0] = status == TextToSpeech.SUCCESS;
                });
            } catch (Exception ex) {
                Logger.printDebug(() -> "TTS init failed: " + ex.getMessage());
            }

            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            int opacityPct = Math.max(50, Math.min(100, Settings.CAPTION_WORD_POPUP_OPACITY.get()));
            int bgAlpha = Math.round(opacityPct * 2.55f);
            int surfaceColor = Color.argb(bgAlpha, 15, 19, 28);

            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(roundedRect(surfaceColor, Dim.dp(20), 0x663EA6FF, Dim.dp(1)));
            root.setPadding(Dim.dp(15), Dim.dp(14), Dim.dp(15), Dim.dp(14));

            float[] scale = {Math.max(0.7f, Math.min(1.8f, Settings.CAPTION_WORD_POPUP_SCALE.get() / 100f))};
            boolean[] slowSpeech = {false};

            // Header row: word + lang badge + TTS + slow TTS + Replay 3s + Star + Close
            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout wordBox = new LinearLayout(context);
            wordBox.setOrientation(LinearLayout.VERTICAL);
            TextView wordTitle = new TextView(context);
            wordTitle.setText(word);
            wordTitle.setTextColor(Color.WHITE);
            wordTitle.setTypeface(Typeface.DEFAULT_BOLD);
            TextView langBadge = new TextView(context);
            langBadge.setText((src.equals("auto") ? "AUTO" : src.toUpperCase(Locale.ROOT))
                    + " → " + dst.toUpperCase(Locale.ROOT));
            langBadge.setTextColor(ACCENT);
            langBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            wordBox.addView(wordTitle);
            wordBox.addView(langBadge);
            header.addView(wordBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView speakBtn = makeIconPill(context, "🔊", false);
            TextView replayBtn = makeIconPill(context, "↶3", false);
            replayBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            TextView starBtn = makeIconPill(context, CaptionVocabularyStore.contains(word) ? "★" : "☆",
                    CaptionVocabularyStore.contains(word));
            if (CaptionVocabularyStore.contains(word)) starBtn.setTextColor(STAR_COLOR);
            TextView closeBtn = makeIconPill(context, "✕", false);
            addWithMargin(header, speakBtn, Dim.dp(4), 0);
            addWithMargin(header, replayBtn, Dim.dp(4), 0);
            addWithMargin(header, starBtn, Dim.dp(4), 0);
            addWithMargin(header, closeBtn, Dim.dp(4), 0);
            root.addView(header);

            ScrollView scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(0, Dim.dp(10), 0, Dim.dp(6));

            // Context sentence card with highlighted word
            LinearLayout contextCard = makeCard(context);
            LinearLayout contextTop = new LinearLayout(context);
            contextTop.setOrientation(LinearLayout.HORIZONTAL);
            contextTop.setGravity(Gravity.CENTER_VERTICAL);
            TextView contextLabel = makeLabel(context, str("morphe_word_context_title"), TEXT_SECONDARY);
            contextTop.addView(contextLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView slowBtn = makeSmallChip(context, "0.65x", false);
            TextView speakCtxBtn = makeSmallChip(context, "🔊 " + str("morphe_word_listen_sentence"), false);
            addWithMargin(contextTop, slowBtn, 0, Dim.dp(4));
            contextTop.addView(speakCtxBtn);
            contextCard.addView(contextTop);

            TextView contextText = new TextView(context);
            contextText.setText(highlightWord(sentence, word));
            contextText.setTextColor(TEXT_PRIMARY);
            contextText.setPadding(0, Dim.dp(6), 0, 0);
            contextText.setTextIsSelectable(true);
            applyTextDirection(contextText, sentence);
            contextCard.addView(contextText);
            content.addView(contextCard);

            // Instant translation card
            content.addView(spacer(context, 9));
            LinearLayout instantCard = makeCard(context);
            LinearLayout instantTop = new LinearLayout(context);
            instantTop.setOrientation(LinearLayout.HORIZONTAL);
            instantTop.setGravity(Gravity.CENTER_VERTICAL);
            TextView instantLabel = makeLabel(context, str("morphe_word_instant_title"), OK_COLOR);
            instantTop.addView(instantLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView copyWordBtn = makeSmallChip(context, str("morphe_word_copy"), false);
            instantTop.addView(copyWordBtn);
            instantCard.addView(instantTop);

            TextView instantText = new TextView(context);
            instantText.setText(str("morphe_word_loading"));
            instantText.setTextColor(Color.WHITE);
            instantText.setTypeface(Typeface.DEFAULT_BOLD);
            instantText.setPadding(0, Dim.dp(5), 0, 0);
            instantText.setTextIsSelectable(true);
            instantCard.addView(instantText);
            content.addView(instantCard);

            // AI Context Explanation card + quick follow-up chips
            content.addView(spacer(context, 9));
            LinearLayout aiCard = makeCard(context);
            LinearLayout aiTop = new LinearLayout(context);
            aiTop.setOrientation(LinearLayout.HORIZONTAL);
            aiTop.setGravity(Gravity.CENTER_VERTICAL);
            CaptionWordTranslator.AiConfig aiCfg = CaptionWordTranslator.AiConfig.fromSettings();
            TextView aiLabel = makeLabel(context,
                    str("morphe_word_ai_title") + (aiCfg.isReady() ? " · " + aiCfg.provider().name() : ""),
                    ACCENT);
            aiTop.addView(aiLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView copyAiBtn = makeSmallChip(context, str("morphe_word_copy"), false);
            TextView askAiBtn = makeSmallChip(context, str("morphe_word_ask_ai"), true);
            addWithMargin(aiTop, copyAiBtn, 0, Dim.dp(4));
            aiTop.addView(askAiBtn);
            aiCard.addView(aiTop);

            TextView aiBody = new TextView(context);
            aiBody.setTextColor(TEXT_PRIMARY);
            aiBody.setPadding(0, Dim.dp(6), 0, 0);
            aiBody.setLineSpacing(Dim.dp(3), 1.18f);
            aiBody.setTextIsSelectable(true);
            aiBody.setText(aiCfg.isReady()
                    ? str("morphe_word_ai_loading")
                    : str("morphe_word_ai_missing_key"));
            applyTextDirection(aiBody, aiBody.getText().toString());
            aiCard.addView(aiBody);

            // Follow-up AI quick chips (Examples / Synonyms / Word Family)
            HorizontalScrollView followScroll = new HorizontalScrollView(context);
            followScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout followRow = new LinearLayout(context);
            followRow.setOrientation(LinearLayout.HORIZONTAL);
            followRow.setPadding(0, Dim.dp(8), 0, 0);
            TextView btnExamples = makeSmallChip(context, str("morphe_word_followup_examples"), false);
            TextView btnSynonyms = makeSmallChip(context, str("morphe_word_followup_synonyms"), false);
            TextView btnRoot = makeSmallChip(context, str("morphe_word_followup_root"), false);
            addWithMargin(followRow, btnExamples, 0, Dim.dp(5));
            addWithMargin(followRow, btnSynonyms, 0, Dim.dp(5));
            followRow.addView(btnRoot);
            followScroll.addView(followRow);
            aiCard.addView(followScroll);
            content.addView(aiCard);

            scroll.addView(content);
            int maxHeight = Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.56f);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxHeight, Dim.dp(435))));

            // Footer toolbar: -A / A+, Saved Words, Edit AI
            LinearLayout footer = new LinearLayout(context);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            footer.setPadding(0, Dim.dp(8), 0, 0);
            TextView smallerBtn = makeSmallChip(context, "−A", false);
            TextView largerBtn = makeSmallChip(context, "A+", false);
            TextView savedBtn = makeSmallChip(context,
                    "★ " + str("morphe_word_saved_btn") + " (" + CaptionVocabularyStore.count() + ")", false);
            TextView settingsBtn = makeSmallChip(context, "⚙ AI", false);
            addWeighted(footer, smallerBtn, 0, Dim.dp(3));
            addWeighted(footer, largerBtn, Dim.dp(3), Dim.dp(3));
            addWeighted(footer, savedBtn, Dim.dp(3), Dim.dp(3));
            addWeighted(footer, settingsBtn, Dim.dp(3), 0);
            root.addView(footer);

            Runnable applySizes = () -> {
                float s = scale[0];
                wordTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f * s);
                contextText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * s);
                instantText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * s);
                aiBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * s);
            };
            applySizes.run();

            String[] latestInstant = {""};
            String[] latestAi = {""};

            smallerBtn.setOnClickListener(v -> {
                int next = Math.max(70, Settings.CAPTION_WORD_POPUP_SCALE.get() - 10);
                Settings.CAPTION_WORD_POPUP_SCALE.save(next);
                scale[0] = next / 100f;
                applySizes.run();
            });
            largerBtn.setOnClickListener(v -> {
                int next = Math.min(180, Settings.CAPTION_WORD_POPUP_SCALE.get() + 10);
                Settings.CAPTION_WORD_POPUP_SCALE.save(next);
                scale[0] = next / 100f;
                applySizes.run();
            });
            slowBtn.setOnClickListener(v -> {
                slowSpeech[0] = !slowSpeech[0];
                slowBtn.setTextColor(slowSpeech[0] ? ACCENT : TEXT_PRIMARY);
                slowBtn.setBackground(roundedRect(slowSpeech[0] ? ACCENT_DARK : CHIP_BG, Dim.dp(9),
                        slowSpeech[0] ? ACCENT : DIVIDER, Dim.dp(1)));
                speak(ttsHolder[0], ttsReady[0], word, src, slowSpeech[0] ? 0.65f : 1.0f);
            });
            replayBtn.setOnClickListener(v -> VideoInformation.seekToRelative(-3_000L));
            speakBtn.setOnClickListener(v -> speak(ttsHolder[0], ttsReady[0], word, src, slowSpeech[0] ? 0.65f : 1.0f));
            speakCtxBtn.setOnClickListener(v -> speak(ttsHolder[0], ttsReady[0], sentence, src, slowSpeech[0] ? 0.65f : 1.0f));
            copyWordBtn.setOnClickListener(v -> {
                String copyText = latestInstant[0].isEmpty() ? word : word + " — " + latestInstant[0];
                copyToClipboard(context, "CaptionWord", copyText);
                Utils.showToastShort(str("morphe_word_copied_toast"));
            });
            copyAiBtn.setOnClickListener(v -> {
                String body = latestAi[0].isEmpty() ? aiBody.getText().toString() : latestAi[0];
                copyToClipboard(context, "CaptionWordAI", word + "\n" + body);
                Utils.showToastShort(str("morphe_word_copied_toast"));
            });
            starBtn.setOnClickListener(v -> {
                if (CaptionVocabularyStore.contains(word)) {
                    CaptionVocabularyStore.remove(word);
                    starBtn.setText("☆");
                    starBtn.setTextColor(TEXT_PRIMARY);
                    starBtn.setBackground(roundedRect(CHIP_BG, Dim.dp(10), DIVIDER, Dim.dp(1)));
                } else {
                    String savedMeaning = !latestInstant[0].isEmpty() ? latestInstant[0] : latestAi[0];
                    CaptionVocabularyStore.save(new CaptionVocabularyStore.Entry(
                            word, savedMeaning, sentence, src,
                            VideoInformation.getVideoId(), VideoInformation.getVideoTime(),
                            System.currentTimeMillis()));
                    starBtn.setText("★");
                    starBtn.setTextColor(STAR_COLOR);
                    starBtn.setBackground(roundedRect(ACCENT_DARK, Dim.dp(10), STAR_COLOR, Dim.dp(1)));
                    Utils.showToastShort(str("morphe_word_saved_toast"));
                }
                savedBtn.setText("★ " + str("morphe_word_saved_btn") + " (" + CaptionVocabularyStore.count() + ")");
            });
            savedBtn.setOnClickListener(v -> showSavedWords(context));
            settingsBtn.setOnClickListener(v -> {
                dialog.dismiss();
                DualCaptionsPanel.showApiSettings(context);
            });
            closeBtn.setOnClickListener(v -> dialog.dismiss());

            CaptionWordTranslator translator = new CaptionWordTranslator(
                    Requester::openConnection, () -> System.nanoTime() / 1_000_000L);

            Runnable runAi = () -> {
                CaptionWordTranslator.AiConfig cfg = CaptionWordTranslator.AiConfig.fromSettings();
                if (!cfg.isReady()) {
                    aiBody.setTextColor(TEXT_SECONDARY);
                    aiBody.setText(str("morphe_word_ai_missing_key"));
                    return;
                }
                aiLabel.setText(str("morphe_word_ai_title") + " · " + cfg.provider().name());
                aiBody.setTextColor(TEXT_SECONDARY);
                aiBody.setText(str("morphe_word_ai_loading"));
                askAiBtn.setEnabled(false);
                Utils.runOnBackgroundThread(() -> {
                    try {
                        String explanation = translator.explainWithAi(cfg, word, sentence, dst);
                        latestAi[0] = explanation;
                        Utils.runOnMainThread(() -> {
                            aiBody.setTextColor(TEXT_PRIMARY);
                            aiBody.setText(formatMarkdown(explanation));
                            applyTextDirection(aiBody, explanation);
                            askAiBtn.setEnabled(true);
                        });
                    } catch (Exception ex) {
                        String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                        Utils.runOnMainThread(() -> {
                            aiBody.setTextColor(ERROR_COLOR);
                            aiBody.setText("✕ " + msg);
                            askAiBtn.setEnabled(true);
                        });
                    }
                });
            };
            askAiBtn.setOnClickListener(v -> runAi.run());

            View.OnClickListener followClick = v -> {
                String kind = v == btnExamples ? "examples" : (v == btnSynonyms ? "synonyms" : "root");
                CaptionWordTranslator.AiConfig cfg = CaptionWordTranslator.AiConfig.fromSettings();
                if (!cfg.isReady()) {
                    aiBody.setTextColor(TEXT_SECONDARY);
                    aiBody.setText(str("morphe_word_ai_missing_key"));
                    return;
                }
                aiBody.setTextColor(TEXT_SECONDARY);
                aiBody.setText(str("morphe_word_ai_loading"));
                Utils.runOnBackgroundThread(() -> {
                    try {
                        String ans = translator.explainFollowUp(cfg, word, sentence, kind);
                        latestAi[0] = ans;
                        Utils.runOnMainThread(() -> {
                            aiBody.setTextColor(TEXT_PRIMARY);
                            aiBody.setText(formatMarkdown(ans));
                            applyTextDirection(aiBody, ans);
                        });
                    } catch (Exception ex) {
                        String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                        Utils.runOnMainThread(() -> {
                            aiBody.setTextColor(ERROR_COLOR);
                            aiBody.setText("✕ " + msg);
                        });
                    }
                });
            };
            btnExamples.setOnClickListener(followClick);
            btnSynonyms.setOnClickListener(followClick);
            btnRoot.setOnClickListener(followClick);

            // 1. Instant cached/machine translation
            Utils.runOnBackgroundThread(() -> {
                try {
                    String meaning = translator.translateInstant(word, src, dst);
                    latestInstant[0] = meaning;
                    Utils.runOnMainThread(() -> {
                        instantText.setTextColor(Color.WHITE);
                        instantText.setText(meaning.isEmpty() ? word : meaning);
                        applyTextDirection(instantText, meaning);
                    });
                } catch (Exception ex) {
                    String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                    Utils.runOnMainThread(() -> {
                        instantText.setTextColor(ERROR_COLOR);
                        instantText.setText("✕ " + msg);
                    });
                }
            });

            // 2. Auto AI explanation if enabled & configured
            if (Settings.CAPTION_WORD_USE_AI.get() && aiCfg.isReady()) {
                runAi.run();
            }

            dialog.setOnDismissListener(d -> {
                if (ttsHolder[0] != null) {
                    try {
                        ttsHolder[0].stop();
                        ttsHolder[0].shutdown();
                    } catch (Exception ignored) {}
                }
                if (resumeOnDismiss) {
                    dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY);
                }
            });

            dialog.setContentView(root);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(24), Dim.dp(450));
                lp.gravity = Gravity.CENTER;
                lp.dimAmount = 0.35f;
                w.setAttributes(lp);
            }
            CaptionDialogs.show(dialog, () -> {});
            CaptionAnimator.animateDialogEnter(root, true);
        } catch (Exception ex) {
            Logger.printException(() -> "CaptionWordLookupDialog.show failure", ex);
        }
    }

    @SuppressLint("SetTextI18n")
    public static void showSavedWords(Context context) {
        try {
            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(roundedRect(0xF2121620, Dim.dp(18), 0x44FFFFFF, Dim.dp(1)));
            root.setPadding(Dim.dp(14), Dim.dp(12), Dim.dp(14), Dim.dp(12));

            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(context);
            title.setText("★ " + str("morphe_word_saved_title"));
            title.setTextColor(Color.WHITE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView quizBtn = makeSmallChip(context, str("morphe_word_flashcards_btn"), true);
            TextView close = makeIconPill(context, "✕", false);
            addWithMargin(header, quizBtn, 0, Dim.dp(5));
            close.setOnClickListener(v -> dialog.dismiss());
            header.addView(close);
            root.addView(header);

            TextView stats = makeLabel(context, "", TEXT_SECONDARY);
            stats.setPadding(Dim.dp(2), Dim.dp(4), 0, Dim.dp(4));
            root.addView(stats);

            EditText search = new EditText(context);
            search.setHint(str("morphe_dual_captions_search_language"));
            search.setHintTextColor(0x88AAB4C4);
            search.setTextColor(TEXT_PRIMARY);
            search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            search.setSingleLine(true);
            search.setBackground(roundedRect(CARD_BG, Dim.dp(10), DIVIDER, Dim.dp(1)));
            search.setPadding(Dim.dp(12), Dim.dp(8), Dim.dp(12), Dim.dp(8));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.setMargins(0, Dim.dp(4), 0, Dim.dp(8));
            root.addView(search, sp);

            ScrollView scroll = new ScrollView(context);
            LinearLayout list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(list);
            root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(340)));

            Runnable[] render = new Runnable[1];
            render[0] = () -> {
                String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                list.removeAllViews();
                List<CaptionVocabularyStore.Entry> entries = CaptionVocabularyStore.list();
                stats.setText(entries.size() + " · ✓ " + CaptionVocabularyStore.masteredCount());
                int shown = 0;
                for (CaptionVocabularyStore.Entry e : entries) {
                    if (!q.isEmpty()
                            && !e.word().toLowerCase(Locale.ROOT).contains(q)
                            && !e.translation().toLowerCase(Locale.ROOT).contains(q)
                            && !e.context().toLowerCase(Locale.ROOT).contains(q)) continue;
                    shown++;
                    LinearLayout card = makeCard(context);
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cp.setMargins(0, Dim.dp(3), 0, Dim.dp(3));

                    LinearLayout top = new LinearLayout(context);
                    top.setOrientation(LinearLayout.HORIZONTAL);
                    top.setGravity(Gravity.CENTER_VERTICAL);
                    TextView w = new TextView(context);
                    w.setText((e.mastered() ? "✓ " : "") + e.word());
                    w.setTextColor(e.mastered() ? OK_COLOR : STAR_COLOR);
                    w.setTypeface(Typeface.DEFAULT_BOLD);
                    w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    top.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    TextView masterBtn = makeSmallChip(context, e.mastered() ? "✓" : "○", e.mastered());
                    masterBtn.setOnClickListener(v -> {
                        CaptionVocabularyStore.setMastered(e.word(), !e.mastered());
                        render[0].run();
                    });
                    TextView del = makeSmallChip(context, "✕", false);
                    del.setOnClickListener(v -> {
                        CaptionVocabularyStore.remove(e.word());
                        render[0].run();
                    });
                    addWithMargin(top, masterBtn, 0, Dim.dp(4));
                    top.addView(del);
                    card.addView(top);

                    TextView tr = new TextView(context);
                    tr.setText(e.translation());
                    tr.setTextColor(Color.WHITE);
                    tr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    applyTextDirection(tr, e.translation());
                    card.addView(tr);

                    if (!e.context().isEmpty()) {
                        TextView ctx = new TextView(context);
                        ctx.setText(e.context());
                        ctx.setTextColor(TEXT_SECONDARY);
                        ctx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        ctx.setPadding(0, Dim.dp(3), 0, 0);
                        card.addView(ctx);
                    }
                    card.setOnClickListener(v -> show(context, e.word(), e.context(), e.language(), "ar"));
                    list.addView(card, cp);
                }
                if (shown == 0) {
                    TextView empty = makeLabel(context, str("morphe_word_saved_empty"), TEXT_SECONDARY);
                    empty.setGravity(Gravity.CENTER);
                    empty.setPadding(Dim.dp(12), Dim.dp(24), Dim.dp(12), Dim.dp(24));
                    list.addView(empty);
                }
            };
            render[0].run();

            quizBtn.setOnClickListener(v -> showFlashcards(context, render[0]));

            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render[0].run(); }
                @Override public void afterTextChanged(Editable s) {}
            });

            LinearLayout footer = new LinearLayout(context);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setPadding(0, Dim.dp(8), 0, 0);
            TextView exportTsvBtn = makeSmallChip(context, str("morphe_word_export_tsv"), true);
            TextView exportJsonBtn = makeSmallChip(context, "JSON", false);
            TextView clearBtn = makeSmallChip(context, str("morphe_word_clear_all"), false);
            exportTsvBtn.setOnClickListener(v -> {
                String tsv = CaptionVocabularyStore.exportTsv();
                if (!tsv.isEmpty()) {
                    copyToClipboard(context, "SavedWordsTSV", tsv);
                    Utils.showToastShort(str("morphe_word_export_toast"));
                }
            });
            exportJsonBtn.setOnClickListener(v -> {
                String json = CaptionVocabularyStore.exportJson();
                if (!json.isEmpty() && !"[]".equals(json)) {
                    copyToClipboard(context, "SavedWordsJSON", json);
                    Utils.showToastShort(str("morphe_word_copied_toast"));
                }
            });
            clearBtn.setOnClickListener(v -> {
                CaptionVocabularyStore.clear();
                render[0].run();
            });
            addWeighted(footer, exportTsvBtn, 0, Dim.dp(3));
            addWeighted(footer, exportJsonBtn, Dim.dp(3), Dim.dp(3));
            addWeighted(footer, clearBtn, Dim.dp(3), 0);
            root.addView(footer);

            dialog.setContentView(root);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(24), Dim.dp(435));
                w.setAttributes(lp);
            }
            CaptionDialogs.show(dialog, () -> {});
        } catch (Exception ex) {
            Logger.printException(() -> "showSavedWords failure", ex);
        }
    }

    @SuppressLint("SetTextI18n")
    private static void showFlashcards(Context context, Runnable onUpdate) {
        List<CaptionVocabularyStore.Entry> cards = new ArrayList<>(CaptionVocabularyStore.list());
        if (cards.isEmpty()) {
            Utils.showToastShort(str("morphe_word_saved_empty"));
            return;
        }
        Collections.shuffle(cards);
        Dialog d = new Dialog(context);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCanceledOnTouchOutside(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(roundedRect(0xF5121620, Dim.dp(20), 0x663EA6FF, Dim.dp(1)));
        root.setPadding(Dim.dp(16), Dim.dp(14), Dim.dp(16), Dim.dp(14));

        int[] idx = {0};
        boolean[] revealed = {false};

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView progress = makeLabel(context, "", ACCENT);
        top.addView(progress, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = makeIconPill(context, "✕", false);
        close.setOnClickListener(v -> { d.dismiss(); onUpdate.run(); });
        top.addView(close);
        root.addView(top);

        LinearLayout cardFace = makeCard(context);
        cardFace.setGravity(Gravity.CENTER);
        cardFace.setMinimumHeight(Dim.dp(190));
        LinearLayout.LayoutParams cfp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cfp.setMargins(0, Dim.dp(10), 0, Dim.dp(10));
        TextView wordTv = new TextView(context);
        wordTv.setGravity(Gravity.CENTER);
        wordTv.setTextColor(Color.WHITE);
        wordTv.setTypeface(Typeface.DEFAULT_BOLD);
        wordTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        TextView ctxTv = new TextView(context);
        ctxTv.setGravity(Gravity.CENTER);
        ctxTv.setTextColor(TEXT_SECONDARY);
        ctxTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        ctxTv.setPadding(0, Dim.dp(8), 0, 0);
        TextView ansTv = new TextView(context);
        ansTv.setGravity(Gravity.CENTER);
        ansTv.setTextColor(OK_COLOR);
        ansTv.setTypeface(Typeface.DEFAULT_BOLD);
        ansTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        ansTv.setPadding(0, Dim.dp(12), 0, 0);
        cardFace.addView(wordTv);
        cardFace.addView(ctxTv);
        cardFace.addView(ansTv);
        root.addView(cardFace, cfp);

        Runnable render = () -> {
            CaptionVocabularyStore.Entry e = cards.get(idx[0]);
            progress.setText((idx[0] + 1) + " / " + cards.size());
            wordTv.setText(e.word());
            ctxTv.setText(e.context());
            if (revealed[0]) {
                ansTv.setText(e.translation());
                ansTv.setTextColor(OK_COLOR);
                applyTextDirection(ansTv, e.translation());
            } else {
                ansTv.setText(str("morphe_word_flashcard_tap"));
                ansTv.setTextColor(ACCENT);
            }
        };
        cardFace.setOnClickListener(v -> { revealed[0] = !revealed[0]; render.run(); });
        render.run();

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView againBtn = makeSmallChip(context, str("morphe_word_flashcard_again"), false);
        TextView knowBtn = makeSmallChip(context, str("morphe_word_flashcard_know"), true);
        againBtn.setOnClickListener(v -> {
            CaptionVocabularyStore.setMastered(cards.get(idx[0]).word(), false);
            idx[0] = (idx[0] + 1) % cards.size();
            revealed[0] = false;
            render.run();
        });
        knowBtn.setOnClickListener(v -> {
            CaptionVocabularyStore.setMastered(cards.get(idx[0]).word(), true);
            idx[0] = (idx[0] + 1) % cards.size();
            revealed[0] = false;
            render.run();
        });
        addWeighted(actions, againBtn, 0, Dim.dp(4));
        addWeighted(actions, knowBtn, Dim.dp(4), 0);
        root.addView(actions);

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(28), Dim.dp(410));
            w.setAttributes(lp);
        }
        CaptionDialogs.show(d, onUpdate);
    }

    /** Formats simple Markdown (**bold**, ### headings) cleanly without stray syntax characters. */
    static CharSequence formatMarkdown(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = raw.replace("\r\n", "\n").split("\n", -1);
        for (int li = 0; li < lines.length; li++) {
            String line = lines[li];
            boolean isHeading = false;
            if (line.startsWith("### ")) { line = line.substring(4); isHeading = true; }
            else if (line.startsWith("## ")) { line = line.substring(3); isHeading = true; }
            else if (line.startsWith("# ")) { line = line.substring(2); isHeading = true; }
            int lineStart = out.length();
            int pos = 0;
            while (pos < line.length()) {
                int boldStart = line.indexOf("**", pos);
                if (boldStart < 0) {
                    out.append(line.substring(pos));
                    break;
                }
                int boldEnd = line.indexOf("**", boldStart + 2);
                if (boldEnd < 0) {
                    out.append(line.substring(pos));
                    break;
                }
                out.append(line.substring(pos, boldStart));
                int spanStart = out.length();
                out.append(line.substring(boldStart + 2, boldEnd));
                out.setSpan(new StyleSpan(Typeface.BOLD), spanStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                pos = boldEnd + 2;
            }
            if (isHeading && out.length() > lineStart) {
                out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(ACCENT), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (li < lines.length - 1) out.append('\n');
        }
        return out;
    }

    static boolean containsArabic(@Nullable String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x0600 && c <= 0x06FF) return true;
        }
        return false;
    }

    private static void applyTextDirection(TextView tv, String text) {
        boolean rtl = containsArabic(text);
        tv.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
        tv.setGravity(rtl ? Gravity.START | Gravity.RIGHT : Gravity.START | Gravity.LEFT);
    }

    private static void speak(@Nullable TextToSpeech tts, boolean ready, String text, String lang, float rate) {
        if (tts == null || !ready || text.isEmpty()) return;
        try {
            String clean = lang == null || lang.isEmpty() || "auto".equalsIgnoreCase(lang) ? "en" : lang;
            tts.setLanguage(Locale.forLanguageTag(clean));
            tts.setSpeechRate(rate);
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "caption-word-tts");
        } catch (Exception ex) {
            Logger.printDebug(() -> "TTS speak failed: " + ex.getMessage());
        }
    }

    private static void dispatchMediaKey(Context context, int keyCode) {
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            long now = System.currentTimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        } catch (Exception ex) {
            Logger.printDebug(() -> "Media key dispatch failed: " + ex.getMessage());
        }
    }

    private static void copyToClipboard(Context context, String label, String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private static CharSequence highlightWord(String sentence, String word) {
        SpannableStringBuilder span = new SpannableStringBuilder(sentence);
        String lowerS = sentence.toLowerCase(Locale.ROOT);
        String lowerW = word.toLowerCase(Locale.ROOT);
        int idx = lowerS.indexOf(lowerW);
        if (idx >= 0) {
            span.setSpan(new BackgroundColorSpan(HIGHLIGHT_BG), idx, idx + word.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new ForegroundColorSpan(HIGHLIGHT_FG), idx, idx + word.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new StyleSpan(Typeface.BOLD), idx, idx + word.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return span;
    }

    static String cleanWord(@Nullable String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        int start = 0, end = t.length();
        while (start < end && !Character.isLetterOrDigit(t.codePointAt(start))) {
            start += Character.charCount(t.codePointAt(start));
        }
        while (end > start && !Character.isLetterOrDigit(t.codePointBefore(end))) {
            end -= Character.charCount(t.codePointBefore(end));
        }
        return t.substring(start, end);
    }

    private static String resolveTargetLanguage(String sourceLang, String preferred) {
        String s = CaptionLanguage.getLanguageKey(sourceLang);
        String p = preferred == null || preferred.isEmpty() ? "ar" : CaptionLanguage.getLanguageKey(preferred);
        if (!s.isEmpty() && s.equals(p)) {
            return "ar".equals(s) ? "en" : "ar";
        }
        return p.isEmpty() ? "ar" : p;
    }

    private static LinearLayout makeCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedRect(CARD_BG, Dim.dp(12), DIVIDER, Dim.dp(1)));
        card.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
        return card;
    }

    private static TextView makeLabel(Context context, String text, int color) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private static TextView makeIconPill(Context context, String icon, boolean accent) {
        TextView tv = new TextView(context);
        tv.setText(icon);
        tv.setTextColor(accent ? ACCENT : TEXT_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Dim.dp(9), Dim.dp(6), Dim.dp(9), Dim.dp(6));
        tv.setBackground(roundedRect(accent ? ACCENT_DARK : CHIP_BG, Dim.dp(10), accent ? ACCENT : DIVIDER, Dim.dp(1)));
        return tv;
    }

    private static TextView makeSmallChip(Context context, String label, boolean accent) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(accent ? ACCENT : TEXT_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Dim.dp(8), Dim.dp(6), Dim.dp(8), Dim.dp(6));
        tv.setBackground(roundedRect(accent ? ACCENT_DARK : CHIP_BG, Dim.dp(9), accent ? ACCENT : DIVIDER, Dim.dp(1)));
        return tv;
    }

    private static View spacer(Context context, int dp) {
        View v = new View(context);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(dp)));
        return v;
    }

    private static void addWithMargin(LinearLayout row, View child, int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(left, 0, right, 0);
        row.addView(child, lp);
    }

    private static void addWeighted(LinearLayout row, View child, int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(left, 0, right, 0);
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

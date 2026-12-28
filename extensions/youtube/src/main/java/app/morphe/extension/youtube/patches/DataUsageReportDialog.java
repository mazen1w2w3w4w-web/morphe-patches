/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.captions.CaptionAnimator;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Clean, lightweight report dialog for internet data usage ("استهلاكك").
 * Displays Today, Session, 7-Day, Month, All-Time totals (Wi-Fi vs Mobile),
 * a 7-day pure-View bar chart, mobile budget progress, active codec efficiency (read-only),
 * copy report, and reset controls.
 */
@SuppressWarnings("deprecation")
public final class DataUsageReportDialog {
    private static final int SURFACE_BG = 0xF5141820;
    private static final int CARD_BG = 0xFF1F2530;
    private static final int ACCENT = 0xFF3EA6FF;
    private static final int MOBILE_COLOR = 0xFFFF9F43;
    private static final int WIFI_COLOR = 0xFF5CE08A;
    private static final int TEXT_PRIMARY = 0xFFF5F7FA;
    private static final int TEXT_SECONDARY = 0xFFAAB4C4;

    private DataUsageReportDialog() {}

    public static void show(Context context) {
        try {
            DataUsageLedger ledger = DataUsageTracker.sampleAndGet(true);
            String today = DataUsageTracker.todayIso();
            String month = today.length() >= 7 ? today.substring(0, 7) : today;

            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout outer = new LinearLayout(context);
            outer.setOrientation(LinearLayout.VERTICAL);
            outer.setBackground(roundedRect(SURFACE_BG, Dim.dp(18), 0x33FFFFFF, Dim.dp(1)));
            outer.setPadding(Dim.dp(16), Dim.dp(14), Dim.dp(16), Dim.dp(14));

            // Header
            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(context);
            title.setText(str("morphe_your_mods_usage_title"));
            title.setTextColor(TEXT_PRIMARY);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView close = makePill(context, "✕", 0xFF28303C, TEXT_PRIMARY);
            close.setOnClickListener(v -> dialog.dismiss());
            header.addView(close);
            outer.addView(header);

            ScrollView scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(0, Dim.dp(10), 0, Dim.dp(6));

            DataUsageLedger.DayBucket todayBucket = ledger.today(today);
            // Today Card
            LinearLayout todayCard = makeCard(context);
            todayCard.addView(makeStatRow(context, str("morphe_usage_today_total"),
                    DataUsageLedger.formatBytes(todayBucket.total()), TEXT_PRIMARY, true));
            todayCard.addView(makeStatRow(context, "📡 Wi-Fi",
                    DataUsageLedger.formatBytes(todayBucket.wifiTotal()), WIFI_COLOR, false));
            todayCard.addView(makeStatRow(context, "📶 " + str("morphe_usage_mobile_label"),
                    DataUsageLedger.formatBytes(todayBucket.mobileTotal()), MOBILE_COLOR, false));
            todayCard.addView(makeStatRow(context, str("morphe_usage_session_label"),
                    DataUsageLedger.formatBytes(ledger.sessionTotal())
                            + " (↓" + DataUsageLedger.formatBytes(ledger.sessionRx())
                            + " ↑" + DataUsageLedger.formatBytes(ledger.sessionTx()) + ")",
                    TEXT_SECONDARY, false));
            body.addView(todayCard);

            // Totals Card
            body.addView(spacer(context, 8));
            LinearLayout totalsCard = makeCard(context);
            totalsCard.addView(makeStatRow(context, str("morphe_usage_7days"),
                    DataUsageLedger.formatBytes(ledger.last7DaysTotal()), TEXT_PRIMARY, false));
            totalsCard.addView(makeStatRow(context, str("morphe_usage_month") + " (" + month + ")",
                    DataUsageLedger.formatBytes(ledger.totalForMonth(month))
                            + " · M: " + DataUsageLedger.formatBytes(ledger.mobileForMonth(month)),
                    ACCENT, false));
            totalsCard.addView(makeStatRow(context, str("morphe_usage_all_time"),
                    DataUsageLedger.formatBytes(ledger.allTimeTotal())
                            + " (W: " + DataUsageLedger.formatBytes(ledger.allWifiTotal())
                            + " / M: " + DataUsageLedger.formatBytes(ledger.allMobileTotal()) + ")",
                    TEXT_PRIMARY, true));

            int limitMb = Settings.DATA_USAGE_MOBILE_LIMIT_MB.get();
            if (limitMb > 0) {
                long usedMobile = ledger.mobileForMonth(month);
                long limitBytes = limitMb * 1024L * 1024L;
                int pct = (int) Math.min(100L, (usedMobile * 100L) / Math.max(1L, limitBytes));
                TextView budgetLbl = new TextView(context);
                budgetLbl.setText(str("morphe_usage_budget_label") + ": " + pct + "% ("
                        + DataUsageLedger.formatBytes(usedMobile) + " / " + limitMb + " MB)");
                budgetLbl.setTextColor(pct >= 80 ? MOBILE_COLOR : TEXT_SECONDARY);
                budgetLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                budgetLbl.setPadding(0, Dim.dp(8), 0, Dim.dp(4));
                totalsCard.addView(budgetLbl);
                ProgressBar bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100);
                bar.setProgress(pct);
                totalsCard.addView(bar, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(8)));
            }
            body.addView(totalsCard);

            // 7-day Mini Bar Chart Card
            List<DataUsageLedger.DayBucket> days = ledger.recentDays(7);
            if (!days.isEmpty()) {
                body.addView(spacer(context, 8));
                LinearLayout chartCard = makeCard(context);
                TextView chartTitle = new TextView(context);
                chartTitle.setText(str("morphe_usage_chart_title"));
                chartTitle.setTextColor(TEXT_PRIMARY);
                chartTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                chartTitle.setTypeface(Typeface.DEFAULT_BOLD);
                chartTitle.setPadding(0, 0, 0, Dim.dp(8));
                chartCard.addView(chartTitle);

                Collections.reverse(days);
                long maxDay = 1L;
                for (DataUsageLedger.DayBucket d : days) maxDay = Math.max(maxDay, d.total());

                LinearLayout barsRow = new LinearLayout(context);
                barsRow.setOrientation(LinearLayout.HORIZONTAL);
                barsRow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                barsRow.setMinimumHeight(Dim.dp(92));
                int maxBarH = Dim.dp(64);
                for (DataUsageLedger.DayBucket d : days) {
                    LinearLayout col = new LinearLayout(context);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    int barH = Math.max(Dim.dp(4), (int) ((d.total() * maxBarH) / maxDay));
                    View bar = new View(context);
                    int color = d.mobileTotal() > d.wifiTotal() ? MOBILE_COLOR : WIFI_COLOR;
                    bar.setBackground(roundedRect(color, Dim.dp(4), 0, 0));
                    LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Dim.dp(18), barH);
                    col.addView(bar, bp);

                    TextView dayLbl = new TextView(context);
                    dayLbl.setText(d.date.length() >= 10 ? d.date.substring(5) : d.date);
                    dayLbl.setTextColor(TEXT_SECONDARY);
                    dayLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                    dayLbl.setPadding(0, Dim.dp(4), 0, 0);
                    col.addView(dayLbl);
                    barsRow.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }
                chartCard.addView(barsRow);
                body.addView(chartCard);
            }

            // Read-only codec efficiency card
            body.addView(spacer(context, 8));
            LinearLayout codecCard = makeCard(context);
            String vCodec = DisableVideoCodecsPatch.getVideoCodec().name();
            String aCodec = DisableVideoCodecsPatch.getAudioCodec().name();
            int estV = CodecDataSaverPolicy.estimateMbPerHour(1080, vCodec, false);
            int estA = CodecDataSaverPolicy.estimateAudioMbPerHour(aCodec);
            int savedPct = CodecDataSaverPolicy.estimateSavingsPercent(1080, vCodec, false);
            codecCard.addView(makeStatRow(context, str("morphe_usage_active_codecs"),
                    vCodec + " / " + aCodec, ACCENT, true));
            codecCard.addView(makeStatRow(context, str("morphe_usage_est_1080"),
                    "≈ " + (estV + estA) + " MB/h" + (savedPct > 0 ? " (−" + savedPct + "% vs AVC)" : ""),
                    WIFI_COLOR, false));
            body.addView(codecCard);

            scroll.addView(body);
            int maxH = Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.62f);
            outer.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxH, Dim.dp(430))));

            // Action row
            LinearLayout actions = new LinearLayout(context);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setPadding(0, Dim.dp(10), 0, 0);
            Button copyBtn = new Button(context);
            copyBtn.setText(str("morphe_usage_copy_report"));
            copyBtn.setAllCaps(false);
            copyBtn.setTextColor(Color.WHITE);
            copyBtn.setBackground(roundedRect(ACCENT, Dim.dp(10), 0, 0));
            copyBtn.setOnClickListener(v -> {
                String report = ledger.formatReportText(today)
                        + "\nActive codecs: Video=" + vCodec + ", Audio=" + aCodec;
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("YouTube Data Usage", report));
                Utils.showToastShort(str("morphe_usage_copied_toast"));
            });
            Button resetBtn = new Button(context);
            resetBtn.setText(str("morphe_usage_reset_btn"));
            resetBtn.setAllCaps(false);
            resetBtn.setTextColor(0xFFFF6B6B);
            resetBtn.setBackground(roundedRect(0xFF2B2226, Dim.dp(10), 0x55FF6B6B, Dim.dp(1)));
            resetBtn.setOnClickListener(v -> new AlertDialog.Builder(context)
                    .setTitle(str("morphe_usage_reset_btn"))
                    .setMessage(str("morphe_usage_reset_confirm"))
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        DataUsageTracker.resetAll();
                        Utils.showToastShort(str("morphe_usage_reset_done"));
                        dialog.dismiss();
                        show(context);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show());
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp1.setMarginEnd(Dim.dp(6));
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp2.setMarginStart(Dim.dp(6));
            actions.addView(copyBtn, lp1);
            actions.addView(resetBtn, lp2);
            outer.addView(actions);

            dialog.setContentView(outer);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.width = Math.min(context.getResources().getDisplayMetrics().widthPixels - Dim.dp(24), Dim.dp(440));
                lp.gravity = Gravity.CENTER;
                lp.dimAmount = 0.35f;
                w.setAttributes(lp);
            }
            CaptionDialogs.show(dialog, () -> {});
            CaptionAnimator.animateDialogEnter(outer, false);
        } catch (Exception ex) {
            Logger.printException(() -> "DataUsageReportDialog.show failure", ex);
        }
    }

    private static LinearLayout makeCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedRect(CARD_BG, Dim.dp(12), 0x22FFFFFF, Dim.dp(1)));
        card.setPadding(Dim.dp(12), Dim.dp(10), Dim.dp(12), Dim.dp(10));
        return card;
    }

    private static LinearLayout makeStatRow(Context ctx, String label, String value, int valueColor, boolean bold) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Dim.dp(2), 0, Dim.dp(2));
        TextView l = new TextView(ctx);
        l.setText(label);
        l.setTextColor(TEXT_SECONDARY);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        TextView v = new TextView(ctx);
        v.setText(value);
        v.setTextColor(valueColor);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(v);
        return row;
    }

    private static TextView makePill(Context ctx, String text, int bg, int fg) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setPadding(Dim.dp(12), Dim.dp(6), Dim.dp(12), Dim.dp(6));
        tv.setBackground(roundedRect(bg, Dim.dp(10), 0, 0));
        return tv;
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

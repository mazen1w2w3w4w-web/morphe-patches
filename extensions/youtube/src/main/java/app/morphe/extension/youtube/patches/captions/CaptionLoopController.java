/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.Handler;
import android.os.Looper;

import java.util.Locale;

import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Language Reactor-style A-B shadowing loop controller:
 * mark start (A) and end (B) timestamps to continuously repeat a phrase while practicing.
 */
public final class CaptionLoopController {
    private static final long TICK_MS = 250L;
    private static final Handler handler = new Handler(Looper.getMainLooper());

    private static long pointA = -1L;
    private static long pointB = -1L;
    private static boolean active;
    private static String loopVideoId = "";
    private static boolean scheduled;

    private static final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            scheduled = false;
            if (!active || pointA < 0 || pointB <= pointA + 400L) return;
            String currentVideo = VideoInformation.getVideoId();
            if (currentVideo == null || !currentVideo.equals(loopVideoId)) {
                clear();
                return;
            }
            if (VideoState.getCurrent() == VideoState.PLAYING) {
                long pos = VideoInformation.getVideoTime();
                if (pos >= pointB) {
                    VideoInformation.seekTo(pointA);
                }
            }
            scheduleNext();
        }
    };

    private CaptionLoopController() {}

    public static void setA() {
        long now = Math.max(0L, VideoInformation.getVideoTime());
        String vid = VideoInformation.getVideoId();
        if (vid == null || vid.isEmpty()) return;
        if (!vid.equals(loopVideoId)) {
            pointB = -1L;
            active = false;
        }
        loopVideoId = vid;
        pointA = now;
        if (pointB > pointA + 400L) {
            active = true;
            scheduleNext();
        }
    }

    public static void setB() {
        long now = Math.max(0L, VideoInformation.getVideoTime());
        String vid = VideoInformation.getVideoId();
        if (vid == null || vid.isEmpty()) return;
        if (!vid.equals(loopVideoId) || pointA < 0) {
            // Auto-set A to 5 seconds earlier for one-tap shadowing.
            loopVideoId = vid;
            pointA = Math.max(0L, now - 5_000L);
        }
        if (now <= pointA + 400L) {
            pointB = pointA + 3_000L;
        } else {
            pointB = now;
        }
        active = true;
        VideoInformation.seekTo(pointA);
        scheduleNext();
    }

    public static boolean toggle() {
        if (pointA < 0 || pointB <= pointA + 400L) return false;
        active = !active;
        if (active) {
            VideoInformation.seekTo(pointA);
            scheduleNext();
        }
        return active;
    }

    public static void clear() {
        active = false;
        pointA = -1L;
        pointB = -1L;
        loopVideoId = "";
        handler.removeCallbacks(ticker);
        scheduled = false;
    }

    public static boolean isActive() {
        return active && pointA >= 0 && pointB > pointA + 400L;
    }

    public static String statusText() {
        if (pointA < 0 && pointB < 0) return "A–B";
        String a = pointA < 0 ? "--" : formatMs(pointA);
        String b = pointB < 0 ? "--" : formatMs(pointB);
        return (isActive() ? "🔁 " : "") + a + " → " + b;
    }

    private static void scheduleNext() {
        if (scheduled) return;
        scheduled = true;
        handler.postDelayed(ticker, TICK_MS);
    }

    private static String formatMs(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        return String.format(Locale.ROOT, "%d:%02d", totalSec / 60L, totalSec % 60L);
    }
}

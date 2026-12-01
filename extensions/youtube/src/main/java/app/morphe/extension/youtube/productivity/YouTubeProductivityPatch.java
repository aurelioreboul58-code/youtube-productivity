/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.settings.Settings;

/** Runtime hooks for a permanent viewing quota earned through phone-off periods. */
@SuppressWarnings("unused")
public final class YouTubeProductivityPatch {
    private static final String PREFERENCES = "morphe_youtube_productivity";
    private static final String KEY_DAY = "quota_day";
    private static final String KEY_REMAINING_MS = "quota_remaining_ms";
    private static final String KEY_GRANTED_PERIODS = "quota_granted_periods";
    private static final String KEY_WARNING_SENT = "quota_warning_sent";
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final long FIVE_MINUTES_MS = 5L * 60L * 1_000L;
    private static final long MAX_TICK_ELAPSED_MS = 2_000L;

    private static final Object lock = new Object();
    private static String quotaDay = "";
    private static long remainingMs;
    private static Set<String> grantedPeriods = new HashSet<>();
    private static boolean warningSent;
    private static boolean playerIsPlaying;
    private static boolean appVisible;
    private static long lastPlaybackTickElapsedMs = -1;
    private static boolean dismissRequested;

    private YouTubeProductivityPatch() {
    }

    /** Makes the permanent setting unavailable after it has intentionally been switched on. */
    public static final class ProductivityGuardAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.YOUTUBE_PRODUCTIVITY_LOCKED.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.YOUTUBE_PRODUCTIVITY_LOCKED);
        }
    }

    /** Called at the main activity creation, after the app has a usable window. */
    public static void initialize(Activity activity) {
        if (isEnabled()) {
            synchronized (lock) {
                loadStateForToday();
            }
        }
        ProductivityWall.initialize(activity);
    }

    /** Refreshes the already attached wall immediately after the irreversible setting is enabled. */
    public static void onActivated() {
        ProductivityWall.refresh();
    }

    /** Paused/background playback is deliberately free: only visible viewing time is charged. */
    static void appVisibilityChanged(boolean visible) {
        synchronized (lock) {
            appVisible = visible;
            lastPlaybackTickElapsedMs = -1;
        }
    }

    /** Called by the import activity after the shared YouTube registry has accepted a period. */
    public static boolean grantQuota(String periodId, long creditMillis) {
        if (periodId == null || periodId.isEmpty() || creditMillis <= 0 || !isEnabled()) return false;
        synchronized (lock) {
            loadStateForToday();
            if (!grantedPeriods.add(periodId)) return false;
            remainingMs = Math.max(0, remainingMs) + creditMillis;
            if (remainingMs > FIVE_MINUTES_MS) warningSent = false;
            saveState(true);
        }
        ProductivityWall.refresh();
        return true;
    }

    static boolean hasRemainingQuota() {
        if (!isEnabled()) return true;
        synchronized (lock) {
            loadStateForToday();
            return remainingMs > 0;
        }
    }

    /** Called before the player enters VIDEO_PLAYING. */
    public static boolean shouldBlockPlayerStatus(Enum<?> status) {
        try {
            if (!isEnabled() || status == null || !"VIDEO_PLAYING".equals(status.name())) return false;
            synchronized (lock) {
                loadStateForToday();
                if (remainingMs > 0) return false;
                playerIsPlaying = false;
                lastPlaybackTickElapsedMs = -1;
            }
            ProductivityWall.refresh();
            Utils.showSnackbarLong(str("morphe_youtube_productivity_quota_required"));
            requestDismissPlayer();
            return true;
        } catch (Exception error) {
            Logger.printException(() -> "YouTube productivity quota check failed", error);
            // A failed guard must not make YouTube unusable.
            return false;
        }
    }

    /** Player state callback. Paused time is never charged. */
    public static void playerStatusChanged(Enum<?> status) {
        if (!isEnabled()) return;
        synchronized (lock) {
            playerIsPlaying = status != null && "VIDEO_PLAYING".equals(status.name());
            lastPlaybackTickElapsedMs = -1;
        }
    }

    /** Player heartbeat. Only foreground playback is charged. */
    public static void videoTimeChanged(long ignoredVideoPositionMs) {
        if (!isEnabled()) return;
        boolean exhausted = false;
        boolean warn = false;
        synchronized (lock) {
            loadStateForToday();
            if (!playerIsPlaying || !appVisible) {
                lastPlaybackTickElapsedMs = -1;
                return;
            }
            final long now = SystemClock.elapsedRealtime();
            if (lastPlaybackTickElapsedMs >= 0) {
                final long elapsed = Math.min(MAX_TICK_ELAPSED_MS,
                        Math.max(0, now - lastPlaybackTickElapsedMs));
                if (elapsed > 0) {
                    remainingMs = Math.max(0, remainingMs - elapsed);
                    if (remainingMs == 0) {
                        exhausted = true;
                        playerIsPlaying = false;
                    } else if (remainingMs <= FIVE_MINUTES_MS && !warningSent) {
                        warningSent = true;
                        warn = true;
                    }
                    saveState(false);
                }
            }
            lastPlaybackTickElapsedMs = now;
        }
        if (warn) Utils.showSnackbarLong(str("morphe_youtube_productivity_five_minutes"));
        if (exhausted) {
            ProductivityWall.refresh();
            Utils.showSnackbarLong(str("morphe_youtube_productivity_quota_finished"));
            requestDismissPlayer();
        }
    }

    private static boolean isEnabled() {
        if (!Settings.YOUTUBE_PRODUCTIVITY_LOCKED.get()) return false;
        // Preserve the one-way activation even if an old cached settings screen tries to turn it off.
        if (!Settings.YOUTUBE_PRODUCTIVITY_GUARD.get()) Settings.YOUTUBE_PRODUCTIVITY_GUARD.save(true);
        return true;
    }

    private static void requestDismissPlayer() {
        synchronized (lock) {
            if (dismissRequested) return;
            dismissRequested = true;
        }
        Utils.runOnMainThreadDelayed(() -> {
            synchronized (lock) {
                dismissRequested = false;
            }
            try {
                final LoadVideoPatch.PlayerInterface player = LoadVideoPatch.getPlayerInterface();
                if (player != null) player.patch_dismissPlayer();
            } catch (Exception error) {
                Logger.printException(() -> "Could not close the blocked YouTube player", error);
            }
        }, 50);
    }

    private static void loadStateForToday() {
        final String today = LocalDate.now(PARIS).toString();
        if (today.equals(quotaDay)) return;
        quotaDay = today;
        remainingMs = 0;
        warningSent = false;
        grantedPeriods = new HashSet<>();
        final SharedPreferences preferences = preferences();
        if (preferences != null && today.equals(preferences.getString(KEY_DAY, ""))) {
            remainingMs = Math.max(0, preferences.getLong(KEY_REMAINING_MS, 0));
            final Set<String> stored = preferences.getStringSet(KEY_GRANTED_PERIODS, Set.of());
            grantedPeriods = stored == null ? new HashSet<>() : new HashSet<>(stored);
            warningSent = preferences.getBoolean(KEY_WARNING_SENT, false);
        } else {
            saveState(true);
        }
    }

    private static void saveState(boolean synchronous) {
        final SharedPreferences preferences = preferences();
        if (preferences == null) return;
        final SharedPreferences.Editor editor = preferences.edit()
                .putString(KEY_DAY, quotaDay)
                .putLong(KEY_REMAINING_MS, remainingMs)
                .putStringSet(KEY_GRANTED_PERIODS, new HashSet<>(grantedPeriods))
                .putBoolean(KEY_WARNING_SENT, warningSent);
        if (synchronous) editor.commit();
        else editor.apply();
    }

    private static SharedPreferences preferences() {
        final Context context = Utils.getContext();
        return context == null ? null : context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}

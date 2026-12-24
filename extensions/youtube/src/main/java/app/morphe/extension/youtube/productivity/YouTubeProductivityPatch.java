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
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/** Permanent YouTube productivity guard with gradual desaturation, delays, audio-only and browse-only cutoff. */
@SuppressWarnings("unused")
public final class YouTubeProductivityPatch {
    private static final String PREFERENCES = "morphe_youtube_productivity";
    private static final String KEY_DAY = "watched_day";
    private static final String KEY_WATCHED_MS = "watched_ms";
    private static final String KEY_AUDIO_ANNOUNCED = "audio_only_announced";
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final long MAX_TICK_ELAPSED_MS = 2_000L;
    private static final long DELAY_TICK_MS = 500L;
    private static final long SNACKBAR_COOLDOWN_MS = 10_000L;

    private static final Object lock = new Object();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static String watchedDay = "";
    private static long watchedMs;
    private static boolean audioOnlyAnnounced;
    private static boolean playerIsPlaying;
    private static boolean appVisible;
    private static long lastPlaybackTickElapsedMs = -1L;
    private static String approvedVideoId = "";
    private static String pendingVideoId = "";
    private static String pendingPlaylistId = "";
    private static long delayUntilElapsedMs;
    private static int inlineBlockId;
    private static boolean dismissRequested;
    private static long lastBlockSnackbarElapsedMs;

    private static final Runnable delayTicker = new Runnable() {
        @Override
        public void run() {
            onDelayTick();
        }
    };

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

    /** Called at the main activity creation, before AppCompat finishes window setup. */
    public static void initialize(Activity activity) {
        if (isGuardActive()) {
            synchronized (lock) {
                loadStateForToday(ZonedDateTime.now(PARIS));
            }
        }
        ProductivityUi.initialize(activity);
    }

    /** Refreshes the guard immediately after the irreversible setting is enabled. */
    public static void onActivated() {
        synchronized (lock) {
            loadStateForToday(ZonedDateTime.now(PARIS));
        }
        refreshVisualState();
    }

    /** Background playback is deliberately uncharged: only foreground playback counts. */
    static void appVisibilityChanged(boolean visible) {
        boolean cancelPending = false;
        synchronized (lock) {
            appVisible = visible;
            lastPlaybackTickElapsedMs = -1L;
            if (!visible && delayUntilElapsedMs > 0L) {
                cancelPending = true;
            }
        }
        if (cancelPending) {
            cancelDelay();
            return;
        }
        if (visible && isGuardActive()) {
            refreshVisualState();
        }
    }

    static boolean isGuardActive() {
        if (!Settings.YOUTUBE_PRODUCTIVITY_LOCKED.get()) return false;
        if (!Settings.YOUTUBE_PRODUCTIVITY_GUARD.get()) Settings.YOUTUBE_PRODUCTIVITY_GUARD.save(true);
        return true;
    }

    static void cancelDelay() {
        final int blockToRelease;
        synchronized (lock) {
            delayUntilElapsedMs = 0L;
            pendingVideoId = "";
            pendingPlaylistId = "";
            playerIsPlaying = false;
            lastPlaybackTickElapsedMs = -1L;
            blockToRelease = inlineBlockId;
            inlineBlockId = 0;
        }
        main.removeCallbacks(delayTicker);
        if (blockToRelease != 0) {
            main.post(() -> LoadVideoPatch.releaseInlinePlaybackBlock(blockToRelease));
        }
        refreshVisualState();
    }

    /** Video ID hook: dismisses the player and runs the countdown before opening the video. */
    public static void onVideoIdChanged(String videoId) {
        if (!isGuardActive() || videoId == null || videoId.isEmpty()) return;
        if (PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) return;
        YouTubeViewingPolicy.Decision decision;
        int delaySeconds = 0;
        synchronized (lock) {
            final ZonedDateTime parisNow = ZonedDateTime.now(PARIS);
            loadStateForToday(parisNow);
            decision = YouTubeViewingPolicy.evaluate(parisNow, watchedMs);
            if (decision.stage.isBlocked()) {
                delayUntilElapsedMs = 0L;
                pendingVideoId = "";
                pendingPlaylistId = "";
                playerIsPlaying = false;
                lastPlaybackTickElapsedMs = -1L;
            } else if (decision.interVideoDelaySeconds > 0 && !videoId.equals(approvedVideoId)) {
                final long now = SystemClock.elapsedRealtime();
                if (videoId.equals(pendingVideoId) && delayUntilElapsedMs > now) {
                    delaySeconds = (int) Math.ceil((delayUntilElapsedMs - now) / 1_000.0);
                } else {
                    pendingVideoId = videoId;
                    pendingPlaylistId = safePlaylistId();
                    delaySeconds = decision.interVideoDelaySeconds;
                    delayUntilElapsedMs = now + delaySeconds * 1_000L;
                }
                playerIsPlaying = false;
                lastPlaybackTickElapsedMs = -1L;
            } else {
                approvedVideoId = videoId;
                pendingVideoId = "";
                pendingPlaylistId = "";
                delayUntilElapsedMs = 0L;
            }
        }
        if (decision.stage.isBlocked()) {
            main.removeCallbacks(delayTicker);
            ProductivityUi.update(decision.saturation, 0, false);
            announceBlock(decision.stage);
            stopAndDismissPlayer(false);
        } else if (delaySeconds > 0) {
            stopAndDismissPlayer(true);
            ProductivityUi.update(decision.saturation, delaySeconds, false);
            scheduleDelayTick();
        } else {
            main.removeCallbacks(delayTicker);
            ProductivityUi.update(decision.saturation, 0, decision.stage == YouTubeViewingPolicy.Stage.AUDIO_ONLY);
        }
    }

    /** Called before the player enters VIDEO_PLAYING. */
    public static boolean shouldBlockPlayerStatus(Enum<?> status) {
        try {
            if (!isGuardActive() || status == null || !"VIDEO_PLAYING".equals(status.name())) return false;
            final long now = SystemClock.elapsedRealtime();
            YouTubeViewingPolicy.Decision decision;
            int remainingDelaySeconds = 0;
            synchronized (lock) {
                final ZonedDateTime parisNow = ZonedDateTime.now(PARIS);
                loadStateForToday(parisNow);
                decision = YouTubeViewingPolicy.evaluate(parisNow, watchedMs);
                if (decision.stage.isBlocked()) {
                    delayUntilElapsedMs = 0L;
                    pendingVideoId = "";
                    pendingPlaylistId = "";
                    playerIsPlaying = false;
                    lastPlaybackTickElapsedMs = -1L;
                } else if (delayUntilElapsedMs > 0L) {
                    final long remainingMs = delayUntilElapsedMs - now;
                    if (remainingMs > 0L) {
                        remainingDelaySeconds = (int) Math.ceil(remainingMs / 1_000.0);
                        playerIsPlaying = false;
                        lastPlaybackTickElapsedMs = -1L;
                    } else {
                        approvedVideoId = pendingVideoId;
                        pendingVideoId = "";
                        pendingPlaylistId = "";
                        delayUntilElapsedMs = 0L;
                    }
                }
            }
            if (decision.stage.isBlocked()) {
                main.removeCallbacks(delayTicker);
                ProductivityUi.update(decision.saturation, 0, false);
                announceBlock(decision.stage);
                stopAndDismissPlayer(false);
                return true;
            }
            if (remainingDelaySeconds > 0) {
                stopAndDismissPlayer(true);
                ProductivityUi.update(decision.saturation, remainingDelaySeconds, false);
                scheduleDelayTick();
                return true;
            }
            return false;
        } catch (Exception error) {
            Logger.printException(() -> "YouTube productivity check failed", error);
            return false;
        }
    }

    /** Player state callback. Paused time is never charged. */
    public static void playerStatusChanged(Enum<?> status) {
        if (!isGuardActive()) return;
        boolean duringDelay;
        synchronized (lock) {
            duringDelay = delayUntilElapsedMs > SystemClock.elapsedRealtime();
            playerIsPlaying = !duringDelay && status != null && "VIDEO_PLAYING".equals(status.name());
            lastPlaybackTickElapsedMs = -1L;
        }
        if (duringDelay && status != null && "VIDEO_PLAYING".equals(status.name())) {
            stopAndDismissPlayer(true);
            return;
        }
        refreshVisualState();
    }

    /** Player heartbeat. Only foreground playback is charged. */
    public static void videoTimeChanged(long ignoredVideoPositionMs) {
        if (!isGuardActive()) return;
        YouTubeViewingPolicy.Decision decision;
        boolean announceAudio = false;
        boolean blockedNow = false;
        boolean duringDelay = false;
        synchronized (lock) {
            final ZonedDateTime parisNow = ZonedDateTime.now(PARIS);
            loadStateForToday(parisNow);
            final long now = SystemClock.elapsedRealtime();
            if (delayUntilElapsedMs > now) {
                duringDelay = true;
                playerIsPlaying = false;
                lastPlaybackTickElapsedMs = -1L;
            } else if (playerIsPlaying && appVisible) {
                if (lastPlaybackTickElapsedMs >= 0L) {
                    final long elapsed = Math.min(MAX_TICK_ELAPSED_MS,
                            Math.max(0L, now - lastPlaybackTickElapsedMs));
                    if (elapsed > 0L) {
                        watchedMs += elapsed;
                        saveState(false);
                    }
                }
                lastPlaybackTickElapsedMs = now;
            } else {
                lastPlaybackTickElapsedMs = -1L;
            }
            decision = YouTubeViewingPolicy.evaluate(parisNow, watchedMs);
            if (decision.stage.isBlocked()) {
                blockedNow = true;
                playerIsPlaying = false;
                lastPlaybackTickElapsedMs = -1L;
                delayUntilElapsedMs = 0L;
                pendingVideoId = "";
                pendingPlaylistId = "";
            } else if (!duringDelay && decision.stage == YouTubeViewingPolicy.Stage.AUDIO_ONLY && !audioOnlyAnnounced) {
                audioOnlyAnnounced = true;
                announceAudio = true;
                saveState(false);
            }
        }
        if (duringDelay) {
            stopAndDismissPlayer(true);
            return;
        }
        if (blockedNow) {
            main.removeCallbacks(delayTicker);
            ProductivityUi.update(decision.saturation, 0, false);
            announceBlock(decision.stage);
            stopAndDismissPlayer(false);
            return;
        }
        if (announceAudio) {
            Utils.showSnackbarLong(str("morphe_youtube_productivity_audio_only_active"));
        }
        ProductivityUi.update(decision.saturation, 0, decision.stage == YouTubeViewingPolicy.Stage.AUDIO_ONLY);
    }

    private static void onDelayTick() {
        if (!isGuardActive()) return;
        final long now = SystemClock.elapsedRealtime();
        YouTubeViewingPolicy.Decision decision;
        int remainingSeconds = 0;
        String videoToOpen = "";
        String playlistToOpen = "";
        int blockToRelease = 0;
        synchronized (lock) {
            final ZonedDateTime parisNow = ZonedDateTime.now(PARIS);
            loadStateForToday(parisNow);
            decision = YouTubeViewingPolicy.evaluate(parisNow, watchedMs);
            if (decision.stage.isBlocked()) {
                delayUntilElapsedMs = 0L;
                pendingVideoId = "";
                pendingPlaylistId = "";
                playerIsPlaying = false;
                blockToRelease = inlineBlockId;
                inlineBlockId = 0;
            } else if (delayUntilElapsedMs > 0L) {
                final long remainingMs = delayUntilElapsedMs - now;
                if (remainingMs > 0L) {
                    remainingSeconds = (int) Math.ceil(remainingMs / 1_000.0);
                } else {
                    videoToOpen = pendingVideoId;
                    playlistToOpen = pendingPlaylistId;
                    approvedVideoId = videoToOpen;
                    pendingVideoId = "";
                    pendingPlaylistId = "";
                    delayUntilElapsedMs = 0L;
                    blockToRelease = inlineBlockId;
                    inlineBlockId = 0;
                }
            }
        }
        if (decision.stage.isBlocked()) {
            if (blockToRelease != 0) LoadVideoPatch.releaseInlinePlaybackBlock(blockToRelease);
            ProductivityUi.update(decision.saturation, 0, false);
            announceBlock(decision.stage);
            stopAndDismissPlayer(false);
            return;
        }
        if (remainingSeconds > 0) {
            ProductivityUi.update(decision.saturation, remainingSeconds, false);
            scheduleDelayTick();
            return;
        }
        if (blockToRelease != 0) LoadVideoPatch.releaseInlinePlaybackBlock(blockToRelease);
        ProductivityUi.update(decision.saturation, 0, decision.stage == YouTubeViewingPolicy.Stage.AUDIO_ONLY);
        if (!videoToOpen.isEmpty()) {
            openApprovedVideo(videoToOpen, playlistToOpen);
        }
    }

    private static void openApprovedVideo(String videoId, String playlistId) {
        main.post(() -> {
            try {
                if ((playlistId == null || playlistId.isEmpty())
                        && LoadVideoPatch.deliverVideoIntentInProcess(videoId)) {
                    return;
                }
                final StringBuilder url = new StringBuilder("https://www.youtube.com/watch?v=").append(videoId);
                if (playlistId != null && !playlistId.isEmpty()) {
                    url.append("&list=").append(playlistId);
                }
                LoadVideoPatch.openVideoIntent(url.toString(), false);
            } catch (Exception error) {
                Logger.printException(() -> "Could not open delayed YouTube video", error);
            }
        });
    }

    private static void stopAndDismissPlayer(boolean blockInlineFeed) {
        sendMediaPause();
        synchronized (lock) {
            if (dismissRequested) return;
            dismissRequested = true;
        }
        main.post(() -> {
            synchronized (lock) {
                dismissRequested = false;
            }
            try {
                if (!LoadVideoPatch.isPlayerInterfaceAvailable()) return;
                if (blockInlineFeed) {
                    final int id = LoadVideoPatch.blockInlinePlaybackUntilPlayerOpens();
                    synchronized (lock) {
                        if (delayUntilElapsedMs > 0L) inlineBlockId = id;
                    }
                }
                final LoadVideoPatch.PlayerInterface player = LoadVideoPatch.getPlayerInterface();
                if (player != null) player.patch_dismissPlayer();
            } catch (Exception error) {
                Logger.printException(() -> "Could not close the YouTube player", error);
            }
        });
    }

    private static void sendMediaPause() {
        try {
            final Context context = Utils.getContext();
            if (context == null) return;
            final AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            final long now = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
        } catch (Exception ignored) {
        }
    }

    private static String safePlaylistId() {
        try {
            final String playlistId = VideoInformation.getPlaylistId();
            return playlistId == null ? "" : playlistId;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static void scheduleDelayTick() {
        main.removeCallbacks(delayTicker);
        main.postDelayed(delayTicker, DELAY_TICK_MS);
    }

    private static void refreshVisualState() {
        YouTubeViewingPolicy.Decision decision;
        int remainingSeconds = 0;
        synchronized (lock) {
            final ZonedDateTime parisNow = ZonedDateTime.now(PARIS);
            loadStateForToday(parisNow);
            decision = YouTubeViewingPolicy.evaluate(parisNow, watchedMs);
            if (delayUntilElapsedMs > 0L) {
                final long remainingMs = delayUntilElapsedMs - SystemClock.elapsedRealtime();
                remainingSeconds = remainingMs > 0L ? (int) Math.ceil(remainingMs / 1_000.0) : 0;
            }
        }
        ProductivityUi.update(
                decision.saturation,
                remainingSeconds,
                decision.stage == YouTubeViewingPolicy.Stage.AUDIO_ONLY && remainingSeconds == 0
        );
    }

    private static void announceBlock(YouTubeViewingPolicy.Stage stage) {
        final long now = SystemClock.elapsedRealtime();
        synchronized (lock) {
            if (now - lastBlockSnackbarElapsedMs < SNACKBAR_COOLDOWN_MS) return;
            lastBlockSnackbarElapsedMs = now;
        }
        final String key = stage == YouTubeViewingPolicy.Stage.BLOCKED_OVERNIGHT
                ? "morphe_youtube_productivity_overnight_blocked"
                : "morphe_youtube_productivity_daily_limit_reached";
        Utils.showSnackbarLong(str(key));
    }

    private static void loadStateForToday(ZonedDateTime parisNow) {
        final String today = parisNow.toLocalDate().toString();
        if (today.equals(watchedDay)) return;
        watchedDay = today;
        watchedMs = 0L;
        audioOnlyAnnounced = false;
        approvedVideoId = "";
        pendingVideoId = "";
        pendingPlaylistId = "";
        delayUntilElapsedMs = 0L;
        final SharedPreferences preferences = preferences();
        if (preferences != null && today.equals(preferences.getString(KEY_DAY, ""))) {
            watchedMs = Math.max(0L, preferences.getLong(KEY_WATCHED_MS, 0L));
            audioOnlyAnnounced = preferences.getBoolean(KEY_AUDIO_ANNOUNCED, false);
        } else {
            saveState(true);
        }
    }

    private static void saveState(boolean synchronous) {
        final SharedPreferences preferences = preferences();
        if (preferences == null) return;
        final SharedPreferences.Editor editor = preferences.edit()
                .putString(KEY_DAY, watchedDay)
                .putLong(KEY_WATCHED_MS, watchedMs)
                .putBoolean(KEY_AUDIO_ANNOUNCED, audioOnlyAnnounced);
        if (synchronous) editor.commit();
        else editor.apply();
    }

    private static SharedPreferences preferences() {
        final Context context = Utils.getContext();
        return context == null ? null : context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}

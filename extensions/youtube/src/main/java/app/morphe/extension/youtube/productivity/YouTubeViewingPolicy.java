/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import java.time.DayOfWeek;
import java.time.ZonedDateTime;

/** Pure weekday/weekend viewing policy with gradual desaturation, delays, audio-only and browse-only cutoff. */
final class YouTubeViewingPolicy {
    static final long MINUTE_MS = 60_000L;
    static final int NIGHT_START_HOUR = 23;
    static final int NIGHT_END_HOUR = 7;

    static final long WEEKDAY_DESAT_START_MS = 15L * MINUTE_MS;
    static final long WEEKDAY_AUDIO_ONLY_MS = 30L * MINUTE_MS;
    static final long WEEKDAY_DELAY_STEP_MS = 45L * MINUTE_MS;
    static final long WEEKDAY_DAILY_LIMIT_MS = 60L * MINUTE_MS;

    static final long WEEKEND_DESAT_START_MS = 45L * MINUTE_MS;
    static final long WEEKEND_DESAT_MID_MS = 70L * MINUTE_MS;
    static final long WEEKEND_AUDIO_ONLY_MS = 90L * MINUTE_MS;
    static final long WEEKEND_DAILY_LIMIT_MS = 120L * MINUTE_MS;

    private static final float WEEKEND_MID_SATURATION = 0.45f;

    enum Stage {
        NORMAL,
        AUDIO_ONLY,
        BLOCKED_DAILY_LIMIT,
        BLOCKED_OVERNIGHT;

        boolean isBlocked() {
            return this == BLOCKED_DAILY_LIMIT || this == BLOCKED_OVERNIGHT;
        }
    }

    static final class Decision {
        final Stage stage;
        final float saturation;
        final int interVideoDelaySeconds;
        final boolean weekend;

        Decision(Stage stage, float saturation, int interVideoDelaySeconds, boolean weekend) {
            this.stage = stage;
            this.saturation = Math.max(0f, Math.min(1f, saturation));
            this.interVideoDelaySeconds = Math.max(0, interVideoDelaySeconds);
            this.weekend = weekend;
        }
    }

    private YouTubeViewingPolicy() {
    }

    static Decision evaluate(ZonedDateTime now, long watchedMillis) {
        final long watched = Math.max(0L, watchedMillis);
        final boolean weekend = isWeekend(now.getDayOfWeek());
        final int hour = now.getHour();
        if (hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR) {
            return new Decision(Stage.BLOCKED_OVERNIGHT, 0f, 0, weekend);
        }
        return weekend ? evaluateWeekend(watched) : evaluateWeekday(watched);
    }

    private static Decision evaluateWeekday(long watched) {
        if (watched >= WEEKDAY_DAILY_LIMIT_MS) {
            return new Decision(Stage.BLOCKED_DAILY_LIMIT, 0f, 0, false);
        }
        if (watched >= WEEKDAY_DELAY_STEP_MS) {
            return new Decision(Stage.AUDIO_ONLY, 0f, 30, false);
        }
        if (watched >= WEEKDAY_AUDIO_ONLY_MS) {
            return new Decision(Stage.AUDIO_ONLY, 0f, 15, false);
        }
        if (watched >= WEEKDAY_DESAT_START_MS) {
            final float progress = (float) (watched - WEEKDAY_DESAT_START_MS)
                    / (float) (WEEKDAY_AUDIO_ONLY_MS - WEEKDAY_DESAT_START_MS);
            return new Decision(Stage.NORMAL, 1f - progress, 5, false);
        }
        return new Decision(Stage.NORMAL, 1f, 0, false);
    }

    private static Decision evaluateWeekend(long watched) {
        if (watched >= WEEKEND_DAILY_LIMIT_MS) {
            return new Decision(Stage.BLOCKED_DAILY_LIMIT, 0f, 0, true);
        }
        if (watched >= WEEKEND_AUDIO_ONLY_MS) {
            return new Decision(Stage.AUDIO_ONLY, 0f, 30, true);
        }
        if (watched >= WEEKEND_DESAT_MID_MS) {
            final float progress = (float) (watched - WEEKEND_DESAT_MID_MS)
                    / (float) (WEEKEND_AUDIO_ONLY_MS - WEEKEND_DESAT_MID_MS);
            return new Decision(Stage.NORMAL, WEEKEND_MID_SATURATION * (1f - progress), 15, true);
        }
        if (watched >= WEEKEND_DESAT_START_MS) {
            final float progress = (float) (watched - WEEKEND_DESAT_START_MS)
                    / (float) (WEEKEND_DESAT_MID_MS - WEEKEND_DESAT_START_MS);
            final float saturation = 1f - (1f - WEEKEND_MID_SATURATION) * progress;
            return new Decision(Stage.NORMAL, saturation, 5, true);
        }
        return new Decision(Stage.NORMAL, 1f, 0, true);
    }

    private static boolean isWeekend(DayOfWeek day) {
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
    }
}

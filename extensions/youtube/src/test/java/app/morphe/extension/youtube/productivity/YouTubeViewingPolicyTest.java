/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.Test;

public class YouTubeViewingPolicyTest {
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final ZonedDateTime WEEKDAY = ZonedDateTime.of(2026, 12, 23, 14, 0, 0, 0, PARIS);
    private static final ZonedDateTime WEEKEND = ZonedDateTime.of(2026, 12, 26, 14, 0, 0, 0, PARIS);

    @Test
    public void weekdayComfortZoneHasFullColorAndNoDelay() {
        YouTubeViewingPolicy.Decision decision = YouTubeViewingPolicy.evaluate(WEEKDAY, 10 * YouTubeViewingPolicy.MINUTE_MS);
        assertEquals(YouTubeViewingPolicy.Stage.NORMAL, decision.stage);
        assertEquals(1.0f, decision.saturation, 0.001f);
        assertEquals(0, decision.interVideoDelaySeconds);
        assertFalse(decision.weekend);
    }

    @Test
    public void weekdayDesaturatesLinearlyFrom15To30MinutesWith5sDelay() {
        YouTubeViewingPolicy.Decision start = YouTubeViewingPolicy.evaluate(WEEKDAY, 15 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision mid = YouTubeViewingPolicy.evaluate(WEEKDAY, 22 * YouTubeViewingPolicy.MINUTE_MS + 30_000L);
        assertEquals(YouTubeViewingPolicy.Stage.NORMAL, start.stage);
        assertEquals(1.0f, start.saturation, 0.001f);
        assertEquals(5, start.interVideoDelaySeconds);
        assertEquals(0.5f, mid.saturation, 0.001f);
        assertEquals(5, mid.interVideoDelaySeconds);
    }

    @Test
    public void weekdayEntersAudioOnlyAt30MinutesAndBlocksAt60Minutes() {
        YouTubeViewingPolicy.Decision at30 = YouTubeViewingPolicy.evaluate(WEEKDAY, 30 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at45 = YouTubeViewingPolicy.evaluate(WEEKDAY, 45 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at60 = YouTubeViewingPolicy.evaluate(WEEKDAY, 60 * YouTubeViewingPolicy.MINUTE_MS);

        assertEquals(YouTubeViewingPolicy.Stage.AUDIO_ONLY, at30.stage);
        assertEquals(0.0f, at30.saturation, 0.001f);
        assertEquals(15, at30.interVideoDelaySeconds);

        assertEquals(YouTubeViewingPolicy.Stage.AUDIO_ONLY, at45.stage);
        assertEquals(0.0f, at45.saturation, 0.001f);
        assertEquals(30, at45.interVideoDelaySeconds);

        assertEquals(YouTubeViewingPolicy.Stage.BLOCKED_DAILY_LIMIT, at60.stage);
        assertTrue(at60.stage.isBlocked());
        assertEquals(0.0f, at60.saturation, 0.001f);
    }

    @Test
    public void weekendCurvesMatch45To90DesaturationAudioAt90AndStopAt120() {
        YouTubeViewingPolicy.Decision at30 = YouTubeViewingPolicy.evaluate(WEEKEND, 30 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at45 = YouTubeViewingPolicy.evaluate(WEEKEND, 45 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at70 = YouTubeViewingPolicy.evaluate(WEEKEND, 70 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at80 = YouTubeViewingPolicy.evaluate(WEEKEND, 80 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at90 = YouTubeViewingPolicy.evaluate(WEEKEND, 90 * YouTubeViewingPolicy.MINUTE_MS);
        YouTubeViewingPolicy.Decision at120 = YouTubeViewingPolicy.evaluate(WEEKEND, 120 * YouTubeViewingPolicy.MINUTE_MS);

        assertTrue(at30.weekend);
        assertEquals(YouTubeViewingPolicy.Stage.NORMAL, at30.stage);
        assertEquals(1.0f, at30.saturation, 0.001f);
        assertEquals(0, at30.interVideoDelaySeconds);

        assertEquals(1.0f, at45.saturation, 0.001f);
        assertEquals(5, at45.interVideoDelaySeconds);

        assertEquals(0.45f, at70.saturation, 0.001f);
        assertEquals(15, at70.interVideoDelaySeconds);

        assertEquals(0.225f, at80.saturation, 0.001f);
        assertEquals(15, at80.interVideoDelaySeconds);

        assertEquals(YouTubeViewingPolicy.Stage.AUDIO_ONLY, at90.stage);
        assertEquals(0.0f, at90.saturation, 0.001f);
        assertEquals(30, at90.interVideoDelaySeconds);

        assertEquals(YouTubeViewingPolicy.Stage.BLOCKED_DAILY_LIMIT, at120.stage);
        assertTrue(at120.stage.isBlocked());
    }

    @Test
    public void overnightCutoffBlocksPlaybackBetween23And07() {
        ZonedDateTime late = ZonedDateTime.of(2026, 12, 26, 23, 0, 0, 0, PARIS);
        ZonedDateTime early = ZonedDateTime.of(2026, 12, 27, 6, 59, 0, 0, PARIS);
        ZonedDateTime morning = ZonedDateTime.of(2026, 12, 27, 7, 0, 0, 0, PARIS);

        assertEquals(YouTubeViewingPolicy.Stage.BLOCKED_OVERNIGHT, YouTubeViewingPolicy.evaluate(late, 0L).stage);
        assertEquals(YouTubeViewingPolicy.Stage.BLOCKED_OVERNIGHT, YouTubeViewingPolicy.evaluate(early, 0L).stage);
        assertEquals(YouTubeViewingPolicy.Stage.NORMAL, YouTubeViewingPolicy.evaluate(morning, 0L).stage);
    }
}

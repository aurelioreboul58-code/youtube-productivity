package app.morphe.extension.youtube.productivity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.Test;

public class ShutdownReportParserTest {
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final LocalDate WEEKDAY = LocalDate.of(2026, 12, 2);
    private static final LocalDate WEEKEND = LocalDate.of(2026, 12, 6);

    @Test
    public void awardsTierFromSimpleNumericReport() throws Exception {
        long start = WEEKDAY.atTime(13, 0).atZone(PARIS).toInstant().toEpochMilli();
        ShutdownReportParser.Claim claim = ShutdownReportParser.parseLatestEligible(report(WEEKDAY, start, start + 130L * 60L * 1_000L), WEEKDAY);
        assertEquals(30L * 60L * 1_000L, claim.creditMillis);
        assertEquals(Long.toString(start), claim.periodId);
    }

    @Test
    public void rejectsWeekdayPeriodTouchingMorning() {
        long start = WEEKDAY.atTime(11, 30).atZone(PARIS).toInstant().toEpochMilli();
        assertRejected(report(WEEKDAY, start, start + 75L * 60L * 1_000L), WEEKDAY);
    }

    @Test
    public void rejectsWeekendPeriodTouchingMorning() {
        long start = WEEKEND.atTime(7, 59).atZone(PARIS).toInstant().toEpochMilli();
        assertRejected(report(WEEKEND, start, start + 3L * 60L * 60L * 1_000L), WEEKEND);
    }

    @Test
    public void rejectsReportFromAnotherDay() {
        long start = WEEKDAY.atTime(13, 0).atZone(PARIS).toInstant().toEpochMilli();
        assertRejected(report(WEEKDAY, start, start + 61L * 60L * 1_000L), WEEKEND);
    }

    @Test
    public void rejectsNoCompletePeriodStatus() {
        assertRejected("PHONE_OFF_QUOTA_V1\ndate=2026-12-02\nstatus=no_complete_period\n", WEEKDAY);
    }

    private static String report(LocalDate date, long shutdownMs, long bootMs) {
        return "PHONE_OFF_QUOTA_V1\n"
                + "date=" + date + "\n"
                + "status=ok\n"
                + "shutdown_epoch_ms=" + shutdownMs + "\n"
                + "boot_epoch_ms=" + bootMs + "\n"
                + "duration_ms=" + (bootMs - shutdownMs) + "\n";
    }

    private static void assertRejected(String report, LocalDate today) {
        try {
            ShutdownReportParser.parseLatestEligible(report, today);
            fail("Expected a rejected report");
        } catch (ShutdownReportParser.ReportException expected) {
            // Expected.
        }
    }
}

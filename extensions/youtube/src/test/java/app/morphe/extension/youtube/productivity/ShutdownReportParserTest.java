package app.morphe.extension.youtube.productivity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.time.LocalDate;
import org.junit.Test;

public class ShutdownReportParserTest {
    private static final LocalDate WEEKDAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate WEEKEND = LocalDate.of(2026, 12, 6);

    @Test
    public void awardsTierForLatestEligiblePeriod() throws Exception {
        ShutdownReportParser.Claim claim = ShutdownReportParser.parseLatestEligible(report("2026-12-01",
                "2026-12-01 13:00:00.000", "2026-12-01 15:10:00"), WEEKDAY);
        assertEquals(30L * 60L * 1_000L, claim.creditMillis);
    }

    @Test
    public void onlyUsesTheLastPeriodInTheReport() throws Exception {
        String report = "PERIODES D'EXTINCTION DU TELEPHONE\n"
                + "Date retenue : 2026-12-01\n\n"
                + period(1, "2026-12-01 13:00:00.000", "2026-12-01 17:20:00")
                + period(2, "2026-12-01 17:30:00.000", "2026-12-01 18:31:00");
        ShutdownReportParser.Claim claim = ShutdownReportParser.parseLatestEligible(report, WEEKDAY);
        assertEquals(15L * 60L * 1_000L, claim.creditMillis);
    }

    @Test
    public void weekdayPeriodTouchingMorningIsRejectedEntirely() {
        assertRejected(report("2026-12-01", "2026-12-01 11:30:00.000", "2026-12-01 12:45:00"), WEEKDAY);
    }

    @Test
    public void weekendPeriodBeforeEightIsRejectedEntirely() {
        assertRejected(report("2026-12-06", "2026-12-06 07:59:00.000", "2026-12-06 11:10:00"), WEEKEND);
    }

    @Test
    public void rejectsReportFromAnotherDay() {
        assertRejected(report("2026-11-30", "2026-11-30 13:00:00.000", "2026-11-30 14:01:00"), WEEKDAY);
    }

    private static String report(String date, String start, String end) {
        return "PERIODES D'EXTINCTION DU TELEPHONE\nDate retenue : " + date + "\n\n" + period(1, start, end);
    }

    private static String period(int index, String start, String end) {
        return "Periode " + index + "\n"
                + "Debut de l'extinction : " + start + "\n"
                + "Fin de la periode eteinte : " + end + "\n"
                + "Duree estimee hors tension : 00:00:00.000\n\n";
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

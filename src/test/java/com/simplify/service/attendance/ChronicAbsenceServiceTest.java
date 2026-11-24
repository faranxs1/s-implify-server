package com.simplify.service.attendance;

import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ContactItem;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.FollowUpRule;
import com.simplify.repository.ChronicAbsenceJdbcRepository.QuarterRow;
import com.simplify.repository.ChronicAbsenceJdbcRepository.RateRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChronicAbsenceServiceTest {

    private static RateRow row(String id, String q, double pct) {
        return new RateRow(id, "F", "L", q, 50, null, BigDecimal.valueOf(pct), "NH", "Northview High", "9");
    }

    @Test
    void nextStepPicksHighestSwitchedOnRuleReached() {
        List<FollowUpRule> rules = List.of(
                new FollowUpRule("ContactFamily", BigDecimal.valueOf(5), true),
                new FollowUpRule("CounselorTask", BigDecimal.TEN, true),
                new FollowUpRule("AttendanceMeeting", BigDecimal.valueOf(15), false));
        assertEquals("CounselorTask", ChronicAbsenceService.nextStep(rules, BigDecimal.valueOf(22)));
        assertEquals("ContactFamily", ChronicAbsenceService.nextStep(rules, BigDecimal.valueOf(7)));
        assertNull(ChronicAbsenceService.nextStep(rules, BigDecimal.valueOf(3)));
    }

    @Test
    void yearDataResolvesLatestQuarterAndHistory() {
        var data = new ChronicAbsenceService.YearData(
                List.of(new QuarterRow("Q1", "Quarter 1"), new QuarterRow("Q2", "Quarter 2"), new QuarterRow("Q3", "Quarter 3")),
                List.of(row("1", "Q1", 4), row("1", "Q2", 12), row("2", "Q2", 30)),
                List.of(new ContactItem(1, "1", "Attendance", "Call", null, Instant.now(), null, "A", 1),
                        new ContactItem(2, "2", "SeniorReadiness", "Call", null, Instant.now(), null, "A", 1)));
        assertEquals("Q2", data.resolveQuarter(null));
        assertEquals("Q1", data.previousQuarter("Q2"));
        assertNull(data.previousQuarter("Q1"));
        var hist = data.quarterHistory("1", "Q2");
        assertEquals(2, hist.size());
        assertEquals(0, BigDecimal.valueOf(12).compareTo(hist.get(1).absencePct()));
        // Only attendance contacts count.
        assertTrue(data.attendanceContactsByStudent().containsKey("1"));
        assertFalse(data.attendanceContactsByStudent().containsKey("2"));
    }

    @Test
    void pctRoundsToOneDecimal() {
        assertEquals(new BigDecimal("33.3"), ChronicAbsenceService.pct(1, 3));
    }
}

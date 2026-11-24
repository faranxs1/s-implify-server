package com.simplify.service.acceleratedinstruction;

import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Progress;
import com.simplify.repository.AcceleratedInstructionJdbcRepository.YearDates;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class AcceleratedInstructionServiceTest {

    private static Progress p(String status, double planned, double delivered, double expected) {
        return AcceleratedInstructionService.progress(status, BigDecimal.valueOf(planned), BigDecimal.valueOf(delivered), BigDecimal.valueOf(expected));
    }

    @Test
    void progressComparesHoursWithWhereTheyShouldBe() {
        assertEquals(Progress.Complete, p("Active", 15, 15, 50));
        assertEquals(Progress.Complete, p("Complete", 15, 3, 50));
        assertEquals(Progress.OnTrack, p("Active", 15, 7, 50));   // 46.7% vs 50% expected
        assertEquals(Progress.Behind, p("Active", 15, 4, 50));    // 26.7%
        assertEquals(Progress.AtRisk, p("Active", 15, 2, 50));    // 13.3%
    }

    @Test
    void expectedShareFollowsTheSchoolYear() {
        YearDates y = new YearDates(LocalDate.of(2026, 8, 1), LocalDate.of(2027, 7, 31));
        assertEquals(0, BigDecimal.ZERO.compareTo(AcceleratedInstructionService.expectedPct(y, LocalDate.of(2026, 7, 1))));
        assertEquals(0, BigDecimal.valueOf(100).compareTo(AcceleratedInstructionService.expectedPct(y, LocalDate.of(2027, 6, 15))));
        BigDecimal mid = AcceleratedInstructionService.expectedPct(y, LocalDate.of(2026, 11, 24));
        assertTrue(mid.intValue() > 30 && mid.intValue() < 45, "got " + mid);
        assertNull(AcceleratedInstructionService.expectedPct(null, LocalDate.now()));
    }
}

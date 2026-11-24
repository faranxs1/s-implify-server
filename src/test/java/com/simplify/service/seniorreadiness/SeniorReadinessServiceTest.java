package com.simplify.service.seniorreadiness;

import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Plan;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.ReadinessStatus;
import com.simplify.repository.SeniorReadinessJdbcRepository.IndicatorRow;
import com.simplify.repository.SeniorReadinessJdbcRepository.SeniorRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SeniorReadinessServiceTest {

    private static SeniorRow senior(Boolean met) {
        return new SeniorRow("40177", "A", "B", "HEALTH", BigDecimal.valueOf(22), met, null, null, "NH", "Northview High");
    }

    @Test
    void statusComesFromCcmrAndIndicators() {
        assertEquals(ReadinessStatus.Ready, SeniorReadinessService.toSenior(senior(true), List.of(), null).status());
        var within = SeniorReadinessService.toSenior(senior(false),
                List.of(new IndicatorRow("40177", "TSIA_MATH", "InProgress", BigDecimal.valueOf(942), "8 points below 950")), null);
        assertEquals(ReadinessStatus.WithinReach, within.status());
        assertEquals("TSIA_MATH", within.focusIndicator());
        assertEquals("8 points below 950", within.howClose());
        var needs = SeniorReadinessService.toSenior(senior(null), List.of(),
                new Plan(null, "Counselor A", "IBC", "Book the exam", null, "Open"));
        assertEquals(ReadinessStatus.NeedsPlan, needs.status());
        assertEquals("IBC", needs.focusIndicator());
    }

    @Test
    void indicatorNamesAndStatusesAreMatchedLoosely() {
        assertEquals("TSIA_MATH", SeniorReadinessService.indicatorCode("TSIA2 math"));
        assertEquals("IBC", SeniorReadinessService.indicatorCode("industry-based certification"));
        assertEquals("InProgress", SeniorReadinessService.indicatorStatus("In progress"));
        assertEquals("Met", SeniorReadinessService.indicatorStatus("Y"));
        assertThrows(IllegalArgumentException.class, () -> SeniorReadinessService.indicatorCode("Basket weaving"));
    }
}

package com.simplify.dto.forecast;

import java.util.List;

/** Response shapes for the AI forecast (all percentages are 0–100). */
public final class ForecastDtos {

    private ForecastDtos() {
    }

    /**
     * Everything the forecast page needs for one scope (district or campus).
     * status: "ok", "no-history" (no earlier year to learn from), "no-outcomes" (earlier year has no
     * matching STAAR results yet), "no-data" (nothing uploaded for this year/quarter).
     */
    public record Overview(
            String status,
            String message,
            String yearLabel,
            String trainingYearLabel,
            String asOfQuarter,
            String asOfQuarterName,
            List<String> subjects,
            Totals totals,
            List<TrendPoint> trajectory,
            List<CampusForecast> campuses,
            List<AtRiskStudent> students,
            /** Results per risk level (High / Medium / Watch); the list holds up to 200 of each. */
            java.util.Map<String, Integer> riskCounts,
            Accuracy accuracy,
            AttendanceForecast attendance,
            Double meetPerAttendancePoint) {
    }

    public record Totals(
            int results,
            int students,
            double app,
            double meet,
            double master,
            double meetLow,
            double meetHigh,
            Double nowApp,
            Double nowMeet,
            Double nowMaster,
            Double lastYearApp,
            Double lastYearMeet,
            Double lastYearMaster,
            int atRisk) {
    }

    /** One checkpoint on the Meets+ trajectory; the last point is the STAAR result (projected this year). */
    public record TrendPoint(String label, Double thisYear, Double lastYear, boolean projected) {
    }

    public record CampusForecast(
            String code,
            String name,
            int results,
            Double nowMeet,
            double app,
            double meet,
            double master,
            double meetLow,
            double meetHigh,
            Double lastYearMeet,
            int atRisk,
            String confidence) {
    }

    public record AtRiskStudent(
            String localId,
            String name,
            String campusCode,
            String campusName,
            String grade,
            String subject,
            String risk,
            double pApproaches,
            double pMeets,
            Double firstScore,
            Double latestScore,
            String firstQuarter,
            String latestQuarter,
            Double attendance,
            List<String> reasons,
            String action) {
    }

    /** Backtest on last year: forecast made at the same point in the year vs the STAAR results that followed. */
    public record Accuracy(
            int results,
            double campusMeetMae,
            int campusesWithin3,
            int campuses,
            double levelExact,
            double levelWithinOne,
            double earlyWarningCaught,
            double earlyWarningPrecision,
            double districtMeetForecast,
            double districtMeetActual,
            List<CampusCheck> campusChecks) {
    }

    public record CampusCheck(String name, double forecast, double actual) {
    }

    public record AttendanceForecast(
            Double now,
            Double lastYearSamePoint,
            Double lastYearFinal,
            Double projectedFinal,
            int chronicNow,
            int chronicProjected,
            int students,
            List<AttendancePoint> quarters) {
    }

    public record AttendancePoint(String label, Double thisYear, Double lastYear) {
    }
}

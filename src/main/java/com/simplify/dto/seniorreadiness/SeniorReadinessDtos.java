package com.simplify.dto.seniorreadiness;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Request and response shapes for the Senior readiness page. */
public final class SeniorReadinessDtos {

    private SeniorReadinessDtos() {
    }

    /** CCMR indicator codes and the names shown on screen. */
    public static final Map<String, String> INDICATORS = orderedIndicators();
    public static final List<String> INDICATOR_STATUSES = List.of("Met", "InProgress", "NotStarted");

    private static Map<String, String> orderedIndicators() {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("TSIA_RW", "TSIA2 reading and writing");
        m.put("TSIA_MATH", "TSIA2 math");
        m.put("SAT_ACT", "SAT or ACT");
        m.put("DUAL_CREDIT", "Dual credit");
        m.put("AP_IB", "AP or IB exam");
        m.put("IBC", "Industry-based certification");
        m.put("MILITARY", "Military enlistment");
        m.put("ASSOCIATE", "Associate degree");
        m.put("ONRAMPS", "OnRamps");
        m.put("COLLEGE_PREP", "College prep course");
        m.put("IEP_WORKFORCE", "IEP and workforce readiness");
        m.put("LEVEL_I_II", "Level I or II certificate");
        return java.util.Collections.unmodifiableMap(m);
    }

    /** Ready = met CCMR; WithinReach = working on an indicator; NeedsPlan = nothing started. */
    public enum ReadinessStatus { Ready, WithinReach, NeedsPlan }

    public record Senior(
            String localId,
            String firstName,
            String lastName,
            String campusCode,
            String campusName,
            String academyCode,
            BigDecimal credits,
            String planA,
            String planB,
            ReadinessStatus status,
            /** The indicator to talk about: the met one, else the closest one in progress. */
            String focusIndicator,
            String howClose,
            List<Indicator> indicators,
            Plan plan) {
    }

    public record Indicator(String code, String name, String status, BigDecimal score, String note) {
    }

    public record Plan(Integer counselorUserId, String counselorName, String focusIndicatorCode,
                       String nextStep, LocalDate dueDate, String status) {
    }

    public record Summary(
            String calendarMonth,
            int seniors,
            int ready,
            int withinReach,
            int needsPlan,
            /** Readiness % if every within-reach senior gets there. */
            BigDecimal readyPctIfWithinReachMeet,
            List<IndicatorCount> indicators,
            List<Caseload> counselors) {
    }

    public record IndicatorCount(String code, String name, int met, int inProgress) {
    }

    public record Caseload(Integer counselorUserId, String counselorName, int seniors, int withinReach, int openSteps) {
    }

    public record Staff(Integer userId, String name, String email) {
    }

    public static class PlanRequest {
        @NotNull
        private Integer districtId;
        @NotNull
        private Integer academicYearId;
        @NotBlank
        @Size(max = 50)
        private String localId;
        private Integer counselorUserId;
        @Size(max = 150)
        private String counselorName;
        private String focusIndicatorCode;
        @Size(max = 300)
        private String nextStep;
        private LocalDate dueDate;
        private String status = "Open";

        public Integer getDistrictId() { return districtId; }
        public void setDistrictId(Integer districtId) { this.districtId = districtId; }
        public Integer getAcademicYearId() { return academicYearId; }
        public void setAcademicYearId(Integer academicYearId) { this.academicYearId = academicYearId; }
        public String getLocalId() { return localId; }
        public void setLocalId(String localId) { this.localId = localId; }
        public Integer getCounselorUserId() { return counselorUserId; }
        public void setCounselorUserId(Integer counselorUserId) { this.counselorUserId = counselorUserId; }
        public String getCounselorName() { return counselorName; }
        public void setCounselorName(String counselorName) { this.counselorName = counselorName; }
        public String getFocusIndicatorCode() { return focusIndicatorCode; }
        public void setFocusIndicatorCode(String focusIndicatorCode) { this.focusIndicatorCode = focusIndicatorCode; }
        public String getNextStep() { return nextStep; }
        public void setNextStep(String nextStep) { this.nextStep = nextStep; }
        public LocalDate getDueDate() { return dueDate; }
        public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }

    public static class IndicatorRequest {
        @NotNull
        private Integer districtId;
        @NotNull
        private Integer academicYearId;
        @NotBlank
        @Size(max = 50)
        private String localId;
        @NotBlank
        private String indicatorCode;
        @NotBlank
        private String status;
        private BigDecimal score;
        @Size(max = 200)
        private String note;

        public Integer getDistrictId() { return districtId; }
        public void setDistrictId(Integer districtId) { this.districtId = districtId; }
        public Integer getAcademicYearId() { return academicYearId; }
        public void setAcademicYearId(Integer academicYearId) { this.academicYearId = academicYearId; }
        public String getLocalId() { return localId; }
        public void setLocalId(String localId) { this.localId = localId; }
        public String getIndicatorCode() { return indicatorCode; }
        public void setIndicatorCode(String indicatorCode) { this.indicatorCode = indicatorCode; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public BigDecimal getScore() { return score; }
        public void setScore(BigDecimal score) { this.score = score; }
        public String getNote() { return note; }
        public void setNote(String note) { this.note = note; }
    }

    /** Result of a spreadsheet upload. */
    public record UploadResult(int rowsRead, int saved, int skipped, List<String> problems) {
    }
}

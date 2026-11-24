package com.simplify.dto.acceleratedinstruction;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Request and response shapes for the Accelerated instruction page (HB 1416). */
public final class AcceleratedInstructionDtos {

    private AcceleratedInstructionDtos() {
    }

    /** Complete = planned hours delivered; OnTrack / Behind / AtRisk compare delivered hours with where they should be by now; NoPlan = needs a plan. */
    public enum Progress { Complete, OnTrack, Behind, AtRisk, NoPlan }

    /** One student and subject: who needs accelerated instruction, their plan and the hours delivered. */
    public record StudentPlan(
            Integer planId,
            String localId,
            String firstName,
            String lastName,
            String campusCode,
            String campusName,
            String gradeCode,
            String subjectCode,
            String courseName,
            /** True when last spring's STAAR was "Did not meet" in this subject. */
            boolean neededFromStaar,
            BigDecimal plannedHours,
            BigDecimal deliveredHours,
            String tutorName,
            Integer groupSize,
            BigDecimal startScore,
            BigDecimal currentScore,
            LocalDate lastSessionDate,
            int sessionCount,
            String planStatus,
            Progress progress) {
    }

    public record Summary(
            String quarterCode,
            /** Share of planned hours that should be delivered by today (0–100). */
            BigDecimal expectedPctNow,
            int studentsNeeding,
            List<SubjectCount> needingBySubject,
            int plansInPlace,
            BigDecimal plannedHours,
            BigDecimal deliveredHours,
            BigDecimal deliveredPct,
            BigDecimal averageGain,
            List<ProgressCount> progress,
            List<CampusHours> campuses) {
    }

    public record SubjectCount(String subjectCode, int students) {
    }

    public record ProgressCount(Progress progress, int students) {
    }

    public record CampusHours(String campusCode, String campusName, int students, BigDecimal plannedHours,
                              BigDecimal deliveredHours, BigDecimal deliveredPct) {
    }

    public record Session(Integer sessionId, Integer planId, LocalDate sessionDate, int minutes, Integer groupSize,
                          String tutorName, String notes, String source) {
    }

    public record UploadResult(Integer uploadId, int rowsRead, int inserted, int updated, int skipped, List<String> problems) {
    }

    public static class PlanRequest {
        @NotNull
        private Integer districtId;
        @NotNull
        private Integer academicYearId;
        @NotBlank
        @Size(max = 50)
        private String localId;
        @NotBlank
        @Size(max = 30)
        private String subjectCode;
        @Size(max = 100)
        private String courseName;
        @Size(max = 50)
        private String campusCode;
        @Size(max = 10)
        private String gradeCode;
        @DecimalMin("0.5")
        @DecimalMax("500")
        private BigDecimal plannedHours;
        @Size(max = 150)
        private String tutorName;
        @Min(1)
        @Max(50)
        private Integer groupSize;
        private BigDecimal startScore;
        private BigDecimal currentScore;
        private String planStatus;

        public Integer getDistrictId() { return districtId; }
        public void setDistrictId(Integer districtId) { this.districtId = districtId; }
        public Integer getAcademicYearId() { return academicYearId; }
        public void setAcademicYearId(Integer academicYearId) { this.academicYearId = academicYearId; }
        public String getLocalId() { return localId; }
        public void setLocalId(String localId) { this.localId = localId; }
        public String getSubjectCode() { return subjectCode; }
        public void setSubjectCode(String subjectCode) { this.subjectCode = subjectCode; }
        public String getCourseName() { return courseName; }
        public void setCourseName(String courseName) { this.courseName = courseName; }
        public String getCampusCode() { return campusCode; }
        public void setCampusCode(String campusCode) { this.campusCode = campusCode; }
        public String getGradeCode() { return gradeCode; }
        public void setGradeCode(String gradeCode) { this.gradeCode = gradeCode; }
        public BigDecimal getPlannedHours() { return plannedHours; }
        public void setPlannedHours(BigDecimal plannedHours) { this.plannedHours = plannedHours; }
        public String getTutorName() { return tutorName; }
        public void setTutorName(String tutorName) { this.tutorName = tutorName; }
        public Integer getGroupSize() { return groupSize; }
        public void setGroupSize(Integer groupSize) { this.groupSize = groupSize; }
        public BigDecimal getStartScore() { return startScore; }
        public void setStartScore(BigDecimal startScore) { this.startScore = startScore; }
        public BigDecimal getCurrentScore() { return currentScore; }
        public void setCurrentScore(BigDecimal currentScore) { this.currentScore = currentScore; }
        public String getPlanStatus() { return planStatus; }
        public void setPlanStatus(String planStatus) { this.planStatus = planStatus; }
    }

    public static class SessionRequest {
        @NotNull
        private Integer planId;
        @NotNull
        private LocalDate sessionDate;
        @NotNull
        @Min(1)
        @Max(600)
        private Integer minutes;
        @Min(1)
        @Max(50)
        private Integer groupSize;
        @Size(max = 150)
        private String tutorName;
        @Size(max = 500)
        private String notes;

        public Integer getPlanId() { return planId; }
        public void setPlanId(Integer planId) { this.planId = planId; }
        public LocalDate getSessionDate() { return sessionDate; }
        public void setSessionDate(LocalDate sessionDate) { this.sessionDate = sessionDate; }
        public Integer getMinutes() { return minutes; }
        public void setMinutes(Integer minutes) { this.minutes = minutes; }
        public Integer getGroupSize() { return groupSize; }
        public void setGroupSize(Integer groupSize) { this.groupSize = groupSize; }
        public String getTutorName() { return tutorName; }
        public void setTutorName(String tutorName) { this.tutorName = tutorName; }
        public String getNotes() { return notes; }
        public void setNotes(String notes) { this.notes = notes; }
    }
}

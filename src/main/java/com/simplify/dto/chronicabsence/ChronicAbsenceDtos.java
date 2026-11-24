package com.simplify.dto.chronicabsence;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response shapes for the Chronic absence page. */
public final class ChronicAbsenceDtos {

    private ChronicAbsenceDtos() {
    }

    /** Allowed values, kept in one place so the API and the database agree. */
    public static final List<String> CONTACT_TYPES = List.of("Call", "Text", "Email", "Letter", "Meeting", "HomeVisit");
    public static final List<String> CONTACT_OUTCOMES = List.of("Reached", "LeftMessage", "NoAnswer", "WrongNumber", "MeetingScheduled");
    public static final List<String> CONTACT_REASONS = List.of("Attendance", "AcceleratedInstruction", "SeniorReadiness", "Other");
    public static final List<String> FOLLOW_UP_ACTIONS = List.of("ContactFamily", "CounselorTask", "AttendanceMeeting");

    /** One student at or above the chosen absence level. */
    public record ChronicStudent(
            String localId,
            String firstName,
            String lastName,
            String campusCode,
            String campusName,
            String gradeCode,
            Integer daysMembership,
            Integer daysAbsent,
            BigDecimal absencePct,
            /** Absence % in each quarter of the year so far, oldest first (null where no data). */
            List<QuarterRate> quarters,
            LatestContact lastContact,
            int contactCount,
            /** Highest follow-up step this student has crossed (null when none is switched on). */
            String nextStep) {
    }

    public record QuarterRate(String quarterCode, BigDecimal absencePct) {
    }

    public record LatestContact(String contactType, String outcome, Instant contactedAt, String loggedByName) {
    }

    public record Summary(
            int studentsWithData,
            int chronicCount,
            int severeCount,
            BigDecimal chronicPct,
            int notContactedCount,
            int contactsLast7Days,
            /** Students flagged this quarter who were under the level last quarter. */
            Integer newlyFlaggedCount,
            /** Of students contacted last quarter while flagged, the % whose absence rate went down this quarter. */
            BigDecimal improvedAfterContactPct,
            List<QuarterCount> trend) {
    }

    public record QuarterCount(String quarterCode, String quarterName, int chronicCount, int studentsWithData) {
    }

    public record ContactItem(
            Integer familyContactId,
            String localId,
            String reason,
            String contactType,
            String outcome,
            Instant contactedAt,
            String notes,
            String loggedByName,
            Integer loggedByUserId) {
    }

    public static class ContactRequest {
        @NotNull
        private Integer districtId;
        @NotNull
        private Integer academicYearId;
        @NotBlank
        @Size(max = 50)
        private String localId;
        private String reason = "Attendance";
        @NotBlank
        private String contactType;
        private String outcome;
        /** When the contact happened; defaults to now. */
        private Instant contactedAt;
        @Size(max = 1000)
        private String notes;

        public Integer getDistrictId() { return districtId; }
        public void setDistrictId(Integer districtId) { this.districtId = districtId; }
        public Integer getAcademicYearId() { return academicYearId; }
        public void setAcademicYearId(Integer academicYearId) { this.academicYearId = academicYearId; }
        public String getLocalId() { return localId; }
        public void setLocalId(String localId) { this.localId = localId; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
        public String getContactType() { return contactType; }
        public void setContactType(String contactType) { this.contactType = contactType; }
        public String getOutcome() { return outcome; }
        public void setOutcome(String outcome) { this.outcome = outcome; }
        public Instant getContactedAt() { return contactedAt; }
        public void setContactedAt(Instant contactedAt) { this.contactedAt = contactedAt; }
        public String getNotes() { return notes; }
        public void setNotes(String notes) { this.notes = notes; }
    }

    public record FollowUpRule(String actionCode, BigDecimal absencePct, boolean enabled) {
    }

    public static class FollowUpRulesRequest {
        @NotNull
        private Integer districtId;
        @NotNull
        private List<RuleInput> rules;

        public Integer getDistrictId() { return districtId; }
        public void setDistrictId(Integer districtId) { this.districtId = districtId; }
        public List<RuleInput> getRules() { return rules; }
        public void setRules(List<RuleInput> rules) { this.rules = rules; }
    }

    public static class RuleInput {
        @NotBlank
        private String actionCode;
        @NotNull
        @DecimalMin(value = "0.5")
        @DecimalMax(value = "100")
        private BigDecimal absencePct;
        private boolean enabled = true;

        public String getActionCode() { return actionCode; }
        public void setActionCode(String actionCode) { this.actionCode = actionCode; }
        public BigDecimal getAbsencePct() { return absencePct; }
        public void setAbsencePct(BigDecimal absencePct) { this.absencePct = absencePct; }
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }
}

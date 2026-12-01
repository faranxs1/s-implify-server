package com.simplify.ttess;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Request and response shapes for the T-TESS rubric and the assessments entered in S-implify. */
public final class TtessDtos {

    private TtessDtos() {
    }

    // ---- Rubric ----

    public record Rubric(int districtId, List<Domain> domains, List<RatingOption> options) {
    }

    public record Domain(int domainNumber, String domainName, List<Question> questions) {
    }

    public record Question(int ttessQuestionId, int domainNumber, String questionCode, String questionText,
                           String description, int sortOrder, boolean isActive) {
    }

    public record RatingOption(int points, String label) {
    }

    public record RenameDomainRequest(Integer districtId, String domainName) {
    }

    public record QuestionRequest(Integer districtId, Integer domainNumber, String questionCode, String questionText,
                                  String description, Boolean isActive) {
    }

    public record ReorderRequest(Integer districtId, Integer domainNumber, List<Integer> ttessQuestionIds) {
    }

    public record OptionsRequest(Integer districtId, List<RatingOption> options) {
    }

    // ---- Assessments ----

    public record AssessmentRequest(Integer districtId, Integer academicYearId, String campusCode, Integer teacherId,
                                    String teacherIdExternal, String teacherName, String observationType,
                                    LocalDate observationDate, String evaluatorName, String overallComments,
                                    List<RatingInput> ratings, List<DomainNote> notes) {
    }

    public record RatingInput(Integer ttessQuestionId, Integer points) {
    }

    public record DomainNote(Integer domainNumber, String evidence) {
    }

    public record AssessmentSummary(int ttessAssessmentId, int districtId, Integer academicYearId, String campusCode,
                                    Integer teacherId, String teacherIdExternal, String teacherName,
                                    String observationType, LocalDate observationDate, String evaluatorName,
                                    int ratedCount, Double averagePoints, Double scorePercent, String level,
                                    Instant createdAt, String createdBy) {
    }

    public record AssessmentDetail(AssessmentSummary summary, String overallComments, List<RatingRow> ratings,
                                   List<DomainNote> notes, List<DomainScore> domainScores) {
    }

    public record RatingRow(int domainNumber, String questionCode, String questionText, int points, String label) {
    }

    public record DomainScore(int domainNumber, String domainName, Double averagePoints, int rated) {
    }
}

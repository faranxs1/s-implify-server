package com.simplify.ttess;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Feeds assessments entered with the T-TESS form into dbo.TeacherAssessmentRecords, the table the T-TESS page's
 * cards, charts, cycle progress and teacher list read. Each submitted assessment fills one slot on the teacher's
 * record for that school year and campus:
 * <ul>
 *   <li>Walkthrough → the first empty of Walkthrough 1–3 (the last one is overwritten when all three are used)</li>
 *   <li>Formal or informal observation → the first empty of Observation 1–2 (likewise)</li>
 *   <li>Summative → Summative</li>
 * </ul>
 * The score is the assessment's percentage of the top rating (a 1–5 rating × 20), matching uploaded sheets.
 * The record's average is recalculated the same way uploads calculate it.
 * Records created here belong to a district/year "upload" named {@value #SOURCE_NAME}, so they can be told apart.
 */
@Component
public class TtessRecordSync {

    static final String SOURCE_NAME = "Entered in S-implify (T-TESS form)";
    private static final Logger log = LoggerFactory.getLogger(TtessRecordSync.class);

    private final JdbcTemplate jdbc;

    public TtessRecordSync(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Links every assessment that hasn't been fed into a teacher record yet (e.g. ones saved before this existed). */
    public int syncPending() {
        List<Integer> ids = jdbc.queryForList(
                "SELECT TtessAssessmentId FROM dbo.TtessAssessments WHERE LinkedRecordId IS NULL AND AcademicYearId IS NOT NULL ORDER BY TtessAssessmentId",
                Integer.class);
        int n = 0;
        for (Integer id : ids) {
            try {
                sync(id);
                n++;
            } catch (Exception e) {
                log.warn("Could not link T-TESS assessment {} to a teacher record: {}", id, e.getMessage());
            }
        }
        return n;
    }

    @Transactional
    public void sync(int assessmentId) {
        Map<String, Object> a = jdbc.queryForMap("""
                SELECT DistrictId, AcademicYearId, CampusCode, TeacherId, TeacherIdExternal, TeacherName, ObservationType,
                       ObservationDate, EvaluatorName, ScorePercent, CreatedBy, LinkedRecordId
                FROM dbo.TtessAssessments WHERE TtessAssessmentId = ?
                """, assessmentId);
        if (a.get("LinkedRecordId") != null || a.get("AcademicYearId") == null || a.get("ScorePercent") == null) return;

        int districtId = ((Number) a.get("DistrictId")).intValue();
        int yearId = ((Number) a.get("AcademicYearId")).intValue();
        String campus = (String) a.get("CampusCode");
        String teacherName = (String) a.get("TeacherName");
        String ext = (String) a.get("TeacherIdExternal");
        Integer teacherId = a.get("TeacherId") == null ? null : ((Number) a.get("TeacherId")).intValue();
        if ((ext == null || ext.isBlank()) && teacherId != null) {
            ext = jdbc.query("SELECT TeacherIdExternal FROM dbo.Teachers WHERE TeacherId = ?",
                    rs -> rs.next() ? rs.getString(1) : null, teacherId);
        }
        if (ext == null || ext.isBlank()) ext = "FORM-" + teacherName.replaceAll("[^A-Za-z0-9]", "").toUpperCase();
        ext = cut(ext, 50);

        String[] names = splitName(teacherName);
        String[] evaluator = splitName((String) a.get("EvaluatorName"));
        BigDecimal score = ((BigDecimal) a.get("ScorePercent")).setScale(2, RoundingMode.HALF_UP);
        LocalDate date = ((Date) a.get("ObservationDate")).toLocalDate();
        String type = (String) a.get("ObservationType");
        String user = cut((String) a.get("CreatedBy"), 50);

        // The teacher's record for this year and campus: from an upload or from an earlier form entry.
        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT TOP 1 TeacherAssessmentRecordId, Walkthrough1Score, Walkthrough2Score, Walkthrough3Score,
                       Observation1Score, Observation2Score, SummativeScore
                FROM dbo.TeacherAssessmentRecords
                WHERE DistrictId = ? AND AcademicYearId = ? AND TeacherIdExternal = ?
                  AND ISNULL(CampusCode, '') = ISNULL(?, '')
                ORDER BY UpdatedAt DESC
                """, districtId, yearId, ext, campus);

        int recordId;
        if (existing.isEmpty()) {
            String[] gs = gradeAndSubject(districtId, yearId, ext, campus);
            int uploadId = sourceUpload(districtId, yearId, user);
            jdbc.update("""
                    INSERT INTO dbo.TeacherAssessmentRecords (TeacherAssessmentUploadId, DistrictId, AcademicYearId, EvaluationId,
                        TeacherIdExternal, TeacherFirstName, TeacherLastName, Subjects, Grade, EvaluationDate,
                        AppraiserFirstName, AppraiserLastName, CampusCode, CreatedAt, UpdatedAt, CreatedBy, UpdatedBy)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME(), ?, ?)
                    """, uploadId, districtId, yearId, cut("FORM-" + ext, 50), ext, cut(names[0], 100), cut(names[1], 100),
                    gs[1], gs[0], Date.valueOf(date), cut(evaluator[0], 100), cut(evaluator[1], 100), campus, user, user);
            recordId = jdbc.queryForObject("""
                    SELECT TOP 1 TeacherAssessmentRecordId FROM dbo.TeacherAssessmentRecords
                    WHERE DistrictId = ? AND AcademicYearId = ? AND TeacherIdExternal = ? AND ISNULL(CampusCode, '') = ISNULL(?, '')
                    ORDER BY TeacherAssessmentRecordId DESC
                    """, Integer.class, districtId, yearId, ext, campus);
            existing = jdbc.queryForList("""
                    SELECT TeacherAssessmentRecordId, Walkthrough1Score, Walkthrough2Score, Walkthrough3Score,
                           Observation1Score, Observation2Score, SummativeScore
                    FROM dbo.TeacherAssessmentRecords WHERE TeacherAssessmentRecordId = ?
                    """, recordId);
        }
        Map<String, Object> rec = existing.get(0);
        recordId = ((Number) rec.get("TeacherAssessmentRecordId")).intValue();

        String column = slot(type, rec);
        jdbc.update("UPDATE dbo.TeacherAssessmentRecords SET " + column + " = ?, EvaluationDate = ?, "
                        + "AppraiserFirstName = COALESCE(AppraiserFirstName, ?), AppraiserLastName = COALESCE(AppraiserLastName, ?), "
                        + "UpdatedAt = SYSUTCDATETIME(), UpdatedBy = ? WHERE TeacherAssessmentRecordId = ?",
                score, Date.valueOf(date), cut(evaluator[0], 100), cut(evaluator[1], 100), user, recordId);
        // Same rule as uploads: average of the scores that are present.
        jdbc.update("""
                UPDATE r SET AverageScore = x.avgScore
                FROM dbo.TeacherAssessmentRecords r
                CROSS APPLY (SELECT CAST(ROUND(AVG(v.s), 2) AS DECIMAL(5,2)) AS avgScore FROM (VALUES
                    (r.Walkthrough1Score), (r.Walkthrough2Score), (r.Walkthrough3Score),
                    (r.Observation1Score), (r.Observation2Score), (r.SummativeScore)) v(s) WHERE v.s IS NOT NULL) x
                WHERE r.TeacherAssessmentRecordId = ?
                """, recordId);
        jdbc.update("UPDATE dbo.TtessAssessments SET LinkedRecordId = ?, LinkedSlot = ? WHERE TtessAssessmentId = ?",
                recordId, column, assessmentId);
    }

    /** Column this assessment fills on the teacher's record. */
    private static String slot(String type, Map<String, Object> rec) {
        String[] cols;
        if ("Walkthrough".equals(type)) cols = new String[]{"Walkthrough1Score", "Walkthrough2Score", "Walkthrough3Score"};
        else if ("Summative".equals(type)) cols = new String[]{"SummativeScore"};
        else cols = new String[]{"Observation1Score", "Observation2Score"};
        for (String c : cols) if (rec.get(c) == null) return c;
        return cols[cols.length - 1];
    }

    /** One upload row per district and year that groups the records created from the form. */
    private int sourceUpload(int districtId, int yearId, String user) {
        Integer id = jdbc.query("""
                SELECT TOP 1 TeacherAssessmentUploadId FROM dbo.TeacherAssessmentUploads
                WHERE DistrictId = ? AND AcademicYearId = ? AND FileName = ? ORDER BY TeacherAssessmentUploadId
                """, rs -> rs.next() ? rs.getInt(1) : null, districtId, yearId, SOURCE_NAME);
        if (id != null) return id;
        jdbc.update("""
                INSERT INTO dbo.TeacherAssessmentUploads (DistrictId, AcademicYearId, FileName, UploadedAt, UploadedBy, ScoreMultiplier, Status)
                VALUES (?, ?, ?, SYSUTCDATETIME(), ?, 20, 'Completed')
                """, districtId, yearId, SOURCE_NAME, user);
        return jdbc.queryForObject("""
                SELECT TOP 1 TeacherAssessmentUploadId FROM dbo.TeacherAssessmentUploads
                WHERE DistrictId = ? AND AcademicYearId = ? AND FileName = ? ORDER BY TeacherAssessmentUploadId
                """, Integer.class, districtId, yearId, SOURCE_NAME);
    }

    /** The grade and subject the teacher teaches most this year (from growth records), so grade and subject filters work. */
    private String[] gradeAndSubject(int districtId, int yearId, String ext, String campus) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT TOP 1 GradeCode, SubjectCode FROM dbo.StudentGrowthRecords
                WHERE DistrictId = ? AND AcademicYearId = ? AND TeacherId = ? AND (? IS NULL OR CampusCode = ?)
                GROUP BY GradeCode, SubjectCode ORDER BY COUNT(*) DESC
                """, districtId, yearId, ext, campus, campus);
        if (rows.isEmpty()) return new String[]{null, null};
        return new String[]{cut((String) rows.get(0).get("GradeCode"), 50), cut((String) rows.get(0).get("SubjectCode"), 100)};
    }

    private static String[] splitName(String full) {
        if (full == null || full.isBlank()) return new String[]{null, null};
        String t = full.trim();
        if (t.contains(",")) {
            String[] p = t.split(",", 2);
            return new String[]{p[1].trim(), p[0].trim()};
        }
        int i = t.lastIndexOf(' ');
        return i < 0 ? new String[]{t, null} : new String[]{t.substring(0, i).trim(), t.substring(i + 1).trim()};
    }

    private static String cut(String s, int max) {
        return s == null ? null : (s.length() > max ? s.substring(0, max) : s);
    }
}

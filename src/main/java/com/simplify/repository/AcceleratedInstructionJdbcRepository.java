package com.simplify.repository;

import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Session;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** SQL for Accelerated instruction: who needs it (from STAAR), plans, sessions and uploads. */
@Repository
public class AcceleratedInstructionJdbcRepository {

    /** A student and subject where last spring's STAAR was "Did not meet" (performance level 0 or 1). */
    public record NeedRow(String localId, String subjectCode, String campusCode, String gradeCode,
                          BigDecimal staarScore, BigDecimal benchmarkScore) {
    }

    public record PlanRow(int planId, String localId, String firstName, String lastName, String campusCode, String gradeCode,
                          String subjectCode, String courseName, BigDecimal plannedHours, String tutorName, Integer groupSize,
                          BigDecimal startScore, BigDecimal currentScore, String planStatus,
                          int deliveredMinutes, LocalDate lastSession, int sessions) {
    }

    public record PlanKey(int planId, int districtId, int academicYearId) {
    }

    public record YearDates(LocalDate start, LocalDate end) {
    }

    private final JdbcTemplate jdbc;

    public AcceleratedInstructionJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> latestGrowthQuarter(int districtId, int academicYearId) {
        return jdbc.queryForList("""
                SELECT TOP 1 g.QuarterCode
                FROM dbo.StudentGrowthRecords g
                LEFT JOIN dbo.DistrictQuarters q
                  ON q.DistrictId = g.DistrictId AND q.AcademicYearId = g.AcademicYearId AND q.QuarterCode = g.QuarterCode
                WHERE g.DistrictId = ? AND g.AcademicYearId = ?
                GROUP BY g.QuarterCode
                ORDER BY MAX(q.SortOrder) DESC, MAX(g.UpdatedAt) DESC
                """, String.class, districtId, academicYearId).stream().findFirst();
    }

    public List<NeedRow> needs(int districtId, int academicYearId, String quarterCode) {
        return jdbc.query("""
                SELECT g.LocalId, g.SubjectCode, MAX(g.CampusCode) AS CampusCode, MAX(g.GradeCode) AS GradeCode,
                       MAX(g.STAAR) AS Staar, MAX(g.QuarterScore) AS Benchmark
                FROM dbo.StudentGrowthRecords g
                WHERE g.DistrictId = ? AND g.AcademicYearId = ? AND g.QuarterCode = ? AND g.STAARPerLevel <= 1
                GROUP BY g.LocalId, g.SubjectCode
                """, (rs, i) -> new NeedRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBigDecimal(5), rs.getBigDecimal(6)), districtId, academicYearId, quarterCode);
    }

    public List<PlanRow> plans(int districtId, int academicYearId) {
        return jdbc.query("""
                SELECT p.AcceleratedInstructionPlanId, p.LocalId, COALESCE(p.FirstName, st.FirstName), COALESCE(p.LastName, st.LastName),
                       COALESCE(p.CampusCode, st.CampusCode), COALESCE(p.GradeCode, st.GradeCode),
                       p.SubjectCode, p.CourseName, p.PlannedHours, p.TutorName, p.GroupSize, p.StartScore, p.CurrentScore,
                       p.PlanStatus, ISNULL(x.Minutes, 0) AS Minutes, x.LastSession, ISNULL(x.Sessions, 0) AS Sessions
                FROM dbo.AcceleratedInstructionPlans p
                OUTER APPLY (
                    SELECT SUM(CAST(s.Minutes AS INT)) AS Minutes, MAX(s.SessionDate) AS LastSession, COUNT(*) AS Sessions
                    FROM dbo.AcceleratedInstructionSessions s
                    WHERE s.AcceleratedInstructionPlanId = p.AcceleratedInstructionPlanId AND s.IsDeleted = 0
                ) x
                OUTER APPLY (
                    -- Fills in campus, grade and name from the student record when the plan does not have them.
                    SELECT TOP 1 s.FirstName, s.LastName, c.CampusCode, g.GradeCode
                    FROM dbo.Students s
                    JOIN dbo.Campuses c ON c.CampusId = s.CampusId
                    LEFT JOIN dbo.Grades g ON g.GradeId = s.GradeId
                    WHERE s.LocalId = p.LocalId AND c.DistrictId = p.DistrictId
                    ORDER BY s.IsActive DESC, s.UpdatedAt DESC
                ) st
                WHERE p.DistrictId = ? AND p.AcademicYearId = ? AND p.PlanStatus <> N'Withdrawn'
                """, (rs, i) -> {
            Date last = rs.getDate("LastSession");
            return new PlanRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                    rs.getString(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getString(10),
                    rs.getObject(11) == null ? null : ((Number) rs.getObject(11)).intValue(),
                    rs.getBigDecimal(12), rs.getBigDecimal(13), rs.getString(14),
                    rs.getInt("Minutes"), last == null ? null : last.toLocalDate(), rs.getInt("Sessions"));
        }, districtId, academicYearId);
    }

    public Map<String, String> campusNames(int districtId) {
        Map<String, String> m = new HashMap<>();
        jdbc.query("SELECT CampusCode, CampusName FROM dbo.Campuses WHERE DistrictId = ?",
                rs -> {
                    m.put(rs.getString(1).toUpperCase(), rs.getString(2));
                }, districtId);
        return m;
    }

    public Optional<YearDates> yearDates(int academicYearId) {
        return jdbc.query("SELECT StartDate, EndDate FROM dbo.AcademicYears WHERE AcademicYearId = ?",
                (rs, i) -> new YearDates(rs.getDate(1).toLocalDate(), rs.getDate(2).toLocalDate()), academicYearId).stream().findFirst();
    }

    public Optional<PlanKey> planKey(int planId) {
        return jdbc.query("SELECT AcceleratedInstructionPlanId, DistrictId, AcademicYearId FROM dbo.AcceleratedInstructionPlans WHERE AcceleratedInstructionPlanId = ?",
                (rs, i) -> new PlanKey(rs.getInt(1), rs.getInt(2), rs.getInt(3)), planId).stream().findFirst();
    }

    public Optional<Integer> findPlanId(int districtId, int academicYearId, String localId, String subjectCode) {
        return jdbc.queryForList("""
                SELECT AcceleratedInstructionPlanId FROM dbo.AcceleratedInstructionPlans
                WHERE DistrictId = ? AND AcademicYearId = ? AND LocalId = ? AND SubjectCode = ?
                """, Integer.class, districtId, academicYearId, localId, subjectCode).stream().findFirst();
    }

    /** Creates or updates a plan. Null values leave the stored value unchanged on update. Returns [planId, 1 if inserted]. */
    public int[] upsertPlan(int districtId, int academicYearId, String localId, String subjectCode, String firstName, String lastName,
                            String campusCode, String gradeCode, String courseName, BigDecimal plannedHours, String tutorName,
                            Integer groupSize, BigDecimal startScore, BigDecimal currentScore, String planStatus,
                            String source, Integer uploadId, String user) {
        Optional<Integer> existing = findPlanId(districtId, academicYearId, localId, subjectCode);
        if (existing.isPresent()) {
            jdbc.update("""
                    UPDATE dbo.AcceleratedInstructionPlans SET
                        FirstName = COALESCE(?, FirstName), LastName = COALESCE(?, LastName),
                        CampusCode = COALESCE(?, CampusCode), GradeCode = COALESCE(?, GradeCode),
                        CourseName = COALESCE(?, CourseName), PlannedHours = COALESCE(?, PlannedHours),
                        TutorName = COALESCE(?, TutorName), GroupSize = COALESCE(?, GroupSize),
                        StartScore = COALESCE(?, StartScore), CurrentScore = COALESCE(?, CurrentScore),
                        PlanStatus = COALESCE(?, PlanStatus), UpdatedBy = ?, UpdatedAt = SYSUTCDATETIME()
                    WHERE AcceleratedInstructionPlanId = ?
                    """, firstName, lastName, campusCode, gradeCode, courseName, plannedHours, tutorName, groupSize,
                    startScore, currentScore, planStatus, user, existing.get());
            return new int[]{existing.get(), 0};
        }
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO dbo.AcceleratedInstructionPlans
                        (DistrictId, AcademicYearId, LocalId, FirstName, LastName, CampusCode, GradeCode, SubjectCode, CourseName,
                         PlannedHours, TutorName, GroupSize, StartScore, CurrentScore, PlanStatus, Source,
                         AcceleratedInstructionUploadId, UpdatedBy)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, districtId);
            ps.setInt(2, academicYearId);
            ps.setString(3, localId);
            ps.setString(4, firstName);
            ps.setString(5, lastName);
            ps.setString(6, campusCode);
            ps.setString(7, gradeCode);
            ps.setString(8, subjectCode);
            ps.setString(9, courseName);
            ps.setBigDecimal(10, plannedHours == null ? BigDecimal.valueOf(15) : plannedHours);
            ps.setString(11, tutorName);
            setInt(ps, 12, groupSize);
            ps.setBigDecimal(13, startScore);
            ps.setBigDecimal(14, currentScore);
            ps.setString(15, planStatus == null ? "Active" : planStatus);
            ps.setString(16, source);
            setInt(ps, 17, uploadId);
            ps.setString(18, user);
            return ps;
        }, keys);
        return new int[]{key(keys), 1};
    }

    public List<Session> sessions(int planId) {
        return jdbc.query("""
                SELECT AcceleratedInstructionSessionId, AcceleratedInstructionPlanId, SessionDate, Minutes, GroupSize, TutorName, Notes, Source
                FROM dbo.AcceleratedInstructionSessions
                WHERE AcceleratedInstructionPlanId = ? AND IsDeleted = 0
                ORDER BY SessionDate DESC, AcceleratedInstructionSessionId DESC
                """, (rs, i) -> new Session(rs.getInt(1), rs.getInt(2), rs.getDate(3).toLocalDate(), rs.getInt(4),
                rs.getObject(5) == null ? null : ((Number) rs.getObject(5)).intValue(), rs.getString(6), rs.getString(7), rs.getString(8)),
                planId);
    }

    /** Returns the new session id, or empty when the same uploaded session already exists. */
    public Optional<Integer> insertSession(int planId, LocalDate date, int minutes, Integer groupSize, String tutorName,
                                           String notes, String source, Integer uploadId, Integer userId) {
        if ("Upload".equals(source)) {
            Integer dup = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM dbo.AcceleratedInstructionSessions
                    WHERE AcceleratedInstructionPlanId = ? AND SessionDate = ? AND Minutes = ? AND Source = N'Upload' AND IsDeleted = 0
                    """, Integer.class, planId, Date.valueOf(date), minutes);
            if (dup != null && dup > 0) {
                return Optional.empty();
            }
        }
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO dbo.AcceleratedInstructionSessions
                        (AcceleratedInstructionPlanId, SessionDate, Minutes, GroupSize, TutorName, Notes, Source,
                         AcceleratedInstructionUploadId, LoggedByUserId)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, planId);
            ps.setDate(2, Date.valueOf(date));
            ps.setInt(3, minutes);
            setInt(ps, 4, groupSize);
            ps.setString(5, tutorName);
            ps.setString(6, notes);
            ps.setString(7, source);
            setInt(ps, 8, uploadId);
            setInt(ps, 9, userId);
            return ps;
        }, keys);
        return Optional.of(key(keys));
    }

    public Optional<Integer> sessionPlanId(int sessionId) {
        return jdbc.queryForList("SELECT AcceleratedInstructionPlanId FROM dbo.AcceleratedInstructionSessions WHERE AcceleratedInstructionSessionId = ? AND IsDeleted = 0",
                Integer.class, sessionId).stream().findFirst();
    }

    public void deleteSession(int sessionId) {
        jdbc.update("UPDATE dbo.AcceleratedInstructionSessions SET IsDeleted = 1, UpdatedAt = SYSUTCDATETIME() WHERE AcceleratedInstructionSessionId = ?", sessionId);
    }

    public int createUpload(int districtId, int academicYearId, String type, String fileName, String user) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO dbo.AcceleratedInstructionUploads (DistrictId, AcademicYearId, UploadType, FileName, UploadedBy)
                    VALUES (?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, districtId);
            ps.setInt(2, academicYearId);
            ps.setString(3, type);
            ps.setString(4, fileName);
            ps.setString(5, user);
            return ps;
        }, keys);
        return key(keys);
    }

    public void finishUpload(int uploadId, int inserted, int updated, int skipped, String errors) {
        jdbc.update("""
                UPDATE dbo.AcceleratedInstructionUploads
                SET RowsInserted = ?, RowsUpdated = ?, RowsSkipped = ?, ErrorSummary = ?
                WHERE AcceleratedInstructionUploadId = ?
                """, inserted, updated, skipped, errors, uploadId);
    }

    private static void setInt(PreparedStatement ps, int index, Integer value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static int key(KeyHolder keys) {
        Number k = keys.getKey();
        if (k == null) {
            throw new IllegalStateException("Row was not saved");
        }
        return k.intValue();
    }
}

package com.simplify.repository;

import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Plan;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Staff;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** SQL for Senior readiness: CCMR records, indicator progress, counselor next steps and staff list. */
@Repository
public class SeniorReadinessJdbcRepository {

    public record SeniorRow(String localId, String firstName, String lastName, String academyCode, BigDecimal credits,
                            Boolean ccmrMet, String planA, String planB, String campusCode, String campusName) {
    }

    public record IndicatorRow(String localId, String indicatorCode, String status, BigDecimal score, String note) {
    }

    public record PlanRow(String localId, Plan plan) {
    }

    private final JdbcTemplate jdbc;

    public SeniorReadinessJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The CCMR month that was uploaded or updated most recently. */
    public Optional<String> latestMonth(int districtId, int academicYearId) {
        return jdbc.queryForList("""
                SELECT TOP 1 CalendarMonth FROM dbo.CCMRRecords
                WHERE DistrictId = ? AND AcademicYearId = ?
                GROUP BY CalendarMonth ORDER BY MAX(UpdatedAt) DESC
                """, String.class, districtId, academicYearId).stream().findFirst();
    }

    public List<SeniorRow> seniors(int districtId, int academicYearId, String calendarMonth) {
        return jdbc.query("""
                SELECT r.LocalId, r.FirstName, r.LastName, r.AcademyCode, r.Credits, r.CCMRMET, r.PlanA, r.PlanB,
                       st.CampusCode, st.CampusName
                FROM dbo.CCMRRecords r
                OUTER APPLY (
                    SELECT TOP 1 c.CampusCode, c.CampusName
                    FROM dbo.Students s JOIN dbo.Campuses c ON c.CampusId = s.CampusId
                    WHERE s.LocalId = r.LocalId AND c.DistrictId = r.DistrictId
                    ORDER BY s.IsActive DESC, s.UpdatedAt DESC
                ) st
                WHERE r.DistrictId = ? AND r.AcademicYearId = ? AND r.CalendarMonth = ?
                ORDER BY r.LastName, r.FirstName, r.LocalId
                """, (rs, i) -> new SeniorRow(
                rs.getString("LocalId"), rs.getString("FirstName"), rs.getString("LastName"), rs.getString("AcademyCode"),
                rs.getBigDecimal("Credits"), (Boolean) rs.getObject("CCMRMET"), rs.getString("PlanA"), rs.getString("PlanB"),
                rs.getString("CampusCode"), rs.getString("CampusName")), districtId, academicYearId, calendarMonth);
    }

    public List<IndicatorRow> indicators(int districtId, int academicYearId) {
        return jdbc.query("""
                SELECT LocalId, IndicatorCode, Status, Score, ProgressNote
                FROM dbo.CCMRIndicatorStatus WHERE DistrictId = ? AND AcademicYearId = ?
                """, (rs, i) -> new IndicatorRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5)),
                districtId, academicYearId);
    }

    public List<PlanRow> plans(int districtId, int academicYearId) {
        return jdbc.query("""
                SELECT LocalId, CounselorUserId, CounselorName, FocusIndicatorCode, NextStep, DueDate, Status
                FROM dbo.SeniorReadinessPlans WHERE DistrictId = ? AND AcademicYearId = ?
                """, (rs, i) -> {
            Date due = rs.getDate("DueDate");
            return new PlanRow(rs.getString("LocalId"), new Plan(
                    (Integer) rs.getObject("CounselorUserId"), rs.getString("CounselorName"), rs.getString("FocusIndicatorCode"),
                    rs.getString("NextStep"), due == null ? null : due.toLocalDate(), rs.getString("Status")));
        }, districtId, academicYearId);
    }

    /** Active staff in the district who can be given a senior (everyone except super admins). */
    public List<Staff> staff(int districtId) {
        return jdbc.query("""
                SELECT u.UserId,
                       MAX(COALESCE(NULLIF(LTRIM(RTRIM(u.DisplayName)), N''),
                                    NULLIF(LTRIM(RTRIM(CONCAT(u.FirstName, N' ', u.LastName))), N''), u.Email)) AS Name,
                       MAX(u.Email) AS Email
                FROM dbo.Users u
                JOIN dbo.UserRoleAssignments a ON a.UserId = u.UserId
                JOIN dbo.Roles ro ON ro.RoleId = a.RoleId
                WHERE a.DistrictId = ? AND a.IsActive = 1 AND u.IsActive = 1 AND ro.RoleName <> N'SuperAdmin'
                GROUP BY u.UserId
                ORDER BY Name
                """, (rs, i) -> new Staff(rs.getInt(1), rs.getString(2), rs.getString(3)), districtId);
    }

    public Optional<String> staffName(int districtId, int userId) {
        return staff(districtId).stream().filter(s -> s.userId() == userId).map(Staff::name).findFirst();
    }

    public void upsertIndicator(int districtId, int academicYearId, String localId, String code, String status,
                                BigDecimal score, String note, String source, String user) {
        int n = jdbc.update("""
                UPDATE dbo.CCMRIndicatorStatus
                SET Status = ?, Score = ?, ProgressNote = ?, Source = ?, UpdatedBy = ?, UpdatedAt = SYSUTCDATETIME()
                WHERE DistrictId = ? AND AcademicYearId = ? AND LocalId = ? AND IndicatorCode = ?
                """, status, score, note, source, user, districtId, academicYearId, localId, code);
        if (n == 0) {
            jdbc.update("""
                    INSERT INTO dbo.CCMRIndicatorStatus
                        (DistrictId, AcademicYearId, LocalId, IndicatorCode, Status, Score, ProgressNote, Source, UpdatedBy)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, districtId, academicYearId, localId, code, status, score, note, source, user);
        }
    }

    public void upsertPlan(int districtId, int academicYearId, String localId, Integer counselorUserId, String counselorName,
                           String focus, String nextStep, LocalDate due, String status, String user) {
        Date dueDate = due == null ? null : Date.valueOf(due);
        int n = jdbc.update("""
                UPDATE dbo.SeniorReadinessPlans
                SET CounselorUserId = ?, CounselorName = ?, FocusIndicatorCode = ?, NextStep = ?, DueDate = ?, Status = ?,
                    UpdatedBy = ?, UpdatedAt = SYSUTCDATETIME()
                WHERE DistrictId = ? AND AcademicYearId = ? AND LocalId = ?
                """, counselorUserId, counselorName, focus, nextStep, dueDate, status, user, districtId, academicYearId, localId);
        if (n == 0) {
            jdbc.update("""
                    INSERT INTO dbo.SeniorReadinessPlans
                        (DistrictId, AcademicYearId, LocalId, CounselorUserId, CounselorName, FocusIndicatorCode, NextStep, DueDate, Status, UpdatedBy)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, districtId, academicYearId, localId, counselorUserId, counselorName, focus, nextStep, dueDate, status, user);
        }
    }
}

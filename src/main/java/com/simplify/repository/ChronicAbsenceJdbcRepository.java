package com.simplify.repository;

import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ContactItem;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.FollowUpRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * SQL for the Chronic absence page: attendance rates per student and quarter, family contacts
 * (dbo.FamilyContacts) and follow-up rules (dbo.AttendanceFollowUpRules).
 */
@Repository
public class ChronicAbsenceJdbcRepository {

    /** One student's attendance in one quarter, with the campus and grade they are enrolled in. */
    public record RateRow(
            String localId,
            String firstName,
            String lastName,
            String quarterCode,
            Integer daysMembership,
            Integer daysAbsent,
            BigDecimal absencePct,
            String campusCode,
            String campusName,
            String gradeCode) {
    }

    public record QuarterRow(String quarterCode, String quarterName) {
    }

    // Absence % = days absent / days in membership. Falls back to 100 - PIA when days are missing.
    private static final String RATES_SQL = """
        SELECT r.LocalId, r.FirstName, r.LastName, r.QuarterCode,
               r.TotalDaysMembership, r.TotalDaysAbsent,
               CAST(CASE
                    WHEN r.TotalDaysMembership > 0 AND r.TotalDaysAbsent IS NOT NULL
                        THEN 100.0 * r.TotalDaysAbsent / r.TotalDaysMembership
                    WHEN r.TotalPIA IS NOT NULL THEN 100.0 - r.TotalPIA
               END AS DECIMAL(6,2)) AS AbsencePct,
               c.CampusCode, c.CampusName, g.GradeCode
        FROM dbo.IndividualAttendanceRecords r
        LEFT JOIN dbo.Students s ON s.StudentId = r.StudentId
        LEFT JOIN dbo.Campuses c ON c.CampusId = s.CampusId
        LEFT JOIN dbo.Grades g ON g.GradeId = s.GradeId
        WHERE r.DistrictId = ? AND r.AcademicYearId = ?
        """;

    private static final String QUARTERS_SQL = """
        SELECT QuarterCode, QuarterName
        FROM dbo.DistrictQuarters
        WHERE DistrictId = ? AND AcademicYearId = ? AND IsActive = 1
        ORDER BY SortOrder, StartDate
        """;

    private static final String CONTACT_COLUMNS = """
        FamilyContactId, LocalId, Reason, ContactType, Outcome, ContactedAt, Notes, LoggedByName, LoggedByUserId
        """;

    private final JdbcTemplate jdbc;

    public ChronicAbsenceJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<RateRow> findRates(int districtId, int academicYearId) {
        return jdbc.query(RATES_SQL, (rs, i) -> new RateRow(
                rs.getString("LocalId"),
                rs.getString("FirstName"),
                rs.getString("LastName"),
                rs.getString("QuarterCode"),
                (Integer) rs.getObject("TotalDaysMembership"),
                (Integer) rs.getObject("TotalDaysAbsent"),
                rs.getBigDecimal("AbsencePct"),
                rs.getString("CampusCode"),
                rs.getString("CampusName"),
                rs.getString("GradeCode")), districtId, academicYearId);
    }

    public List<QuarterRow> findQuarters(int districtId, int academicYearId) {
        return jdbc.query(QUARTERS_SQL, (rs, i) -> new QuarterRow(rs.getString(1), rs.getString(2)), districtId, academicYearId);
    }

    // ---------- family contacts ----------

    public List<ContactItem> findContacts(int districtId, int academicYearId, String localId, String reason) {
        StringBuilder sql = new StringBuilder("SELECT ").append(CONTACT_COLUMNS)
                .append(" FROM dbo.FamilyContacts WHERE DistrictId = ? AND AcademicYearId = ? AND IsDeleted = 0");
        List<Object> args = new java.util.ArrayList<>(List.of(districtId, academicYearId));
        if (localId != null) {
            sql.append(" AND LocalId = ?");
            args.add(localId);
        }
        if (reason != null) {
            sql.append(" AND Reason = ?");
            args.add(reason);
        }
        sql.append(" ORDER BY ContactedAt DESC, FamilyContactId DESC");
        return jdbc.query(sql.toString(), ChronicAbsenceJdbcRepository::mapContact, args.toArray());
    }

    public Optional<Integer> findContactDistrict(int familyContactId) {
        List<Integer> list = jdbc.queryForList("SELECT DistrictId FROM dbo.FamilyContacts WHERE FamilyContactId = ? AND IsDeleted = 0",
                Integer.class, familyContactId);
        return list.stream().findFirst();
    }

    public int insertContact(int districtId, int academicYearId, String localId, String reason, String contactType,
                             String outcome, Instant contactedAt, String notes, Integer userId, String userName) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                INSERT INTO dbo.FamilyContacts
                    (DistrictId, AcademicYearId, LocalId, Reason, ContactType, Outcome, ContactedAt, Notes, LoggedByUserId, LoggedByName)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, districtId);
            ps.setInt(2, academicYearId);
            ps.setString(3, localId);
            ps.setString(4, reason);
            ps.setString(5, contactType);
            ps.setString(6, outcome);
            ps.setTimestamp(7, Timestamp.from(contactedAt));
            ps.setString(8, notes);
            if (userId == null) {
                ps.setNull(9, Types.INTEGER);
            } else {
                ps.setInt(9, userId);
            }
            ps.setString(10, userName);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("Contact was not saved");
        }
        return key.intValue();
    }

    /** Soft delete so the history can still be audited in the database. */
    public boolean deleteContact(int familyContactId) {
        return jdbc.update("UPDATE dbo.FamilyContacts SET IsDeleted = 1, UpdatedAt = SYSUTCDATETIME() WHERE FamilyContactId = ? AND IsDeleted = 0",
                familyContactId) > 0;
    }

    private static ContactItem mapContact(ResultSet rs, int i) throws SQLException {
        Timestamp at = rs.getTimestamp("ContactedAt");
        return new ContactItem(
                rs.getInt("FamilyContactId"),
                rs.getString("LocalId"),
                rs.getString("Reason"),
                rs.getString("ContactType"),
                rs.getString("Outcome"),
                at == null ? null : at.toInstant(),
                rs.getString("Notes"),
                rs.getString("LoggedByName"),
                (Integer) rs.getObject("LoggedByUserId"));
    }

    // ---------- follow-up rules ----------

    public List<FollowUpRule> findRules(int districtId) {
        return jdbc.query("SELECT ActionCode, AbsencePct, IsEnabled FROM dbo.AttendanceFollowUpRules WHERE DistrictId = ? ORDER BY AbsencePct",
                (rs, i) -> new FollowUpRule(rs.getString(1), rs.getBigDecimal(2), rs.getBoolean(3)), districtId);
    }

    public void upsertRule(int districtId, String actionCode, BigDecimal absencePct, boolean enabled, String userName) {
        int updated = jdbc.update("""
                UPDATE dbo.AttendanceFollowUpRules
                SET AbsencePct = ?, IsEnabled = ?, UpdatedBy = ?, UpdatedAt = SYSUTCDATETIME()
                WHERE DistrictId = ? AND ActionCode = ?
                """, absencePct, enabled, userName, districtId, actionCode);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO dbo.AttendanceFollowUpRules (DistrictId, ActionCode, AbsencePct, IsEnabled, UpdatedBy)
                    VALUES (?, ?, ?, ?, ?)
                    """, districtId, actionCode, absencePct, enabled, userName);
        }
    }
}

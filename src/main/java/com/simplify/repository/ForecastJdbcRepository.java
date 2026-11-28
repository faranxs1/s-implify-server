package com.simplify.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Read-only SQL for the AI forecast: growth records, students, attendance, cut scores and years. */
@Repository
public class ForecastJdbcRepository {

    public record GrowthRow(String localId, String campusCode, String gradeCode, String subjectCode, String testLang,
                            BigDecimal staar, BigDecimal quarterScore, String quarterCode) {
    }

    public record StudentInfo(String firstName, String lastName, Boolean specialEd, Boolean ecoDis, String emergentBilingual) {
    }

    public record Cut(Integer approach, Integer meet, Integer master) {
    }

    public record Quarter(String code, String name, int sortOrder) {
    }

    private final JdbcTemplate jdbc;

    public ForecastJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The academic year that started just before this one (null when there is none). */
    public Optional<Integer> previousYearId(int academicYearId) {
        return jdbc.queryForList("""
                SELECT TOP 1 p.AcademicYearId FROM dbo.AcademicYears p
                JOIN dbo.AcademicYears c ON c.AcademicYearId = ?
                WHERE p.StartDate < c.StartDate
                ORDER BY p.StartDate DESC
                """, Integer.class, academicYearId).stream().findFirst();
    }

    public String yearLabel(int academicYearId) {
        return jdbc.queryForList("SELECT YearLabel FROM dbo.AcademicYears WHERE AcademicYearId = ?", String.class, academicYearId)
                .stream().findFirst().orElse(String.valueOf(academicYearId));
    }

    /** Active district quarters for the year, in order. */
    public List<Quarter> quarters(int districtId, int academicYearId) {
        return jdbc.query("""
                SELECT QuarterCode, QuarterName, SortOrder FROM dbo.DistrictQuarters
                WHERE DistrictId = ? AND AcademicYearId = ? AND IsActive = 1
                ORDER BY SortOrder
                """, (rs, i) -> new Quarter(rs.getString(1), rs.getString(2), rs.getInt(3)), districtId, academicYearId);
    }

    public List<GrowthRow> growth(int districtId, int academicYearId) {
        return jdbc.query("""
                SELECT LocalId, CampusCode, GradeCode, SubjectCode, TestLang, STAAR, QuarterScore, QuarterCode
                FROM dbo.StudentGrowthRecords
                WHERE DistrictId = ? AND AcademicYearId = ?
                """, (rs, i) -> new GrowthRow(trim(rs.getString(1)), trim(rs.getString(2)), trim(rs.getString(3)),
                upper(rs.getString(4)), rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), trim(rs.getString(8))),
                districtId, academicYearId);
    }

    /** Row count + latest update, used to know when cached forecasts are stale. */
    public String dataVersion(int districtId, int academicYearId) {
        Map<String, Object> m = jdbc.queryForMap("""
                SELECT COUNT(*) n, MAX(UpdatedAt) u FROM dbo.StudentGrowthRecords WHERE DistrictId = ? AND AcademicYearId = ?
                """, districtId, academicYearId);
        Map<String, Object> a = jdbc.queryForMap("""
                SELECT COUNT(*) n, MAX(UpdatedAt) u FROM dbo.IndividualAttendanceRecords WHERE DistrictId = ? AND AcademicYearId = ?
                """, districtId, academicYearId);
        return m.get("n") + "|" + m.get("u") + "|" + a.get("n") + "|" + a.get("u");
    }

    /** Student names and group flags by Local ID (district students). */
    public Map<String, StudentInfo> students(int districtId) {
        Map<String, StudentInfo> out = new HashMap<>();
        jdbc.query("""
                SELECT s.LocalId, s.FirstName, s.LastName, s.SpecialEdIndicator, s.EconomicDisadvantage, s.EmergentBilingual
                FROM dbo.Students s JOIN dbo.Campuses c ON c.CampusId = s.CampusId
                WHERE c.DistrictId = ?
                """, rs -> {
            out.putIfAbsent(trim(rs.getString(1)), new StudentInfo(rs.getString(2), rs.getString(3),
                    (Boolean) rs.getObject(4), (Boolean) rs.getObject(5), rs.getString(6)));
        }, districtId);
        return out;
    }

    /** Days absent / days in membership per student, summed over the given quarters. */
    public Map<String, double[]> attendance(int districtId, int academicYearId, List<String> quarterCodes) {
        Map<String, double[]> out = new HashMap<>();
        if (quarterCodes.isEmpty()) return out;
        String in = String.join(",", quarterCodes.stream().map(q -> "?").toList());
        Object[] args = new Object[2 + quarterCodes.size()];
        args[0] = districtId;
        args[1] = academicYearId;
        for (int i = 0; i < quarterCodes.size(); i++) args[2 + i] = quarterCodes.get(i);
        jdbc.query("SELECT LocalId, SUM(COALESCE(TotalDaysAbsent,0)), SUM(COALESCE(TotalDaysMembership,0)) "
                + "FROM dbo.IndividualAttendanceRecords WHERE DistrictId = ? AND AcademicYearId = ? AND QuarterCode IN (" + in + ") "
                + "GROUP BY LocalId", rs -> {
            out.put(trim(rs.getString(1)), new double[]{rs.getDouble(2), rs.getDouble(3)});
        }, args);
        return out;
    }

    /** "Latest" STAAR cut scores (percent) by SUBJECT|GRADE|LANG from the most recent raw-score upload. */
    public Map<String, Cut> cuts() {
        Map<String, Cut> out = new HashMap<>();
        jdbc.query("""
                SELECT r.SubjectCode, r.GradeCode, r.TestLang, r.ApproachGLLatest, r.MeetGLLatest, r.MasterGLLatest
                FROM dbo.Rawscores r
                WHERE r.RawscoresUploadId = (SELECT MAX(RawscoresUploadId) FROM dbo.Rawscores)
                """, rs -> {
            out.put(cutKey(rs.getString(1), rs.getString(2), rs.getString(3)),
                    new Cut((Integer) toInt(rs.getObject(4)), (Integer) toInt(rs.getObject(5)), (Integer) toInt(rs.getObject(6))));
        });
        return out;
    }

    public Map<String, String> campusNames(int districtId) {
        Map<String, String> out = new HashMap<>();
        jdbc.query("SELECT CampusCode, CampusName FROM dbo.Campuses WHERE DistrictId = ?",
                rs -> { out.put(trim(rs.getString(1)), rs.getString(2)); }, districtId);
        return out;
    }

    public static String cutKey(String subject, String grade, String lang) {
        String l = lang != null && lang.trim().toLowerCase().startsWith("s") ? "SPANISH" : "ENGLISH";
        return upper(subject) + "|" + normGrade(grade) + "|" + l;
    }

    /** "03" → "3", "K" stays. */
    public static String normGrade(String g) {
        if (g == null) return "";
        String t = g.trim().toUpperCase();
        return t.matches("\\d+") ? String.valueOf(Integer.parseInt(t)) : t;
    }

    private static Object toInt(Object o) {
        return o == null ? null : ((Number) o).intValue();
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase();
    }
}

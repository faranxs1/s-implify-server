package com.simplify.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Read-only SQL for student movement: which Local IDs were in a quarter's growth sheet, with campus and grade. */
@Repository
public class StudentMobilityJdbcRepository {

    /** One student in one quarter: the campus and grade on their first row in that sheet. */
    public record Placement(String campusCode, String gradeCode) {
    }

    private final JdbcTemplate jdbc;

    public StudentMobilityJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Latest growth-sheet upload for the quarter, if one exists. */
    public Optional<Integer> latestUploadId(int districtId, int academicYearId, String quarterCode) {
        return jdbc.queryForList("""
                SELECT TOP 1 GrowthSheetUploadId FROM dbo.GrowthSheetUploads
                WHERE DistrictId = ? AND AcademicYearId = ? AND QuarterCode = ?
                ORDER BY GrowthSheetUploadId DESC
                """, Integer.class, districtId, academicYearId, quarterCode).stream().findFirst();
    }

    /** Local ID → placement for every student in one upload (campus and grade from the first row seen). */
    public Map<String, Placement> students(int uploadId) {
        Map<String, Placement> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT LocalId, CampusCode, GradeCode FROM dbo.StudentGrowthRecords
                WHERE GrowthSheetUploadId = ? AND LocalId <> N''
                ORDER BY StudentGrowthRecordId
                """, rs -> {
            String id = rs.getString(1);
            if (id == null || id.isBlank()) return;
            out.putIfAbsent(id.trim(), new Placement(trim(rs.getString(2)), trim(rs.getString(3))));
        }, uploadId);
        return out;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }
}

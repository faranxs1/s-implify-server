package com.simplify.controller;

import com.simplify.dto.ApiResponse;
import com.simplify.dto.mobility.StudentMovementList;
import com.simplify.dto.mobility.StudentQuarterMobilityRequest;
import com.simplify.dto.mobility.StudentQuarterMobilityResponse;
import com.simplify.service.mobility.StudentMobilityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/student-mobility")
@Tag(name = "Student Mobility", description = "Incoming / outgoing / total students vs previous quarter")
public class StudentMobilityController {

    private final StudentMobilityService studentMobilityService;

    public StudentMobilityController(StudentMobilityService studentMobilityService) {
        this.studentMobilityService = studentMobilityService;
    }

    @Operation(
            summary = "Compare students to previous quarter",
            description = """
                    Returns totalStudents (distinct LocalIds in the requested quarter from StudentGrowthRecords),
                    plus incomingStudents / outgoingStudents / retainedStudents / netChange vs the previous
                    district quarter (by DistrictQuarters.SortOrder) in the same academic year.
                    Optional campusCode scopes the comparison to one campus.
                    When the requested quarter is the first (no previous), comparisonAvailable is false and
                    mobility counts are null; totalStudents is still returned.
                    """)
    @PostMapping("/quarter-comparison")
    public ResponseEntity<ApiResponse<StudentQuarterMobilityResponse>> quarterComparison(
            @Valid @RequestBody StudentQuarterMobilityRequest request) {
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    studentMobilityService.compareToPreviousQuarter(request)));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(ApiResponse.error(e.getStatusCode().value(), e.getReason()));
        }
    }

    @Operation(
            summary = "List the students behind the incoming / outgoing counts",
            description = """
                    Same comparison as quarter-comparison, plus the students in each group (Local ID, name,
                    campus, grade, and the other campus for moves within the district). For a year's first
                    quarter it compares with the last uploaded quarter of the previous year and lists new grade 3
                    students, graduates and grade 9–11 students with no tested course separately.
                    """)
    @PostMapping("/quarter-comparison/students")
    public ResponseEntity<ApiResponse<StudentMovementList>> students(
            @Valid @RequestBody StudentQuarterMobilityRequest request) {
        try {
            return ResponseEntity.ok(ApiResponse.success(studentMobilityService.listStudents(request)));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(ApiResponse.error(e.getStatusCode().value(), e.getReason()));
        }
    }
}

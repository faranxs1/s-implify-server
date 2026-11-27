package com.simplify.controller;

import com.simplify.dto.ApiResponse;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.PlanRequest;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Session;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.SessionRequest;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.StudentPlan;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Summary;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.UploadResult;
import com.simplify.service.acceleratedinstruction.AcceleratedInstructionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/accelerated-instruction")
@Tag(name = "Accelerated Instruction", description = "HB 1416 plans, tutoring hours and sessions (spreadsheet upload and in-app logging)")
public class AcceleratedInstructionController {

    private final AcceleratedInstructionService service;

    public AcceleratedInstructionController(AcceleratedInstructionService service) {
        this.service = service;
    }

    @Operation(summary = "Students who need accelerated instruction, with plans and hours",
            description = "Students whose STAAR was 'Did not meet' (performance level 0–1) in the growth data for quarterCode "
                    + "(default: latest quarter), plus every saved plan. progress: Complete, OnTrack, Behind, AtRisk or NoPlan.")
    @GetMapping("/students")
    public ResponseEntity<ApiResponse<List<StudentPlan>>> students(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String quarterCode,
            @RequestParam(required = false) String campusCode,
            @RequestParam(required = false) String subjectCode) {
        return ResponseEntity.ok(ApiResponse.success(service.students(districtId, academicYearId, quarterCode, campusCode, subjectCode)));
    }

    @Operation(summary = "Totals: students needing it, plans in place, hours delivered by campus, progress groups")
    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<Summary>> summary(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String quarterCode,
            @RequestParam(required = false) String campusCode) {
        return ResponseEntity.ok(ApiResponse.success(service.summary(districtId, academicYearId, quarterCode, campusCode)));
    }

    @Operation(summary = "Create or update a plan (one per student per subject per year)")
    @PutMapping("/plans")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> savePlan(@Valid @RequestBody PlanRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Plan saved", Map.of("planId", service.savePlan(request))));
    }

    @Operation(summary = "Sessions for one plan, newest first")
    @GetMapping("/plans/{planId}/sessions")
    public ResponseEntity<ApiResponse<List<Session>>> sessions(@PathVariable Integer planId) {
        return ResponseEntity.ok(ApiResponse.success(service.sessions(planId)));
    }

    @Operation(summary = "Log a tutoring session")
    @PostMapping("/sessions")
    public ResponseEntity<ApiResponse<Session>> logSession(@Valid @RequestBody SessionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(201, "Session logged", service.logSession(request)));
    }

    @Operation(summary = "Remove a session (kept in the database as deleted)")
    @DeleteMapping("/sessions/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteSession(@PathVariable Integer id) {
        service.deleteSession(id);
        return ResponseEntity.ok(ApiResponse.success("Session removed", null));
    }

    @Operation(summary = "Upload plans (.xlsx or .csv)",
            description = "Columns: Local ID, Subject; optional First Name, Last Name, Campus, Grade, Course, Planned Hours (default 15), "
                    + "Tutor, Group Size, Start Score, Current Score, Status (Active / Complete / Withdrawn).")
    @PostMapping(value = "/plans/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<UploadResult>> uploadPlans(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(ApiResponse.success("Upload processed", service.uploadPlans(districtId, academicYearId, file)));
    }

    @Operation(summary = "Upload sessions (.xlsx or .csv)",
            description = "Columns: Local ID, Subject, Date, Minutes; optional Group Size, Tutor, Notes. The student needs a plan for that subject first.")
    @PostMapping(value = "/sessions/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<UploadResult>> uploadSessions(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(ApiResponse.success("Upload processed", service.uploadSessions(districtId, academicYearId, file)));
    }
}

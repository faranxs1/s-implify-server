package com.simplify.controller;

import com.simplify.dto.ApiResponse;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Indicator;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.IndicatorRequest;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Plan;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.PlanRequest;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Senior;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Staff;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Summary;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.UploadResult;
import com.simplify.service.seniorreadiness.SeniorReadinessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/senior-readiness")
@Tag(name = "Senior Readiness", description = "CCMR status per senior, indicator progress and counselor next steps")
public class SeniorReadinessController {

    private final SeniorReadinessService service;

    public SeniorReadinessController(SeniorReadinessService service) {
        this.service = service;
    }

    @Operation(summary = "Seniors with readiness status",
            description = "Seniors come from the CCMR upload (calendarMonth defaults to the most recently updated month). "
                    + "Status: Ready (CCMR met or an indicator met), WithinReach (an indicator in progress), NeedsPlan.")
    @GetMapping("/seniors")
    public ResponseEntity<ApiResponse<List<Senior>>> seniors(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String calendarMonth,
            @RequestParam(required = false) String campusCode) {
        return ResponseEntity.ok(ApiResponse.success(service.seniors(districtId, academicYearId, calendarMonth, campusCode)));
    }

    @Operation(summary = "Readiness totals, indicator counts and counselor caseloads")
    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<Summary>> summary(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String calendarMonth,
            @RequestParam(required = false) String campusCode) {
        return ResponseEntity.ok(ApiResponse.success(service.summary(districtId, academicYearId, calendarMonth, campusCode)));
    }

    @Operation(summary = "Staff who can be given seniors", description = "Active users with a role in the district (not super admins).")
    @GetMapping("/staff")
    public ResponseEntity<ApiResponse<List<Staff>>> staff(@RequestParam Integer districtId) {
        return ResponseEntity.ok(ApiResponse.success(service.staff(districtId)));
    }

    @Operation(summary = "Assign a counselor and next step to a senior (creates or replaces the plan)")
    @PutMapping("/plans")
    public ResponseEntity<ApiResponse<Plan>> savePlan(@Valid @RequestBody PlanRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Plan saved", service.savePlan(request)));
    }

    @Operation(summary = "Set one indicator for one senior", description = "status: Met, InProgress or NotStarted.")
    @PutMapping("/indicators")
    public ResponseEntity<ApiResponse<Indicator>> saveIndicator(@Valid @RequestBody IndicatorRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Indicator saved", service.saveIndicator(request)));
    }

    @Operation(summary = "Upload indicator progress (.xlsx or .csv)",
            description = "Columns: Local ID, Indicator (code or name), Status (Met / In progress / Not started), optional Score and Note.")
    @PostMapping(value = "/indicators/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<UploadResult>> upload(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam("file") MultipartFile file) throws IOException {
        return ResponseEntity.ok(ApiResponse.success("Upload processed", service.uploadIndicators(districtId, academicYearId, file)));
    }
}

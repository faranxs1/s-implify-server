package com.simplify.controller;

import com.simplify.dto.ApiResponse;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ChronicStudent;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ContactItem;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ContactRequest;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.FollowUpRule;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.FollowUpRulesRequest;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.Summary;
import com.simplify.service.attendance.ChronicAbsenceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/chronic-absence")
@Tag(name = "Chronic Absence", description = "Students missing 10%+ of days, family contact log (log only, nothing is sent), follow-up rules")
public class ChronicAbsenceController {

    private final ChronicAbsenceService service;

    public ChronicAbsenceController(ChronicAbsenceService service) {
        this.service = service;
    }

    @Operation(summary = "Students at or above an absence level",
            description = "absencePct defaults to 10. quarterCode defaults to the latest quarter with data. "
                    + "Each student includes absence % per quarter so far, their latest family contact and the next follow-up step.")
    @GetMapping("/students")
    public ResponseEntity<ApiResponse<List<ChronicStudent>>> students(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String quarterCode,
            @RequestParam(required = false) BigDecimal absencePct,
            @RequestParam(required = false) String campusCode) {
        return ResponseEntity.ok(ApiResponse.success(service.students(districtId, academicYearId, quarterCode, validLevel(absencePct), campusCode)));
    }

    @Operation(summary = "Chronic absence totals and trend by quarter")
    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<Summary>> summary(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String quarterCode,
            @RequestParam(required = false) BigDecimal absencePct) {
        return ResponseEntity.ok(ApiResponse.success(service.summary(districtId, academicYearId, quarterCode, validLevel(absencePct))));
    }

    @Operation(summary = "List logged family contacts", description = "Optional localId (one student) and reason (Attendance, AcceleratedInstruction, SeniorReadiness, Other).")
    @GetMapping("/contacts")
    public ResponseEntity<ApiResponse<List<ContactItem>>> contacts(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam(required = false) String localId,
            @RequestParam(required = false) String reason) {
        return ResponseEntity.ok(ApiResponse.success(service.contacts(districtId, academicYearId, localId, reason)));
    }

    @Operation(summary = "Log a family contact",
            description = "Records a call, text, email, letter, meeting or home visit that staff already made. The app does not send anything.")
    @PostMapping("/contacts")
    public ResponseEntity<ApiResponse<ContactItem>> logContact(@Valid @RequestBody ContactRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(201, "Contact logged", service.logContact(request)));
    }

    @Operation(summary = "Remove a logged contact (kept in the database as deleted)")
    @DeleteMapping("/contacts/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteContact(@PathVariable Integer id) {
        service.deleteContact(id);
        return ResponseEntity.ok(ApiResponse.success("Contact removed", null));
    }

    @Operation(summary = "Follow-up rules", description = "Defaults: contact family at 5%, counselor task at 10%, attendance meeting at 15% (off).")
    @GetMapping("/follow-up-rules")
    public ResponseEntity<ApiResponse<List<FollowUpRule>>> rules(@RequestParam Integer districtId) {
        return ResponseEntity.ok(ApiResponse.success(service.rules(districtId)));
    }

    @Operation(summary = "Save follow-up rules")
    @PutMapping("/follow-up-rules")
    public ResponseEntity<ApiResponse<List<FollowUpRule>>> saveRules(@Valid @RequestBody FollowUpRulesRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Follow-up rules saved", service.saveRules(request)));
    }

    private static BigDecimal validLevel(BigDecimal level) {
        if (level != null && (level.signum() <= 0 || level.compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new IllegalArgumentException("absencePct must be between 0 and 100");
        }
        return level;
    }
}

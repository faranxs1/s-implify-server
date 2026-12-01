package com.simplify.ttess;

import com.simplify.dto.ApiResponse;
import com.simplify.service.user.CurrentUserService;
import com.simplify.ttess.TtessDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

@RestController
@Tag(name = "T-TESS", description = "District T-TESS rubric (domains, questions, rating scale) and assessments entered in S-implify")
public class TtessController {

    /** Roles that may change the rubric. */
    private static final Set<String> RUBRIC_EDITORS = Set.of("superadmin", "districtadmin");
    /** Roles that may enter assessments. */
    private static final Set<String> APPRAISERS = Set.of("superadmin", "districtadmin", "principal");

    private final TtessService service;
    private final CurrentUserService currentUser;

    public TtessController(TtessService service, CurrentUserService currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    // ---------- Rubric ----------

    @Operation(summary = "District T-TESS rubric",
            description = "Domains with their questions (active and inactive) and the rating scale. "
                    + "The standard 4-domain, 16-dimension rubric is created the first time a district's rubric is read.")
    @GetMapping("/api/ttess-rubric")
    public ResponseEntity<ApiResponse<Rubric>> rubric(@RequestParam Integer districtId) {
        return run(() -> service.rubric(districtId));
    }

    @Operation(summary = "Rename a domain")
    @PutMapping("/api/ttess-rubric/domains/{domainNumber}")
    public ResponseEntity<ApiResponse<Rubric>> renameDomain(@PathVariable int domainNumber, @RequestBody RenameDomainRequest body) {
        return run(() -> {
            requireRole(RUBRIC_EDITORS, "change the T-TESS rubric");
            return service.renameDomain(domainNumber, body, userName());
        });
    }

    @Operation(summary = "Add a question (dimension)")
    @PostMapping("/api/ttess-rubric/questions")
    public ResponseEntity<ApiResponse<Rubric>> createQuestion(@RequestBody QuestionRequest body) {
        return run(() -> {
            requireRole(RUBRIC_EDITORS, "change the T-TESS rubric");
            return service.createQuestion(body, userName());
        });
    }

    @Operation(summary = "Edit a question: domain, code, wording, guidance, active",
            description = "Saved assessments keep their own copy of each question, so edits only affect new assessments.")
    @PutMapping("/api/ttess-rubric/questions/{id}")
    public ResponseEntity<ApiResponse<Rubric>> updateQuestion(@PathVariable int id, @RequestBody QuestionRequest body) {
        return run(() -> {
            requireRole(RUBRIC_EDITORS, "change the T-TESS rubric");
            return service.updateQuestion(id, body, userName());
        });
    }

    @Operation(summary = "Reorder the questions in one domain")
    @PutMapping("/api/ttess-rubric/questions/reorder")
    public ResponseEntity<ApiResponse<Rubric>> reorder(@RequestBody ReorderRequest body) {
        return run(() -> {
            requireRole(RUBRIC_EDITORS, "change the T-TESS rubric");
            return service.reorder(body, userName());
        });
    }

    @Operation(summary = "Replace the rating scale (points and labels)")
    @PutMapping("/api/ttess-rubric/options")
    public ResponseEntity<ApiResponse<Rubric>> options(@RequestBody OptionsRequest body) {
        return run(() -> {
            requireRole(RUBRIC_EDITORS, "change the T-TESS rubric");
            return service.saveOptions(body, userName());
        });
    }

    // ---------- Assessments ----------

    @Operation(summary = "Submit a T-TESS assessment",
            description = "Formal observations and summatives need every active dimension rated; walkthroughs and informal "
                    + "observations need at least one. The question wording is copied into the assessment.")
    @PostMapping("/api/ttess-assessments")
    public ResponseEntity<ApiResponse<AssessmentDetail>> create(@RequestBody AssessmentRequest body) {
        return run(() -> {
            requireRole(APPRAISERS, "enter T-TESS assessments");
            return service.createAssessment(body, userName());
        });
    }

    @Operation(summary = "Assessments entered in S-implify")
    @GetMapping("/api/ttess-assessments")
    public ResponseEntity<ApiResponse<List<AssessmentSummary>>> list(
            @RequestParam Integer districtId,
            @RequestParam(required = false) Integer academicYearId,
            @RequestParam(required = false) String campusCode,
            @RequestParam(required = false) Integer teacherId) {
        return run(() -> service.listAssessments(districtId, academicYearId, campusCode, teacherId));
    }

    @Operation(summary = "One assessment with every rating, domain averages and evidence")
    @GetMapping("/api/ttess-assessments/{id}")
    public ResponseEntity<ApiResponse<AssessmentDetail>> get(@PathVariable int id) {
        return run(() -> service.assessment(id));
    }

    // ---------- helpers ----------

    private <T> ResponseEntity<ApiResponse<T>> run(Supplier<T> body) {
        try {
            return ResponseEntity.ok(ApiResponse.success(body.get()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(ApiResponse.error(e.getStatusCode().value(), e.getReason()));
        }
    }

    private void requireRole(Set<String> allowed, String action) {
        String role = currentUser.getCurrentActiveRoleName().orElse("").replaceAll("[^A-Za-z]", "").toLowerCase();
        if (!role.isEmpty() && !allowed.contains(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role can't " + action);
        }
    }

    private String userName() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        String n = a == null ? null : a.getName();
        return n == null ? null : (n.length() > 100 ? n.substring(0, 100) : n);
    }
}

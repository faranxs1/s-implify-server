package com.simplify.service.seniorreadiness;

import com.simplify.dto.seniorreadiness.SeniorReadinessDtos;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Caseload;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Indicator;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.IndicatorCount;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.IndicatorRequest;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Plan;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.PlanRequest;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.ReadinessStatus;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Senior;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Staff;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.Summary;
import com.simplify.dto.seniorreadiness.SeniorReadinessDtos.UploadResult;
import com.simplify.repository.SeniorReadinessJdbcRepository;
import com.simplify.repository.SeniorReadinessJdbcRepository.IndicatorRow;
import com.simplify.repository.SeniorReadinessJdbcRepository.PlanRow;
import com.simplify.repository.SeniorReadinessJdbcRepository.SeniorRow;
import com.simplify.service.common.RequestScope;
import com.simplify.service.common.SimpleSheetReader;
import com.simplify.service.common.SimpleSheetReader.SheetRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Senior readiness: which seniors have met College, Career and Military Readiness (CCMR),
 * which are one step away, and the counselor next step for each.
 * Seniors come from the latest CCMR upload; indicator progress and next steps are new tables.
 */
@Service
public class SeniorReadinessService {

    private final SeniorReadinessJdbcRepository repo;
    private final RequestScope scope;

    public SeniorReadinessService(SeniorReadinessJdbcRepository repo, RequestScope scope) {
        this.repo = repo;
        this.scope = scope;
    }

    @Transactional(readOnly = true)
    public List<Senior> seniors(int districtId, int academicYearId, String calendarMonth, String campusCode) {
        scope.requireDistrict(districtId);
        return build(districtId, academicYearId, calendarMonth, campusCode);
    }

    @Transactional(readOnly = true)
    public Summary summary(int districtId, int academicYearId, String calendarMonth, String campusCode) {
        scope.requireDistrict(districtId);
        String month = month(districtId, academicYearId, calendarMonth);
        List<Senior> list = month == null ? List.of() : build(districtId, academicYearId, month, campusCode);
        int ready = 0;
        int within = 0;
        int needs = 0;
        Map<String, int[]> counts = new LinkedHashMap<>();
        SeniorReadinessDtos.INDICATORS.keySet().forEach(k -> counts.put(k, new int[2]));
        Map<String, Caseload> loads = new LinkedHashMap<>();
        for (Senior s : list) {
            switch (s.status()) {
                case Ready -> ready++;
                case WithinReach -> within++;
                default -> needs++;
            }
            for (Indicator i : s.indicators()) {
                int[] c = counts.get(i.code());
                if (c != null) {
                    if ("Met".equals(i.status())) {
                        c[0]++;
                    } else if ("InProgress".equals(i.status())) {
                        c[1]++;
                    }
                }
            }
            Plan p = s.plan();
            if (p != null && (p.counselorUserId() != null || p.counselorName() != null)) {
                String key = p.counselorUserId() != null ? "u" + p.counselorUserId() : "n" + p.counselorName().toLowerCase(Locale.ROOT);
                Caseload old = loads.getOrDefault(key, new Caseload(p.counselorUserId(), p.counselorName(), 0, 0, 0));
                loads.put(key, new Caseload(old.counselorUserId(), old.counselorName(), old.seniors() + 1,
                        old.withinReach() + (s.status() == ReadinessStatus.WithinReach ? 1 : 0),
                        old.openSteps() + ("Open".equals(p.status()) ? 1 : 0)));
            }
        }
        List<IndicatorCount> indicators = new ArrayList<>();
        counts.forEach((code, c) -> indicators.add(new IndicatorCount(code, SeniorReadinessDtos.INDICATORS.get(code), c[0], c[1])));
        BigDecimal ifMet = list.isEmpty() ? null
                : BigDecimal.valueOf((ready + within) * 100.0 / list.size()).setScale(1, RoundingMode.HALF_UP);
        return new Summary(month, list.size(), ready, within, needs, ifMet, indicators,
                loads.values().stream().sorted((a, b) -> Integer.compare(b.seniors(), a.seniors())).toList());
    }

    @Transactional(readOnly = true)
    public List<Staff> staff(int districtId) {
        scope.requireDistrict(districtId);
        return repo.staff(districtId);
    }

    @Transactional
    public Plan savePlan(PlanRequest req) {
        scope.requireDistrict(req.getDistrictId());
        String status = "Done".equalsIgnoreCase(req.getStatus()) ? "Done" : "Open";
        String focus = blank(req.getFocusIndicatorCode()) ? null : indicatorCode(req.getFocusIndicatorCode());
        Integer counselorId = req.getCounselorUserId();
        String counselorName = trim(req.getCounselorName(), 150);
        if (counselorId != null) {
            counselorName = repo.staffName(req.getDistrictId(), counselorId)
                    .orElseThrow(() -> new IllegalArgumentException("Counselor is not a staff member in this district"));
        }
        String nextStep = trim(req.getNextStep(), 300);
        repo.upsertPlan(req.getDistrictId(), req.getAcademicYearId(), req.getLocalId().trim(), counselorId, counselorName,
                focus, nextStep, req.getDueDate(), status, scope.currentUserName());
        return new Plan(counselorId, counselorName, focus, nextStep, req.getDueDate(), status);
    }

    @Transactional
    public Indicator saveIndicator(IndicatorRequest req) {
        scope.requireDistrict(req.getDistrictId());
        String code = indicatorCode(req.getIndicatorCode());
        String status = indicatorStatus(req.getStatus());
        String note = trim(req.getNote(), 200);
        repo.upsertIndicator(req.getDistrictId(), req.getAcademicYearId(), req.getLocalId().trim(), code, status,
                req.getScore(), note, "App", scope.currentUserName());
        return new Indicator(code, SeniorReadinessDtos.INDICATORS.get(code), status, req.getScore(), note);
    }

    /**
     * Spreadsheet columns: Local ID, Indicator (code or name), Status (Met / In progress / Not started),
     * optional Score and Note. One row per student per indicator.
     */
    @Transactional
    public UploadResult uploadIndicators(int districtId, int academicYearId, MultipartFile file) throws IOException {
        scope.requireDistrict(districtId);
        List<SheetRow> rows = SimpleSheetReader.read(file);
        String user = scope.currentUserName();
        int saved = 0;
        List<String> problems = new ArrayList<>();
        for (SheetRow r : rows) {
            try {
                String localId = r.get("Local ID", "Student ID", "LocalId");
                if (localId == null) {
                    throw new IllegalArgumentException("Local ID is missing");
                }
                String code = indicatorCode(r.get("Indicator", "Indicator Code"));
                String status = indicatorStatus(r.get("Status"));
                String scoreText = r.get("Score");
                BigDecimal score = scoreText == null ? null : new BigDecimal(scoreText.replace(",", ""));
                repo.upsertIndicator(districtId, academicYearId, trim(localId, 50), code, status, score,
                        trim(r.get("Note", "Progress", "How close"), 200), "Upload", user);
                saved++;
            } catch (IllegalArgumentException e) {
                if (problems.size() < 50) {
                    problems.add("Row " + r.rowNumber() + ": " + e.getMessage());
                }
            }
        }
        return new UploadResult(rows.size(), saved, rows.size() - saved, problems);
    }

    // ---------- building the list ----------

    private List<Senior> build(int districtId, int academicYearId, String calendarMonth, String campusCode) {
        String month = month(districtId, academicYearId, calendarMonth);
        if (month == null) {
            return List.of();
        }
        Map<String, List<IndicatorRow>> ind = new HashMap<>();
        for (IndicatorRow r : repo.indicators(districtId, academicYearId)) {
            ind.computeIfAbsent(r.localId(), k -> new ArrayList<>()).add(r);
        }
        Map<String, Plan> plans = new HashMap<>();
        for (PlanRow p : repo.plans(districtId, academicYearId)) {
            plans.put(p.localId(), p.plan());
        }
        List<Senior> out = new ArrayList<>();
        for (SeniorRow s : repo.seniors(districtId, academicYearId, month)) {
            if (!blank(campusCode) && !campusCode.equalsIgnoreCase(s.campusCode())) {
                continue;
            }
            out.add(toSenior(s, ind.getOrDefault(s.localId(), List.of()), plans.get(s.localId())));
        }
        return out;
    }

    static Senior toSenior(SeniorRow s, List<IndicatorRow> rows, Plan plan) {
        List<Indicator> indicators = new ArrayList<>();
        for (String code : SeniorReadinessDtos.INDICATORS.keySet()) {
            for (IndicatorRow r : rows) {
                if (code.equals(r.indicatorCode())) {
                    indicators.add(new Indicator(code, SeniorReadinessDtos.INDICATORS.get(code), r.status(), r.score(), r.note()));
                }
            }
        }
        Indicator met = indicators.stream().filter(i -> "Met".equals(i.status())).findFirst().orElse(null);
        Indicator inProgress = indicators.stream().filter(i -> "InProgress".equals(i.status()))
                .filter(i -> plan == null || plan.focusIndicatorCode() == null || plan.focusIndicatorCode().equals(i.code()))
                .findFirst()
                .orElse(indicators.stream().filter(i -> "InProgress".equals(i.status())).findFirst().orElse(null));

        ReadinessStatus status;
        String focus;
        String howClose;
        if (Boolean.TRUE.equals(s.ccmrMet()) || met != null) {
            status = ReadinessStatus.Ready;
            focus = met != null ? met.code() : null;
            howClose = "Met";
        } else if (inProgress != null) {
            status = ReadinessStatus.WithinReach;
            focus = inProgress.code();
            howClose = inProgress.note();
        } else {
            status = ReadinessStatus.NeedsPlan;
            focus = plan != null ? plan.focusIndicatorCode() : null;
            howClose = indicators.isEmpty() ? "No indicator started" : "Not started";
        }
        return new Senior(s.localId(), s.firstName(), s.lastName(), s.campusCode(), s.campusName(), s.academyCode(),
                s.credits(), s.planA(), s.planB(), status, focus, howClose, indicators, plan);
    }

    private String month(int districtId, int academicYearId, String requested) {
        if (!blank(requested)) {
            return requested.trim();
        }
        return repo.latestMonth(districtId, academicYearId).orElse(null);
    }

    /** Accepts a code (TSIA_MATH) or the name shown on screen (TSIA2 math). */
    static String indicatorCode(String value) {
        if (blank(value)) {
            throw new IllegalArgumentException("Indicator is missing");
        }
        String k = SimpleSheetReader.key(value);
        for (Map.Entry<String, String> e : SeniorReadinessDtos.INDICATORS.entrySet()) {
            if (SimpleSheetReader.key(e.getKey()).equals(k) || SimpleSheetReader.key(e.getValue()).equals(k)) {
                return e.getKey();
            }
        }
        throw new IllegalArgumentException("Unknown indicator: " + value);
    }

    static String indicatorStatus(String value) {
        String k = SimpleSheetReader.key(value);
        return switch (k) {
            case "met", "yes", "y", "complete", "done" -> "Met";
            case "inprogress", "progress", "started", "withinreach" -> "InProgress";
            case "notstarted", "no", "n", "" -> "NotStarted";
            default -> throw new IllegalArgumentException("Status must be Met, In progress or Not started");
        };
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String trim(String s, int max) {
        if (blank(s)) {
            return null;
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}

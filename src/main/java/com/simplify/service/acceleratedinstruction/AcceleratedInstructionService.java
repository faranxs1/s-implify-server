package com.simplify.service.acceleratedinstruction;

import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.CampusHours;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.PlanRequest;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Progress;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.ProgressCount;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Session;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.SessionRequest;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.StudentPlan;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.SubjectCount;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.Summary;
import com.simplify.dto.acceleratedinstruction.AcceleratedInstructionDtos.UploadResult;
import com.simplify.repository.AcceleratedInstructionJdbcRepository;
import com.simplify.repository.AcceleratedInstructionJdbcRepository.NeedRow;
import com.simplify.repository.AcceleratedInstructionJdbcRepository.PlanKey;
import com.simplify.repository.AcceleratedInstructionJdbcRepository.PlanRow;
import com.simplify.repository.AcceleratedInstructionJdbcRepository.YearDates;
import com.simplify.service.common.RequestScope;
import com.simplify.service.common.SimpleSheetReader;
import com.simplify.service.common.SimpleSheetReader.SheetRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Accelerated instruction (HB 1416): students who did not pass STAAR in a subject need a plan
 * and a set number of tutoring hours. Plans and sessions come from a spreadsheet upload and from
 * teachers logging sessions in the app.
 */
@Service
public class AcceleratedInstructionService {

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);

    private final AcceleratedInstructionJdbcRepository repo;
    private final RequestScope scope;

    public AcceleratedInstructionService(AcceleratedInstructionJdbcRepository repo, RequestScope scope) {
        this.repo = repo;
        this.scope = scope;
    }

    // ---------- list and summary ----------

    @Transactional(readOnly = true)
    public List<StudentPlan> students(int districtId, int academicYearId, String quarterCode, String campusCode, String subjectCode) {
        scope.requireDistrict(districtId);
        return build(districtId, academicYearId, quarterCode, LocalDate.now()).stream()
                .filter(s -> blank(campusCode) || campusCode.equalsIgnoreCase(s.campusCode()))
                .filter(s -> blank(subjectCode) || subjectCode.equalsIgnoreCase(s.subjectCode()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Summary summary(int districtId, int academicYearId, String quarterCode, String campusCode) {
        scope.requireDistrict(districtId);
        String q = quarter(districtId, academicYearId, quarterCode);
        BigDecimal expected = expectedPct(repo.yearDates(academicYearId).orElse(null), LocalDate.now());
        List<StudentPlan> list = build(districtId, academicYearId, q, LocalDate.now()).stream()
                .filter(s -> blank(campusCode) || campusCode.equalsIgnoreCase(s.campusCode()))
                .toList();

        int needing = 0;
        int withPlan = 0;
        Map<String, Integer> bySubject = new LinkedHashMap<>();
        BigDecimal planned = BigDecimal.ZERO;
        BigDecimal delivered = BigDecimal.ZERO;
        BigDecimal gainTotal = BigDecimal.ZERO;
        int gainCount = 0;
        Map<Progress, Integer> progress = new EnumMap<>(Progress.class);
        Map<String, BigDecimal[]> campus = new LinkedHashMap<>();
        Map<String, String> campusName = new LinkedHashMap<>();
        Map<String, Integer> campusStudents = new LinkedHashMap<>();

        for (StudentPlan s : list) {
            if (s.neededFromStaar()) {
                needing++;
                bySubject.merge(s.subjectCode(), 1, Integer::sum);
            }
            progress.merge(s.progress(), 1, Integer::sum);
            if (s.planId() == null) {
                continue;
            }
            withPlan++;
            planned = planned.add(s.plannedHours());
            delivered = delivered.add(s.deliveredHours());
            if (s.startScore() != null && s.currentScore() != null) {
                gainTotal = gainTotal.add(s.currentScore().subtract(s.startScore()));
                gainCount++;
            }
            String code = s.campusCode() == null ? "—" : s.campusCode();
            BigDecimal[] c = campus.computeIfAbsent(code, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            c[0] = c[0].add(s.plannedHours());
            c[1] = c[1].add(s.deliveredHours());
            campusName.putIfAbsent(code, s.campusName());
            campusStudents.merge(code, 1, Integer::sum);
        }

        List<CampusHours> campuses = new ArrayList<>();
        campus.forEach((code, c) -> campuses.add(new CampusHours(code, campusName.get(code), campusStudents.get(code), c[0], c[1], pct(c[1], c[0]))));
        campuses.sort(Comparator.comparing((CampusHours ch) -> ch.deliveredPct() == null ? BigDecimal.ZERO : ch.deliveredPct()).reversed());

        List<ProgressCount> pc = new ArrayList<>();
        for (Progress p : Progress.values()) {
            pc.add(new ProgressCount(p, progress.getOrDefault(p, 0)));
        }
        List<SubjectCount> subjects = new ArrayList<>();
        bySubject.forEach((k, v) -> subjects.add(new SubjectCount(k, v)));

        return new Summary(q, expected, needing, subjects, withPlan, planned, delivered, pct(delivered, planned),
                gainCount == 0 ? null : gainTotal.divide(BigDecimal.valueOf(gainCount), 1, RoundingMode.HALF_UP),
                pc, campuses);
    }

    // ---------- plans and sessions ----------

    @Transactional
    public Integer savePlan(PlanRequest r) {
        scope.requireDistrict(r.getDistrictId());
        int[] res = repo.upsertPlan(r.getDistrictId(), r.getAcademicYearId(), r.getLocalId().trim(), r.getSubjectCode().trim().toUpperCase(Locale.ROOT),
                null, null, trim(r.getCampusCode(), 50), trim(r.getGradeCode(), 10), trim(r.getCourseName(), 100),
                r.getPlannedHours(), trim(r.getTutorName(), 150), r.getGroupSize(), r.getStartScore(), r.getCurrentScore(),
                planStatus(r.getPlanStatus()), "App", null, scope.currentUserName());
        return res[0];
    }

    @Transactional(readOnly = true)
    public List<Session> sessions(int planId) {
        requirePlan(planId);
        return repo.sessions(planId);
    }

    @Transactional
    public Session logSession(SessionRequest r) {
        requirePlan(r.getPlanId());
        if (r.getSessionDate().isAfter(LocalDate.now().plusDays(1))) {
            throw new IllegalArgumentException("Session date cannot be in the future");
        }
        String tutor = trim(r.getTutorName(), 150);
        String notes = trim(r.getNotes(), 500);
        int id = repo.insertSession(r.getPlanId(), r.getSessionDate(), r.getMinutes(), r.getGroupSize(), tutor, notes,
                "App", null, scope.currentUserId()).orElseThrow();
        return new Session(id, r.getPlanId(), r.getSessionDate(), r.getMinutes(), r.getGroupSize(), tutor, notes, "App");
    }

    @Transactional
    public void deleteSession(int sessionId) {
        int planId = repo.sessionPlanId(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        requirePlan(planId);
        repo.deleteSession(sessionId);
    }

    // ---------- uploads ----------

    /**
     * Plans sheet columns: Local ID, Subject, optional First Name, Last Name, Campus, Grade, Course,
     * Planned Hours (default 15), Tutor, Group Size, Start Score, Current Score, Status.
     */
    @Transactional
    public UploadResult uploadPlans(int districtId, int academicYearId, MultipartFile file) throws IOException {
        scope.requireDistrict(districtId);
        List<SheetRow> rows = SimpleSheetReader.read(file);
        String user = scope.currentUserName();
        int uploadId = repo.createUpload(districtId, academicYearId, "Plans", fileName(file), user);
        int inserted = 0;
        int updated = 0;
        List<String> problems = new ArrayList<>();
        for (SheetRow r : rows) {
            try {
                String localId = required(r.get("Local ID", "Student ID", "LocalId"), "Local ID");
                String subject = required(r.get("Subject", "Subject Code"), "Subject").toUpperCase(Locale.ROOT);
                BigDecimal hours = decimal(r.get("Planned Hours", "Hours", "Required Hours"));
                if (hours != null && (hours.signum() <= 0 || hours.compareTo(BigDecimal.valueOf(500)) > 0)) {
                    throw new IllegalArgumentException("Planned Hours must be between 0 and 500");
                }
                Integer group = integer(r.get("Group Size", "Group"));
                if (group != null && (group < 1 || group > 50)) {
                    throw new IllegalArgumentException("Group Size must be between 1 and 50");
                }
                int[] res = repo.upsertPlan(districtId, academicYearId, trim(localId, 50), trim(subject, 30),
                        trim(r.get("First Name"), 100), trim(r.get("Last Name"), 100), trim(r.get("Campus", "Campus Code"), 50),
                        trim(r.get("Grade", "Grade Code"), 10), trim(r.get("Course", "Course Name"), 100), hours,
                        trim(r.get("Tutor", "Tutor Name", "Teacher"), 150), group, decimal(r.get("Start Score", "Baseline")),
                        decimal(r.get("Current Score", "Benchmark")), planStatus(r.get("Status")), "Upload", uploadId, user);
                if (res[1] == 1) {
                    inserted++;
                } else {
                    updated++;
                }
            } catch (IllegalArgumentException e) {
                addProblem(problems, r, e);
            }
        }
        int skipped = rows.size() - inserted - updated;
        repo.finishUpload(uploadId, inserted, updated, skipped, problems.isEmpty() ? null : String.join("\n", problems));
        return new UploadResult(uploadId, rows.size(), inserted, updated, skipped, problems);
    }

    /**
     * Sessions sheet columns: Local ID, Subject, Date, Minutes, optional Group Size, Tutor, Notes.
     * The student must already have a plan for that subject. The same session uploaded twice is only counted once.
     */
    @Transactional
    public UploadResult uploadSessions(int districtId, int academicYearId, MultipartFile file) throws IOException {
        scope.requireDistrict(districtId);
        List<SheetRow> rows = SimpleSheetReader.read(file);
        String user = scope.currentUserName();
        Integer userId = scope.currentUserId();
        int uploadId = repo.createUpload(districtId, academicYearId, "Sessions", fileName(file), user);
        int inserted = 0;
        int duplicates = 0;
        List<String> problems = new ArrayList<>();
        for (SheetRow r : rows) {
            try {
                String localId = required(r.get("Local ID", "Student ID", "LocalId"), "Local ID");
                String subject = required(r.get("Subject", "Subject Code"), "Subject").toUpperCase(Locale.ROOT);
                LocalDate date = SimpleSheetReader.parseDate(required(r.get("Date", "Session Date"), "Date"));
                Integer minutes = integer(required(r.get("Minutes", "Duration"), "Minutes"));
                if (minutes == null || minutes < 1 || minutes > 600) {
                    throw new IllegalArgumentException("Minutes must be between 1 and 600");
                }
                Integer group = integer(r.get("Group Size", "Group"));
                if (group != null && (group < 1 || group > 50)) {
                    throw new IllegalArgumentException("Group Size must be between 1 and 50");
                }
                int planId = repo.findPlanId(districtId, academicYearId, trim(localId, 50), subject)
                        .orElseThrow(() -> new IllegalArgumentException("No plan for " + localId + " in " + subject + " (upload plans first)"));
                Optional<Integer> id = repo.insertSession(planId, date, minutes, group, trim(r.get("Tutor", "Tutor Name", "Teacher"), 150),
                        trim(r.get("Notes"), 500), "Upload", uploadId, userId);
                if (id.isPresent()) {
                    inserted++;
                } else {
                    duplicates++;
                }
            } catch (IllegalArgumentException e) {
                addProblem(problems, r, e);
            }
        }
        if (duplicates > 0) {
            problems.add(0, duplicates + " session(s) were already uploaded and were not added again");
        }
        int skipped = rows.size() - inserted;
        repo.finishUpload(uploadId, inserted, 0, skipped, problems.isEmpty() ? null : String.join("\n", problems));
        return new UploadResult(uploadId, rows.size(), inserted, 0, skipped, problems);
    }

    // ---------- building the list ----------

    List<StudentPlan> build(int districtId, int academicYearId, String quarterCode, LocalDate today) {
        String q = quarter(districtId, academicYearId, quarterCode);
        BigDecimal expected = expectedPct(repo.yearDates(academicYearId).orElse(null), today);
        Map<String, String> campusNames = repo.campusNames(districtId);
        Map<String, NeedRow> needs = new LinkedHashMap<>();
        if (q != null) {
            for (NeedRow n : repo.needs(districtId, academicYearId, q)) {
                needs.put(key(n.localId(), n.subjectCode()), n);
            }
        }
        List<StudentPlan> out = new ArrayList<>();
        for (PlanRow p : repo.plans(districtId, academicYearId)) {
            NeedRow n = needs.remove(key(p.localId(), p.subjectCode()));
            String campus = p.campusCode() != null ? p.campusCode() : n != null ? n.campusCode() : null;
            BigDecimal deliveredHours = BigDecimal.valueOf(p.deliveredMinutes()).divide(SIXTY, 1, RoundingMode.HALF_UP);
            out.add(new StudentPlan(p.planId(), p.localId(), p.firstName(), p.lastName(), campus,
                    campus == null ? null : campusNames.get(campus.toUpperCase()),
                    p.gradeCode() != null ? p.gradeCode() : n != null ? n.gradeCode() : null,
                    p.subjectCode(), p.courseName(), n != null, p.plannedHours(), deliveredHours, p.tutorName(), p.groupSize(),
                    p.startScore() != null ? p.startScore() : n != null ? n.staarScore() : null,
                    p.currentScore() != null ? p.currentScore() : n != null ? n.benchmarkScore() : null,
                    p.lastSession(), p.sessions(), p.planStatus(),
                    progress(p.planStatus(), p.plannedHours(), deliveredHours, expected)));
        }
        for (NeedRow n : needs.values()) {
            out.add(new StudentPlan(null, n.localId(), null, null, n.campusCode(),
                    n.campusCode() == null ? null : campusNames.get(n.campusCode().toUpperCase()), n.gradeCode(),
                    n.subjectCode(), null, true, null, BigDecimal.ZERO, null, null, n.staarScore(), n.benchmarkScore(),
                    null, 0, null, Progress.NoPlan));
        }
        out.sort(Comparator.comparing(StudentPlan::localId).thenComparing(StudentPlan::subjectCode));
        return out;
    }

    /** Compares delivered hours with where they should be by now. */
    static Progress progress(String planStatus, BigDecimal planned, BigDecimal delivered, BigDecimal expectedPct) {
        if ("Complete".equals(planStatus) || (planned != null && planned.signum() > 0 && delivered.compareTo(planned) >= 0)) {
            return Progress.Complete;
        }
        if (planned == null || planned.signum() <= 0) {
            return Progress.OnTrack;
        }
        BigDecimal done = delivered.multiply(BigDecimal.valueOf(100)).divide(planned, 1, RoundingMode.HALF_UP);
        BigDecimal exp = expectedPct == null ? BigDecimal.ZERO : expectedPct;
        if (done.compareTo(exp.subtract(BigDecimal.TEN)) >= 0) {
            return Progress.OnTrack;
        }
        if (done.compareTo(exp.divide(BigDecimal.valueOf(2), 1, RoundingMode.HALF_UP)) >= 0) {
            return Progress.Behind;
        }
        return Progress.AtRisk;
    }

    /**
     * Share of the instructional year that has passed: from the year's start date to two months
     * before its end date (an August–July year runs instruction through about the end of May).
     */
    static BigDecimal expectedPct(YearDates year, LocalDate today) {
        if (year == null) {
            return null;
        }
        LocalDate end = year.end().minusMonths(2);
        if (!end.isAfter(year.start())) {
            end = year.end();
        }
        long total = ChronoUnit.DAYS.between(year.start(), end);
        long gone = ChronoUnit.DAYS.between(year.start(), today);
        double pct = Math.max(0, Math.min(1, gone / (double) total)) * 100;
        return BigDecimal.valueOf(pct).setScale(0, RoundingMode.HALF_UP);
    }

    private String quarter(int districtId, int academicYearId, String requested) {
        if (!blank(requested)) {
            return requested.trim();
        }
        return repo.latestGrowthQuarter(districtId, academicYearId).orElse(null);
    }

    private void requirePlan(int planId) {
        PlanKey k = repo.planKey(planId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found"));
        scope.requireDistrict(k.districtId());
    }

    private static String planStatus(String s) {
        if (blank(s)) {
            return null;
        }
        return switch (SimpleSheetReader.key(s)) {
            case "active", "open" -> "Active";
            case "complete", "completed", "done" -> "Complete";
            case "withdrawn", "inactive", "exited" -> "Withdrawn";
            default -> throw new IllegalArgumentException("Status must be Active, Complete or Withdrawn");
        };
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        if (whole == null || whole.signum() == 0) {
            return null;
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    private static void addProblem(List<String> problems, SheetRow r, IllegalArgumentException e) {
        if (problems.size() < 50) {
            problems.add("Row " + r.rowNumber() + ": " + e.getMessage());
        }
    }

    private static String fileName(MultipartFile f) {
        String n = f.getOriginalFilename();
        n = n == null || n.isBlank() ? "upload" : n;
        return n.length() > 260 ? n.substring(0, 260) : n;
    }

    private static String key(String localId, String subject) {
        return localId + "|" + subject.toUpperCase(Locale.ROOT);
    }

    private static String required(String v, String name) {
        if (blank(v)) {
            throw new IllegalArgumentException(name + " is missing");
        }
        return v;
    }

    private static BigDecimal decimal(String v) {
        if (blank(v)) {
            return null;
        }
        try {
            return new BigDecimal(v.replace(",", "").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Not a number: " + v);
        }
    }

    private static Integer integer(String v) {
        BigDecimal d = decimal(v);
        return d == null ? null : d.setScale(0, RoundingMode.HALF_UP).intValueExact();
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

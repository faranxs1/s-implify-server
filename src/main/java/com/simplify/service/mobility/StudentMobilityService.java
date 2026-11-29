package com.simplify.service.mobility;

import com.simplify.dto.mobility.StudentMovementList;
import com.simplify.dto.mobility.StudentQuarterMobilityRequest;
import com.simplify.dto.mobility.StudentQuarterMobilityResponse;
import com.simplify.entity.Campus;
import com.simplify.entity.DistrictQuarter;
import com.simplify.repository.AcademicYearRepository;
import com.simplify.repository.CampusRepository;
import com.simplify.repository.DistrictQuarterRepository;
import com.simplify.repository.DistrictRepository;
import com.simplify.repository.ForecastJdbcRepository;
import com.simplify.repository.StudentMobilityJdbcRepository;
import com.simplify.repository.StudentMobilityJdbcRepository.Placement;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Incoming / outgoing students by Local ID, comparing one quarter's growth sheet with the quarter before it.
 * <p>
 * Within a year the previous quarter is the one before it by sort order. For a year's first quarter the
 * comparison is with the last uploaded quarter of the year before. Growth sheets only hold tested students,
 * so year to year three groups are reported on their own and kept out of the counts: new IDs in grade 3
 * (first tested grade), last year's grade 12 (graduated), and last year's grade 9–11 who have no tested
 * course this year (they may still be enrolled).
 */
@Service
public class StudentMobilityService {

    private static final Comparator<StudentMovementList.Student> BY_CAMPUS_GRADE_ID = Comparator
            .comparing((StudentMovementList.Student s) -> Objects.toString(s.campusName(), ""))
            .thenComparing(s -> gradeNumber(s.gradeCode()))
            .thenComparing(StudentMovementList.Student::localId);

    private final DistrictRepository districtRepository;
    private final AcademicYearRepository academicYearRepository;
    private final DistrictQuarterRepository districtQuarterRepository;
    private final CampusRepository campusRepository;
    private final StudentMobilityJdbcRepository mobilityJdbc;
    private final ForecastJdbcRepository lookups;

    public StudentMobilityService(
            DistrictRepository districtRepository,
            AcademicYearRepository academicYearRepository,
            DistrictQuarterRepository districtQuarterRepository,
            CampusRepository campusRepository,
            StudentMobilityJdbcRepository mobilityJdbc,
            ForecastJdbcRepository lookups) {
        this.districtRepository = districtRepository;
        this.academicYearRepository = academicYearRepository;
        this.districtQuarterRepository = districtQuarterRepository;
        this.campusRepository = campusRepository;
        this.mobilityJdbc = mobilityJdbc;
        this.lookups = lookups;
    }

    @Transactional(readOnly = true)
    public StudentQuarterMobilityResponse compareToPreviousQuarter(StudentQuarterMobilityRequest request) {
        return compute(request, false).summary();
    }

    @Transactional(readOnly = true)
    public StudentMovementList listStudents(StudentQuarterMobilityRequest request) {
        return compute(request, true);
    }

    private StudentMovementList compute(StudentQuarterMobilityRequest request, boolean withLists) {
        int districtId = request.getDistrictId();
        int academicYearId = request.getAcademicYearId();
        String quarterRaw = request.getQuarterCode() != null ? request.getQuarterCode().trim() : "";
        String campus = resolveCampus(districtId, request.getCampusCode());

        if (!districtRepository.existsById(districtId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "District not found: " + districtId);
        }
        if (academicYearRepository.findById(academicYearId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Academic year not found: " + academicYearId);
        }
        if (quarterRaw.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "quarterCode is required");
        }
        DistrictQuarter current = districtQuarterRepository
                .findByDistrictIdAndAcademicYearIdAndQuarterCodeIgnoreCase(districtId, academicYearId, quarterRaw)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "District quarter not found for code: " + quarterRaw));

        StudentQuarterMobilityResponse r = new StudentQuarterMobilityResponse();
        r.setDistrictId(districtId);
        r.setAcademicYearId(academicYearId);
        r.setCampusCode(campus);
        r.setCurrentQuarterCode(current.getQuarterCode());
        r.setCurrentQuarterName(current.getQuarterName());

        Map<String, Placement> now = mobilityJdbc.latestUploadId(districtId, academicYearId, current.getQuarterCode())
                .map(mobilityJdbc::students).orElse(Map.of());
        r.setTotalStudents(count(now, campus));

        Previous prev = findPrevious(districtId, academicYearId, current);
        if (prev == null) {
            r.setComparisonAvailable(false);
            return new StudentMovementList(r, List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        }
        r.setComparisonAvailable(true);
        r.setPreviousQuarterCode(prev.quarter().getQuarterCode());
        r.setPreviousQuarterName(prev.quarter().getQuarterName());
        r.setPreviousAcademicYearId(prev.academicYearId());
        r.setPreviousYearLabel(lookups.yearLabel(prev.academicYearId()));
        r.setCrossYear(prev.crossYear());

        Map<String, Placement> before = mobilityJdbc.students(prev.uploadId());
        Map<String, String> campusNames = withLists ? lookups.campusNames(districtId) : Map.of();
        Map<String, ForecastJdbcRepository.StudentInfo> names = withLists ? lookups.students(districtId) : Map.of();

        List<StudentMovementList.Student> incoming = new ArrayList<>();
        List<StudentMovementList.Student> outgoing = new ArrayList<>();
        List<StudentMovementList.Student> moved = new ArrayList<>();
        List<StudentMovementList.Student> grade3 = new ArrayList<>();
        List<StudentMovementList.Student> graduated = new ArrayList<>();
        List<StudentMovementList.Student> noTest = new ArrayList<>();
        long nIn = 0, nOut = 0, nMoved = 0, nG3 = 0, nGrad = 0, nNoTest = 0, retained = 0;

        // Students here now who were not here before.
        for (Map.Entry<String, Placement> e : now.entrySet()) {
            Placement p = e.getValue();
            if (!in(p, campus)) continue;
            Placement old = before.get(e.getKey());
            boolean wasHere = old != null && in(old, campus);
            if (wasHere) {
                retained++;
                if (campus == null && !Objects.equals(old.campusCode(), p.campusCode())) {
                    nMoved++;
                    if (withLists) moved.add(student(e.getKey(), p, old, names, campusNames));
                }
                continue;
            }
            if (prev.crossYear() && old == null && gradeNumber(p.gradeCode()) <= 3) {
                nG3++;
                if (withLists) grade3.add(student(e.getKey(), p, null, names, campusNames));
                continue;
            }
            nIn++;
            if (withLists) incoming.add(student(e.getKey(), p, old, names, campusNames));
        }
        // Students here before who are not here now.
        for (Map.Entry<String, Placement> e : before.entrySet()) {
            Placement p = e.getValue();
            if (!in(p, campus)) continue;
            Placement nowAt = now.get(e.getKey());
            if (nowAt != null && in(nowAt, campus)) continue;
            if (prev.crossYear() && nowAt == null) {
                int g = gradeNumber(p.gradeCode());
                if (g == 12) {
                    nGrad++;
                    if (withLists) graduated.add(student(e.getKey(), p, null, names, campusNames));
                    continue;
                }
                if (g >= 9 && g <= 11) {
                    nNoTest++;
                    if (withLists) noTest.add(student(e.getKey(), p, null, names, campusNames));
                    continue;
                }
            }
            nOut++;
            if (withLists) outgoing.add(student(e.getKey(), p, nowAt, names, campusNames));
        }

        r.setPreviousTotalStudents(count(before, campus));
        r.setIncomingStudents(nIn);
        r.setOutgoingStudents(nOut);
        r.setRetainedStudents(retained);
        r.setNetChange(nIn - nOut);
        r.setChangedCampus(campus == null ? nMoved : null);
        if (prev.crossYear()) {
            r.setStartingTestedGrade(nG3);
            r.setGraduated(nGrad);
            r.setNoLongerTested(nNoTest);
        }
        for (List<StudentMovementList.Student> l : List.of(incoming, outgoing, moved, grade3, graduated, noTest)) {
            l.sort(BY_CAMPUS_GRADE_ID);
        }
        return new StudentMovementList(r, incoming, outgoing, moved, grade3, graduated, noTest);
    }

    private record Previous(DistrictQuarter quarter, int academicYearId, int uploadId, boolean crossYear) {
    }

    /** Quarter before this one in the same year; for a first quarter, the last uploaded quarter of the year before. */
    private Previous findPrevious(int districtId, int academicYearId, DistrictQuarter current) {
        List<DistrictQuarter> quarters = quartersOf(districtId, academicYearId);
        int idx = -1;
        for (int i = 0; i < quarters.size(); i++) {
            DistrictQuarter q = quarters.get(i);
            if (q.getDistrictQuarterId().equals(current.getDistrictQuarterId())
                    || q.getQuarterCode().equalsIgnoreCase(current.getQuarterCode())) {
                idx = i;
                break;
            }
        }
        if (idx > 0) {
            DistrictQuarter q = quarters.get(idx - 1);
            Optional<Integer> up = mobilityJdbc.latestUploadId(districtId, academicYearId, q.getQuarterCode());
            return up.map(id -> new Previous(q, academicYearId, id, false)).orElse(null);
        }
        Optional<Integer> py = lookups.previousYearId(academicYearId);
        if (py.isEmpty()) return null;
        List<DistrictQuarter> last = new ArrayList<>(quartersOf(districtId, py.get()));
        Collections.reverse(last);
        for (DistrictQuarter q : last) {
            Optional<Integer> up = mobilityJdbc.latestUploadId(districtId, py.get(), q.getQuarterCode());
            if (up.isPresent()) return new Previous(q, py.get(), up.get(), true);
        }
        return null;
    }

    private List<DistrictQuarter> quartersOf(int districtId, int academicYearId) {
        List<DistrictQuarter> q = districtQuarterRepository
                .findByDistrictIdAndAcademicYearIdAndIsActiveTrueOrderBySortOrderAscDistrictQuarterIdAsc(districtId, academicYearId);
        return q.isEmpty()
                ? districtQuarterRepository.findByDistrictIdAndAcademicYearIdOrderBySortOrderAscDistrictQuarterIdAsc(districtId, academicYearId)
                : q;
    }

    private String resolveCampus(int districtId, String raw) {
        if (raw == null || raw.isBlank()) return null;
        String code = raw.trim();
        return campusRepository.findByDistrictIdAndCampusCodeIgnoreCase(districtId, code)
                .map(Campus::getCampusCode)
                .map(String::trim)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Campus not found in district: " + code));
    }

    private static boolean in(Placement p, String campus) {
        return campus == null || campus.equalsIgnoreCase(p.campusCode());
    }

    private static long count(Map<String, Placement> m, String campus) {
        return campus == null ? m.size() : m.values().stream().filter(p -> in(p, campus)).count();
    }

    private static StudentMovementList.Student student(String id, Placement p, Placement other,
                                                       Map<String, ForecastJdbcRepository.StudentInfo> names,
                                                       Map<String, String> campusNames) {
        ForecastJdbcRepository.StudentInfo info = names.get(id);
        String name = info == null ? null
                : String.join(" ", Objects.toString(info.firstName(), "").trim(), Objects.toString(info.lastName(), "").trim()).trim();
        String otherCode = other != null && !Objects.equals(other.campusCode(), p.campusCode()) ? other.campusCode() : null;
        return new StudentMovementList.Student(id, name == null || name.isEmpty() ? null : name,
                p.campusCode(), campusNames.getOrDefault(p.campusCode(), p.campusCode()),
                ForecastJdbcRepository.normGrade(p.gradeCode()),
                otherCode, otherCode == null ? null : campusNames.getOrDefault(otherCode, otherCode));
    }

    /** "03" → 3, K → 0, PK/EE → -1, anything else → 99 (sorts last, never treated as grade 3 or 9–12). */
    static int gradeNumber(String g) {
        String t = ForecastJdbcRepository.normGrade(g);
        if (t.matches("\\d+")) return Integer.parseInt(t);
        if (t.equals("K") || t.equals("KG")) return 0;
        if (t.startsWith("P") || t.equals("EE")) return -1;
        return 99;
    }
}

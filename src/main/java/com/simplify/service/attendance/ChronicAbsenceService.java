package com.simplify.service.attendance;

import com.simplify.dto.chronicabsence.ChronicAbsenceDtos;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ChronicStudent;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ContactItem;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.ContactRequest;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.FollowUpRule;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.FollowUpRulesRequest;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.LatestContact;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.QuarterCount;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.QuarterRate;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.RuleInput;
import com.simplify.dto.chronicabsence.ChronicAbsenceDtos.Summary;
import com.simplify.repository.ChronicAbsenceJdbcRepository;
import com.simplify.repository.ChronicAbsenceJdbcRepository.QuarterRow;
import com.simplify.repository.ChronicAbsenceJdbcRepository.RateRow;
import com.simplify.service.common.RequestScope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Chronic absence: students who missed at least a chosen share of days (10% by default),
 * the family contacts staff logged for them, and the follow-up rules.
 * Nothing here sends messages; contacts are only recorded.
 */
@Service
public class ChronicAbsenceService {

    public static final BigDecimal DEFAULT_LEVEL = BigDecimal.TEN;
    public static final BigDecimal SEVERE_LEVEL = BigDecimal.valueOf(20);

    /** Default follow-up rules for districts that have not saved their own. */
    static final List<FollowUpRule> DEFAULT_RULES = List.of(
            new FollowUpRule("ContactFamily", BigDecimal.valueOf(5), true),
            new FollowUpRule("CounselorTask", BigDecimal.TEN, true),
            new FollowUpRule("AttendanceMeeting", BigDecimal.valueOf(15), false));

    private final ChronicAbsenceJdbcRepository repo;
    private final RequestScope scope;

    public ChronicAbsenceService(ChronicAbsenceJdbcRepository repo, RequestScope scope) {
        this.repo = repo;
        this.scope = scope;
    }

    // ---------- students and summary ----------

    @Transactional(readOnly = true)
    public List<ChronicStudent> students(int districtId, int academicYearId, String quarterCode, BigDecimal level, String campusCode) {
        scope.requireDistrict(districtId);
        YearData data = load(districtId, academicYearId);
        String q = data.resolveQuarter(quarterCode);
        BigDecimal threshold = level == null ? DEFAULT_LEVEL : level;
        List<FollowUpRule> rules = rules(districtId);
        Map<String, List<ContactItem>> contacts = data.attendanceContactsByStudent();

        List<ChronicStudent> out = new ArrayList<>();
        for (RateRow r : data.rowsFor(q)) {
            if (r.absencePct() == null || r.absencePct().compareTo(threshold) < 0) {
                continue;
            }
            if (campusCode != null && !campusCode.isBlank() && !campusCode.equalsIgnoreCase(r.campusCode())) {
                continue;
            }
            List<ContactItem> mine = contacts.getOrDefault(r.localId(), List.of());
            ContactItem last = mine.isEmpty() ? null : mine.get(0);
            out.add(new ChronicStudent(
                    r.localId(), r.firstName(), r.lastName(), r.campusCode(), r.campusName(), r.gradeCode(),
                    r.daysMembership(), r.daysAbsent(), r.absencePct(),
                    data.quarterHistory(r.localId(), q),
                    last == null ? null : new LatestContact(last.contactType(), last.outcome(), last.contactedAt(), last.loggedByName()),
                    mine.size(),
                    nextStep(rules, r.absencePct())));
        }
        out.sort(Comparator.comparing(ChronicStudent::absencePct).reversed().thenComparing(ChronicStudent::localId));
        return out;
    }

    @Transactional(readOnly = true)
    public Summary summary(int districtId, int academicYearId, String quarterCode, BigDecimal level) {
        scope.requireDistrict(districtId);
        YearData data = load(districtId, academicYearId);
        String q = data.resolveQuarter(quarterCode);
        BigDecimal threshold = level == null ? DEFAULT_LEVEL : level;
        Map<String, List<ContactItem>> contacts = data.attendanceContactsByStudent();

        List<RateRow> now = data.rowsFor(q);
        int withData = 0;
        int chronic = 0;
        int severe = 0;
        int notContacted = 0;
        for (RateRow r : now) {
            if (r.absencePct() == null) {
                continue;
            }
            withData++;
            if (r.absencePct().compareTo(threshold) >= 0) {
                chronic++;
                if (r.absencePct().compareTo(SEVERE_LEVEL) >= 0) {
                    severe++;
                }
                if (!contacts.containsKey(r.localId())) {
                    notContacted++;
                }
            }
        }

        // Compare with the quarter before (if there is one) for "newly flagged" and "improved after contact".
        Integer newly = null;
        BigDecimal improvedPct = null;
        String prev = data.previousQuarter(q);
        if (prev != null) {
            Map<String, BigDecimal> before = data.ratesByStudent(prev);
            Map<String, BigDecimal> after = data.ratesByStudent(q);
            int n = 0;
            int contactedFlagged = 0;
            int improved = 0;
            for (Map.Entry<String, BigDecimal> e : after.entrySet()) {
                BigDecimal b = before.get(e.getKey());
                if (b == null) {
                    continue;
                }
                if (e.getValue().compareTo(threshold) >= 0 && b.compareTo(threshold) < 0) {
                    n++;
                }
                if (b.compareTo(threshold) >= 0 && contacts.containsKey(e.getKey())) {
                    contactedFlagged++;
                    if (e.getValue().compareTo(b) < 0) {
                        improved++;
                    }
                }
            }
            newly = n;
            improvedPct = contactedFlagged == 0 ? null : pct(improved, contactedFlagged);
        }

        Instant weekAgo = Instant.now().minus(Duration.ofDays(7));
        int lastWeek = (int) data.contacts.stream()
                .filter(c -> "Attendance".equals(c.reason()) && c.contactedAt() != null && c.contactedAt().isAfter(weekAgo))
                .count();

        List<QuarterCount> trend = new ArrayList<>();
        for (QuarterRow qr : data.quarters) {
            List<RateRow> rows = data.rowsFor(qr.quarterCode());
            if (rows.isEmpty()) {
                continue;
            }
            int with = 0;
            int flagged = 0;
            for (RateRow r : rows) {
                if (r.absencePct() == null) {
                    continue;
                }
                with++;
                if (r.absencePct().compareTo(threshold) >= 0) {
                    flagged++;
                }
            }
            trend.add(new QuarterCount(qr.quarterCode(), qr.quarterName(), flagged, with));
        }

        return new Summary(withData, chronic, severe, withData == 0 ? null : pct(chronic, withData),
                notContacted, lastWeek, newly, improvedPct, trend);
    }

    // ---------- contacts ----------

    @Transactional(readOnly = true)
    public List<ContactItem> contacts(int districtId, int academicYearId, String localId, String reason) {
        scope.requireDistrict(districtId);
        String r = reason == null || reason.isBlank() ? null : oneOf(reason, ChronicAbsenceDtos.CONTACT_REASONS, "reason");
        return repo.findContacts(districtId, academicYearId, blankToNull(localId), r);
    }

    @Transactional
    public ContactItem logContact(ContactRequest req) {
        scope.requireDistrict(req.getDistrictId());
        String reason = oneOf(req.getReason() == null ? "Attendance" : req.getReason(), ChronicAbsenceDtos.CONTACT_REASONS, "reason");
        String type = oneOf(req.getContactType(), ChronicAbsenceDtos.CONTACT_TYPES, "contactType");
        String outcome = blankToNull(req.getOutcome()) == null ? null : oneOf(req.getOutcome(), ChronicAbsenceDtos.CONTACT_OUTCOMES, "outcome");
        Instant at = req.getContactedAt() == null ? Instant.now() : req.getContactedAt();
        if (at.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) {
            throw new IllegalArgumentException("contactedAt cannot be in the future");
        }
        String localId = req.getLocalId().trim();
        String notes = blankToNull(req.getNotes());
        Integer userId = scope.currentUserId();
        String userName = scope.currentUserName();
        int id = repo.insertContact(req.getDistrictId(), req.getAcademicYearId(), localId, reason, type, outcome, at, notes, userId, userName);
        return new ContactItem(id, localId, reason, type, outcome, at, notes, userName, userId);
    }

    @Transactional
    public void deleteContact(int familyContactId) {
        Integer districtId = repo.findContactDistrict(familyContactId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Contact not found"));
        scope.requireDistrict(districtId);
        repo.deleteContact(familyContactId);
    }

    // ---------- follow-up rules ----------

    @Transactional(readOnly = true)
    public List<FollowUpRule> rules(int districtId) {
        scope.requireDistrict(districtId);
        List<FollowUpRule> saved = repo.findRules(districtId);
        Map<String, FollowUpRule> byAction = new LinkedHashMap<>();
        DEFAULT_RULES.forEach(r -> byAction.put(r.actionCode(), r));
        saved.forEach(r -> byAction.put(r.actionCode(), r));
        return byAction.values().stream().sorted(Comparator.comparing(FollowUpRule::absencePct)).toList();
    }

    @Transactional
    public List<FollowUpRule> saveRules(FollowUpRulesRequest req) {
        scope.requireDistrict(req.getDistrictId());
        String user = scope.currentUserName();
        Set<String> seen = new LinkedHashSet<>();
        for (RuleInput r : req.getRules()) {
            String action = oneOf(r.getActionCode(), ChronicAbsenceDtos.FOLLOW_UP_ACTIONS, "actionCode");
            if (!seen.add(action)) {
                throw new IllegalArgumentException("Each action can only appear once: " + action);
            }
            repo.upsertRule(req.getDistrictId(), action, r.getAbsencePct().setScale(2, RoundingMode.HALF_UP), r.isEnabled(), user);
        }
        return rules(req.getDistrictId());
    }

    /** The highest switched-on step whose level the student has reached. */
    static String nextStep(List<FollowUpRule> rules, BigDecimal absencePct) {
        String step = null;
        BigDecimal best = null;
        for (FollowUpRule r : rules) {
            if (r.enabled() && absencePct.compareTo(r.absencePct()) >= 0 && (best == null || r.absencePct().compareTo(best) > 0)) {
                best = r.absencePct();
                step = r.actionCode();
            }
        }
        return step;
    }

    // ---------- helpers ----------

    private YearData load(int districtId, int academicYearId) {
        return new YearData(repo.findQuarters(districtId, academicYearId), repo.findRates(districtId, academicYearId),
                repo.findContacts(districtId, academicYearId, null, null));
    }

    static BigDecimal pct(int part, int whole) {
        return BigDecimal.valueOf(part * 100.0 / whole).setScale(1, RoundingMode.HALF_UP);
    }

    private static String oneOf(String value, List<String> allowed, String field) {
        String v = value == null ? "" : value.trim();
        for (String a : allowed) {
            if (a.equalsIgnoreCase(v)) {
                return a;
            }
        }
        throw new IllegalArgumentException(field + " must be one of " + allowed);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** All attendance rows, quarters and contacts for one district and year, grouped for quick lookups. */
    static final class YearData {
        final List<QuarterRow> quarters;
        final List<ContactItem> contacts;
        private final Map<String, List<RateRow>> byQuarter = new HashMap<>();
        private final Map<String, Map<String, BigDecimal>> rateIndex = new HashMap<>();

        YearData(List<QuarterRow> quarters, List<RateRow> rows, List<ContactItem> contacts) {
            this.quarters = quarters;
            this.contacts = contacts;
            for (RateRow r : rows) {
                String q = r.quarterCode().toUpperCase();
                byQuarter.computeIfAbsent(q, k -> new ArrayList<>()).add(r);
                if (r.absencePct() != null) {
                    rateIndex.computeIfAbsent(q, k -> new HashMap<>()).put(r.localId(), r.absencePct());
                }
            }
        }

        /** Uses the requested quarter, or the latest quarter that has attendance data. */
        String resolveQuarter(String requested) {
            if (requested != null && !requested.isBlank()) {
                return requested.trim().toUpperCase();
            }
            for (int i = quarters.size() - 1; i >= 0; i--) {
                String q = quarters.get(i).quarterCode().toUpperCase();
                if (byQuarter.containsKey(q)) {
                    return q;
                }
            }
            return byQuarter.keySet().stream().findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("No attendance data for this year"));
        }

        List<RateRow> rowsFor(String quarterCode) {
            return byQuarter.getOrDefault(quarterCode.toUpperCase(), List.of());
        }

        String previousQuarter(String quarterCode) {
            String prev = null;
            for (QuarterRow qr : quarters) {
                String q = qr.quarterCode().toUpperCase();
                if (q.equals(quarterCode.toUpperCase())) {
                    return prev;
                }
                if (byQuarter.containsKey(q)) {
                    prev = q;
                }
            }
            return null;
        }

        Map<String, BigDecimal> ratesByStudent(String quarterCode) {
            return rateIndex.getOrDefault(quarterCode.toUpperCase(), Map.of());
        }

        /** Absence % in each quarter up to and including the selected one. */
        List<QuarterRate> quarterHistory(String localId, String upTo) {
            List<QuarterRate> out = new ArrayList<>();
            for (QuarterRow qr : quarters) {
                String q = qr.quarterCode().toUpperCase();
                if (byQuarter.containsKey(q)) {
                    out.add(new QuarterRate(qr.quarterCode(), ratesByStudent(q).get(localId)));
                }
                if (q.equals(upTo.toUpperCase())) {
                    break;
                }
            }
            return out;
        }

        /** Attendance contacts per student, newest first. */
        Map<String, List<ContactItem>> attendanceContactsByStudent() {
            Map<String, List<ContactItem>> m = new HashMap<>();
            for (ContactItem c : contacts) {
                if ("Attendance".equals(c.reason())) {
                    m.computeIfAbsent(c.localId(), k -> new ArrayList<>()).add(c);
                }
            }
            return m;
        }
    }
}

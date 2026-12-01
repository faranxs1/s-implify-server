package com.simplify.ttess;

import com.simplify.ttess.TtessDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.*;

/**
 * T-TESS rubric per district (domains, questions, rating scale) and the assessments appraisers enter in S-implify.
 * A district's rubric is created from the standard T-TESS rubric (4 domains, 16 dimensions, 5 rating levels)
 * the first time it is read. Saved assessments keep a copy of each question's code and wording, so later rubric
 * edits never change an assessment that has already been submitted.
 */
@Service
public class TtessService {

    public static final List<String> OBSERVATION_TYPES =
            List.of("Formal Observation", "Informal Observation", "Walkthrough", "Summative");

    private static final String[] DOMAINS = {
            "Planning", "Instruction", "Learning Environment", "Professional Practices and Responsibilities"};

    /** domain, code, text, short guidance for appraisers. */
    private static final String[][] QUESTIONS = {
            {"1", "1.1", "Standards and Alignment", "Lessons are planned around state standards, with clear, measurable goals and activities that match them."},
            {"1", "1.2", "Data and Assessment", "Formal and informal assessment is used to track progress and adjust instruction."},
            {"1", "1.3", "Knowledge of Students", "Planning reflects students' backgrounds, needs and prior learning."},
            {"1", "1.4", "Activities", "Activities are well sequenced, engaging and promote critical thinking."},
            {"2", "2.1", "Achieving Expectations", "High expectations are set and supported so students reach the lesson goals."},
            {"2", "2.2", "Content Knowledge and Expertise", "Content is accurate and connected, and students are pushed to think deeply."},
            {"2", "2.3", "Communication", "Explanations, questions and feedback are clear and draw students into discussion."},
            {"2", "2.4", "Differentiation", "Instruction is adjusted so every student can learn, including those who need extra support or challenge."},
            {"2", "2.5", "Monitor and Adjust", "Student understanding is checked during the lesson and the plan is adjusted as needed."},
            {"3", "3.1", "Classroom Environment, Routines and Procedures", "Routines and materials make good use of time; the room is safe and organized."},
            {"3", "3.2", "Managing Student Behavior", "Clear expectations are taught and reinforced; students manage their own behavior."},
            {"3", "3.3", "Classroom Culture", "Students are respectful, collaborative and invested in their learning."},
            {"4", "4.1", "Professional Demeanor and Ethics", "The teacher meets professional and ethical standards and models them for others."},
            {"4", "4.2", "Goal Setting", "The teacher sets professional goals and works toward them using reflection and feedback."},
            {"4", "4.3", "Professional Development", "The teacher takes part in and applies professional learning, and helps colleagues grow."},
            {"4", "4.4", "School Community Involvement", "The teacher contributes to the school and builds partnerships with families and the community."},
    };

    private static final String[] LEVELS = {"Improvement Needed", "Developing", "Proficient", "Accomplished", "Distinguished"};

    private final JdbcTemplate jdbc;
    private final TtessRecordSync recordSync;

    public TtessService(JdbcTemplate jdbc, TtessRecordSync recordSync) {
        this.jdbc = jdbc;
        this.recordSync = recordSync;
    }

    // ================= Rubric =================

    @Transactional
    public Rubric rubric(int districtId) {
        ensureSeeded(districtId);
        Map<Integer, String> names = new TreeMap<>();
        jdbc.query("SELECT DomainNumber, DomainName FROM dbo.TtessDomains WHERE DistrictId = ?",
                rs -> { names.put(rs.getInt(1), rs.getString(2)); }, districtId);
        Map<Integer, List<Question>> byDomain = new TreeMap<>();
        jdbc.query("""
                SELECT TtessQuestionId, DomainNumber, QuestionCode, QuestionText, Description, SortOrder, IsActive
                FROM dbo.TtessQuestions WHERE DistrictId = ? ORDER BY DomainNumber, SortOrder, TtessQuestionId
                """, rs -> {
            Question q = new Question(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                    rs.getInt(6), rs.getBoolean(7));
            byDomain.computeIfAbsent(q.domainNumber(), k -> new ArrayList<>()).add(q);
        }, districtId);
        List<Domain> domains = new ArrayList<>();
        Set<Integer> all = new TreeSet<>(names.keySet());
        all.addAll(byDomain.keySet());
        for (int n : all) {
            domains.add(new Domain(n, names.getOrDefault(n, "Domain " + n), byDomain.getOrDefault(n, List.of())));
        }
        return new Rubric(districtId, domains, options(districtId));
    }

    private List<RatingOption> options(int districtId) {
        return jdbc.query("SELECT Points, Label FROM dbo.TtessRatingOptions WHERE DistrictId = ? ORDER BY Points",
                (rs, i) -> new RatingOption(rs.getInt(1), rs.getString(2)), districtId);
    }

    private void ensureSeeded(int districtId) {
        Integer d = jdbc.queryForObject("SELECT COUNT(*) FROM dbo.TtessDomains WHERE DistrictId = ?", Integer.class, districtId);
        if (d == null || d == 0) {
            for (int i = 0; i < DOMAINS.length; i++) {
                jdbc.update("INSERT INTO dbo.TtessDomains (DistrictId, DomainNumber, DomainName) VALUES (?, ?, ?)",
                        districtId, i + 1, DOMAINS[i]);
            }
            Integer q = jdbc.queryForObject("SELECT COUNT(*) FROM dbo.TtessQuestions WHERE DistrictId = ?", Integer.class, districtId);
            if (q == null || q == 0) {
                int sort = 0;
                String prevDomain = "";
                for (String[] row : QUESTIONS) {
                    if (!row[0].equals(prevDomain)) {
                        sort = 0;
                        prevDomain = row[0];
                    }
                    jdbc.update("""
                            INSERT INTO dbo.TtessQuestions (DistrictId, DomainNumber, QuestionCode, QuestionText, Description, SortOrder, IsActive)
                            VALUES (?, ?, ?, ?, ?, ?, 1)
                            """, districtId, Integer.parseInt(row[0]), row[1], row[2], row[3], ++sort);
                }
            }
        }
        Integer o = jdbc.queryForObject("SELECT COUNT(*) FROM dbo.TtessRatingOptions WHERE DistrictId = ?", Integer.class, districtId);
        if (o == null || o == 0) {
            for (int i = 0; i < LEVELS.length; i++) {
                jdbc.update("INSERT INTO dbo.TtessRatingOptions (DistrictId, Points, Label) VALUES (?, ?, ?)",
                        districtId, i + 1, LEVELS[i]);
            }
        }
    }

    @Transactional
    public Rubric renameDomain(int domainNumber, RenameDomainRequest req, String user) {
        int districtId = required(req.districtId(), "districtId");
        String name = text(req.domainName(), "Domain name", 200);
        ensureSeeded(districtId);
        int n = jdbc.update("UPDATE dbo.TtessDomains SET DomainName = ?, UpdatedAt = SYSUTCDATETIME(), UpdatedBy = ? WHERE DistrictId = ? AND DomainNumber = ?",
                name, user, districtId, domainNumber);
        if (n == 0) throw bad("Domain " + domainNumber + " not found");
        return rubric(districtId);
    }

    @Transactional
    public Rubric createQuestion(QuestionRequest req, String user) {
        int districtId = required(req.districtId(), "districtId");
        int domain = required(req.domainNumber(), "Domain");
        ensureSeeded(districtId);
        checkDomain(districtId, domain);
        String code = text(req.questionCode(), "Code", 20);
        String qText = text(req.questionText(), "Question text", 300);
        checkCodeFree(districtId, code, null);
        Integer max = jdbc.queryForObject("SELECT MAX(SortOrder) FROM dbo.TtessQuestions WHERE DistrictId = ? AND DomainNumber = ?",
                Integer.class, districtId, domain);
        jdbc.update("""
                INSERT INTO dbo.TtessQuestions (DistrictId, DomainNumber, QuestionCode, QuestionText, Description, SortOrder, IsActive, UpdatedBy)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, districtId, domain, code, qText, optional(req.description(), 1000), (max == null ? 0 : max) + 1,
                req.isActive() == null || req.isActive(), user);
        return rubric(districtId);
    }

    @Transactional
    public Rubric updateQuestion(int questionId, QuestionRequest req, String user) {
        Integer districtId = jdbc.query("SELECT DistrictId FROM dbo.TtessQuestions WHERE TtessQuestionId = ?",
                rs -> rs.next() ? rs.getInt(1) : null, questionId);
        if (districtId == null) throw bad("Question not found");
        if (req.districtId() != null && !req.districtId().equals(districtId)) throw bad("Question belongs to another district");
        int domain = required(req.domainNumber(), "Domain");
        checkDomain(districtId, domain);
        String code = text(req.questionCode(), "Code", 20);
        String qText = text(req.questionText(), "Question text", 300);
        checkCodeFree(districtId, code, questionId);
        Integer oldDomain = jdbc.queryForObject("SELECT DomainNumber FROM dbo.TtessQuestions WHERE TtessQuestionId = ?", Integer.class, questionId);
        int sort;
        if (oldDomain != null && oldDomain == domain) {
            sort = jdbc.queryForObject("SELECT SortOrder FROM dbo.TtessQuestions WHERE TtessQuestionId = ?", Integer.class, questionId);
        } else {
            Integer max = jdbc.queryForObject("SELECT MAX(SortOrder) FROM dbo.TtessQuestions WHERE DistrictId = ? AND DomainNumber = ?",
                    Integer.class, districtId, domain);
            sort = (max == null ? 0 : max) + 1;
        }
        jdbc.update("""
                UPDATE dbo.TtessQuestions SET DomainNumber = ?, QuestionCode = ?, QuestionText = ?, Description = ?,
                    SortOrder = ?, IsActive = ?, UpdatedAt = SYSUTCDATETIME(), UpdatedBy = ?
                WHERE TtessQuestionId = ?
                """, domain, code, qText, optional(req.description(), 1000), sort,
                req.isActive() == null || req.isActive(), user, questionId);
        return rubric(districtId);
    }

    @Transactional
    public Rubric reorder(ReorderRequest req, String user) {
        int districtId = required(req.districtId(), "districtId");
        int domain = required(req.domainNumber(), "Domain");
        List<Integer> ids = req.ttessQuestionIds() == null ? List.of() : req.ttessQuestionIds();
        List<Integer> existing = jdbc.queryForList(
                "SELECT TtessQuestionId FROM dbo.TtessQuestions WHERE DistrictId = ? AND DomainNumber = ?",
                Integer.class, districtId, domain);
        if (ids.size() != existing.size() || !new HashSet<>(ids).equals(new HashSet<>(existing))) {
            throw bad("The order must list every question in the domain exactly once");
        }
        for (int i = 0; i < ids.size(); i++) {
            jdbc.update("UPDATE dbo.TtessQuestions SET SortOrder = ?, UpdatedAt = SYSUTCDATETIME(), UpdatedBy = ? WHERE TtessQuestionId = ?",
                    i + 1, user, ids.get(i));
        }
        return rubric(districtId);
    }

    @Transactional
    public Rubric saveOptions(OptionsRequest req, String user) {
        int districtId = required(req.districtId(), "districtId");
        ensureSeeded(districtId);
        List<RatingOption> opts = req.options() == null ? List.of() : req.options();
        if (opts.size() < 2) throw bad("Add at least two rating options");
        Set<Integer> seen = new HashSet<>();
        for (RatingOption o : opts) {
            if (o.points() < 1 || o.points() > 10) throw bad("Points must be between 1 and 10");
            if (!seen.add(o.points())) throw bad("Each option needs different points");
            text(o.label(), "Option label", 100);
        }
        jdbc.update("DELETE FROM dbo.TtessRatingOptions WHERE DistrictId = ?", districtId);
        for (RatingOption o : opts) {
            jdbc.update("INSERT INTO dbo.TtessRatingOptions (DistrictId, Points, Label, UpdatedBy) VALUES (?, ?, ?, ?)",
                    districtId, o.points(), o.label().trim(), user);
        }
        return rubric(districtId);
    }

    // ================= Assessments =================

    @Transactional
    public AssessmentDetail createAssessment(AssessmentRequest req, String user) {
        int districtId = required(req.districtId(), "districtId");
        Rubric rubric = rubric(districtId);
        String teacherName = text(req.teacherName(), "Teacher", 200);
        String type = text(req.observationType(), "Observation type", 50);
        if (!OBSERVATION_TYPES.contains(type)) throw bad("Unknown observation type: " + type);
        LocalDate date = req.observationDate() == null ? LocalDate.now() : req.observationDate();
        if (date.isAfter(LocalDate.now().plusDays(1))) throw bad("The observation date can't be in the future");
        String evaluator = text(req.evaluatorName(), "Evaluator name", 200);

        Map<Integer, Question> active = new HashMap<>();
        Map<Integer, String> domainNames = new HashMap<>();
        for (Domain d : rubric.domains()) {
            domainNames.put(d.domainNumber(), d.domainName());
            for (Question q : d.questions()) if (q.isActive()) active.put(q.ttessQuestionId(), q);
        }
        Map<Integer, String> labels = new HashMap<>();
        int maxPoints = 0;
        for (RatingOption o : rubric.options()) {
            labels.put(o.points(), o.label());
            maxPoints = Math.max(maxPoints, o.points());
        }
        List<RatingInput> ratings = req.ratings() == null ? List.of() : req.ratings();
        Map<Integer, Integer> chosen = new LinkedHashMap<>();
        for (RatingInput r : ratings) {
            if (r.ttessQuestionId() == null || r.points() == null) continue;
            if (!active.containsKey(r.ttessQuestionId())) throw bad("A rated question is not active in this district's rubric");
            if (!labels.containsKey(r.points())) throw bad("Rating " + r.points() + " is not on the rating scale");
            chosen.put(r.ttessQuestionId(), r.points());
        }
        if (chosen.isEmpty()) throw bad("Rate at least one dimension");
        if ("Formal Observation".equals(type) || "Summative".equals(type)) {
            if (chosen.size() < active.size()) {
                throw bad("A " + type.toLowerCase() + " needs every dimension rated (" + chosen.size() + " of " + active.size() + ")");
            }
        }
        double avg = chosen.values().stream().mapToInt(Integer::intValue).average().orElse(0);
        double pct = maxPoints > 0 ? avg / maxPoints * 100 : 0;

        KeyHolder kh = new GeneratedKeyHolder();
        final String evaluatorF = evaluator;
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO dbo.TtessAssessments (DistrictId, AcademicYearId, CampusCode, TeacherId, TeacherIdExternal, TeacherName,
                        ObservationType, ObservationDate, EvaluatorName, OverallComments, RatedCount, AveragePoints, ScorePercent, CreatedBy)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, districtId);
            ps.setObject(2, req.academicYearId());
            ps.setString(3, blankToNull(req.campusCode()));
            ps.setObject(4, req.teacherId());
            ps.setString(5, blankToNull(req.teacherIdExternal()));
            ps.setString(6, teacherName);
            ps.setString(7, type);
            ps.setDate(8, Date.valueOf(date));
            ps.setString(9, evaluatorF);
            ps.setString(10, optional(req.overallComments(), 8000));
            ps.setInt(11, chosen.size());
            ps.setBigDecimal(12, java.math.BigDecimal.valueOf(avg).setScale(2, java.math.RoundingMode.HALF_UP));
            ps.setBigDecimal(13, java.math.BigDecimal.valueOf(pct).setScale(2, java.math.RoundingMode.HALF_UP));
            ps.setString(14, user);
            return ps;
        }, kh);
        int id = Objects.requireNonNull(kh.getKey()).intValue();
        for (Map.Entry<Integer, Integer> e : chosen.entrySet()) {
            Question q = active.get(e.getKey());
            jdbc.update("""
                    INSERT INTO dbo.TtessAssessmentRatings (TtessAssessmentId, TtessQuestionId, DomainNumber, QuestionCode, QuestionText, Points, Label)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, id, q.ttessQuestionId(), q.domainNumber(), q.questionCode(), q.questionText(), e.getValue(), labels.get(e.getValue()));
        }
        if (req.notes() != null) {
            for (DomainNote n : req.notes()) {
                if (n.domainNumber() == null || n.evidence() == null || n.evidence().isBlank()) continue;
                jdbc.update("INSERT INTO dbo.TtessAssessmentNotes (TtessAssessmentId, DomainNumber, Evidence) VALUES (?, ?, ?)",
                        id, n.domainNumber(), n.evidence().trim());
            }
        }
        // Feed it into the teacher's T-TESS record so the page's cards, charts and teacher list include it.
        recordSync.sync(id);
        return assessment(id);
    }

    public List<AssessmentSummary> listAssessments(int districtId, Integer academicYearId, String campusCode, Integer teacherId) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT + " WHERE a.DistrictId = ?");
        List<Object> args = new ArrayList<>(List.of(districtId));
        if (academicYearId != null) {
            sql.append(" AND a.AcademicYearId = ?");
            args.add(academicYearId);
        }
        if (campusCode != null && !campusCode.isBlank()) {
            sql.append(" AND a.CampusCode = ?");
            args.add(campusCode.trim());
        }
        if (teacherId != null) {
            sql.append(" AND a.TeacherId = ?");
            args.add(teacherId);
        }
        sql.append(" ORDER BY a.ObservationDate DESC, a.TtessAssessmentId DESC");
        Map<Integer, Map<Integer, String>> labelCache = new HashMap<>();
        return jdbc.query(sql.toString(), (rs, i) -> summaryRow(rs, labelCache), args.toArray());
    }

    public AssessmentDetail assessment(int id) {
        Map<Integer, Map<Integer, String>> labelCache = new HashMap<>();
        List<AssessmentSummary> s = jdbc.query(SUMMARY_SELECT + " WHERE a.TtessAssessmentId = ?",
                (rs, i) -> summaryRow(rs, labelCache), id);
        if (s.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Assessment not found");
        AssessmentSummary sum = s.get(0);
        String comments = jdbc.queryForObject("SELECT OverallComments FROM dbo.TtessAssessments WHERE TtessAssessmentId = ?", String.class, id);
        List<RatingRow> rows = jdbc.query("""
                SELECT DomainNumber, QuestionCode, QuestionText, Points, Label FROM dbo.TtessAssessmentRatings
                WHERE TtessAssessmentId = ? ORDER BY DomainNumber, TtessAssessmentRatingId
                """, (rs, i) -> new RatingRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5)), id);
        List<DomainNote> notes = jdbc.query("SELECT DomainNumber, Evidence FROM dbo.TtessAssessmentNotes WHERE TtessAssessmentId = ? ORDER BY DomainNumber",
                (rs, i) -> new DomainNote(rs.getInt(1), rs.getString(2)), id);
        Map<Integer, String> names = new HashMap<>();
        jdbc.query("SELECT DomainNumber, DomainName FROM dbo.TtessDomains WHERE DistrictId = ?",
                rs -> { names.put(rs.getInt(1), rs.getString(2)); }, sum.districtId());
        Map<Integer, List<Integer>> byDomain = new TreeMap<>();
        for (RatingRow r : rows) byDomain.computeIfAbsent(r.domainNumber(), k -> new ArrayList<>()).add(r.points());
        List<DomainScore> ds = new ArrayList<>();
        for (Map.Entry<Integer, List<Integer>> e : byDomain.entrySet()) {
            double avg = e.getValue().stream().mapToInt(Integer::intValue).average().orElse(0);
            ds.add(new DomainScore(e.getKey(), names.getOrDefault(e.getKey(), "Domain " + e.getKey()),
                    Math.round(avg * 100) / 100.0, e.getValue().size()));
        }
        return new AssessmentDetail(sum, comments, rows, notes, ds);
    }

    private static final String SUMMARY_SELECT = """
            SELECT a.TtessAssessmentId, a.DistrictId, a.AcademicYearId, a.CampusCode, a.TeacherId, a.TeacherIdExternal, a.TeacherName,
                   a.ObservationType, a.ObservationDate, a.EvaluatorName, a.RatedCount, a.AveragePoints, a.ScorePercent,
                   a.CreatedAt, a.CreatedBy
            FROM dbo.TtessAssessments a""";

    private AssessmentSummary summaryRow(java.sql.ResultSet rs, Map<Integer, Map<Integer, String>> labelCache) throws java.sql.SQLException {
        int districtId = rs.getInt(2);
        java.math.BigDecimal avg = rs.getBigDecimal(12);
        java.math.BigDecimal pct = rs.getBigDecimal(13);
        Map<Integer, String> labels = labelCache.computeIfAbsent(districtId, d -> {
            Map<Integer, String> m = new HashMap<>();
            for (RatingOption o : options(d)) m.put(o.points(), o.label());
            return m;
        });
        String level = avg == null ? null : labels.get((int) Math.round(avg.doubleValue()));
        Timestamp created = rs.getTimestamp(14);
        java.sql.Date od = rs.getDate(9);
        return new AssessmentSummary(rs.getInt(1), districtId, (Integer) rs.getObject(3), rs.getString(4),
                (Integer) rs.getObject(5), rs.getString(6), rs.getString(7), rs.getString(8),
                od == null ? null : od.toLocalDate(), rs.getString(10), rs.getInt(11),
                avg == null ? null : avg.doubleValue(), pct == null ? null : pct.doubleValue(), level,
                created == null ? null : created.toInstant(), rs.getString(15));
    }

    // ================= helpers =================

    private void checkDomain(int districtId, int domain) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM dbo.TtessDomains WHERE DistrictId = ? AND DomainNumber = ?",
                Integer.class, districtId, domain);
        if (n == null || n == 0) throw bad("Domain " + domain + " not found");
    }

    private void checkCodeFree(int districtId, String code, Integer exceptId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dbo.TtessQuestions WHERE DistrictId = ? AND QuestionCode = ? AND (? IS NULL OR TtessQuestionId <> ?)",
                Integer.class, districtId, code, exceptId, exceptId);
        if (n != null && n > 0) throw bad("Code " + code + " is already used by another question");
    }

    private static int required(Integer v, String name) {
        if (v == null) throw bad(name + " is required");
        return v;
    }

    private static String text(String v, String name, int max) {
        if (v == null || v.isBlank()) throw bad(name + " is required");
        String t = v.trim();
        if (t.length() > max) throw bad(name + " must be " + max + " characters or fewer");
        return t;
    }

    private static String optional(String v, int max) {
        if (v == null || v.isBlank()) return null;
        String t = v.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}

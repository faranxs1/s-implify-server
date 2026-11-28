package com.simplify.service.forecast;

import com.simplify.dto.forecast.ForecastDtos.*;
import com.simplify.repository.ForecastJdbcRepository;
import com.simplify.repository.ForecastJdbcRepository.Cut;
import com.simplify.repository.ForecastJdbcRepository.GrowthRow;
import com.simplify.repository.ForecastJdbcRepository.Quarter;
import com.simplify.repository.ForecastJdbcRepository.StudentInfo;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * AI forecast engine: end-of-year STAAR level chances for each student and subject.
 *
 * <p>How it works (explainable by design):
 * <ol>
 *   <li>Learn from the previous year: for each subject, a ridge regression predicts the STAAR percent a
 *       student scored in spring from what was known at the same point in that year (prior STAAR,
 *       first and latest quarter scores, attendance, grade, student groups, campus). The spring result
 *       comes from this year's growth sheets, whose STAAR column holds last spring's score.</li>
 *   <li>Chances, not single guesses: the spread of last year's errors gives each student a chance of
 *       reaching Approaches, Meets and Masters (using the latest STAAR cut scores), calibrated so the
 *       chances add up to last year's real totals.</li>
 *   <li>Campus and district projections are the averages of those chances; ranges combine the
 *       sampling spread with last year's campus error.</li>
 *   <li>Backtest: the same steps are run on last year with students held out, and compared with what
 *       actually happened, so the page can show how accurate the forecast is.</li>
 * </ol>
 * Results are cached per district, year, quarter and data version.
 */
@Service
public class ForecastService {

    /** Spring outcome subjects to look for next year, by this year's subject (first match wins). */
    private static final Map<String, List<String>> OUTCOME_SUBJECTS = Map.of(
            "MATH", List.of("MATH", "ALG1", "AD MATH"),
            "RLA", List.of("RLA", "ENG1"),
            "ENG1", List.of("ENG2"));
    private static final int MIN_TRAINING = 150;
    private static final double LAMBDA = 1.0;
    private static final int FOLDS = 5;

    private final ForecastJdbcRepository repo;
    private final Map<String, Fitted> cache = new ConcurrentHashMap<>();

    public ForecastService(ForecastJdbcRepository repo) {
        this.repo = repo;
    }

    // ───────────────────────────── public API ─────────────────────────────

    public Overview overview(int districtId, int academicYearId, String quarterCode, String campusCode) {
        String yearLabel = repo.yearLabel(academicYearId);
        Optional<Integer> prev = repo.previousYearId(academicYearId);
        if (prev.isEmpty()) {
            return empty("no-history", "There is no earlier school year in S-implify to learn from. Upload last year's quarter sheets first.", yearLabel, null, quarterCode);
        }
        int py = prev.get();
        List<Quarter> qT = repo.quarters(districtId, academicYearId);
        List<Quarter> qP = repo.quarters(districtId, py);
        int k0 = indexOf(qT, quarterCode) + 1;
        final int k = k0 <= 0 ? qT.size() : k0;
        if (k <= 0 || qP.isEmpty()) {
            return empty("no-data", "No quarters are set up for this year yet.", yearLabel, repo.yearLabel(py), quarterCode);
        }
        String key = districtId + "|" + academicYearId + "|" + k + "|" + repo.dataVersion(districtId, academicYearId) + "|" + repo.dataVersion(districtId, py);
        Fitted f = cache.computeIfAbsent(key, x -> fit(districtId, academicYearId, py, qT, qP, k));
        if (cache.size() > 40) cache.keySet().stream().filter(x -> !x.equals(key)).findFirst().ifPresent(cache::remove);
        if (f.status != null) {
            return empty(f.status, f.message, yearLabel, repo.yearLabel(py), qT.get(k - 1).code());
        }
        return assemble(f, campusCode, yearLabel, repo.yearLabel(py));
    }

    // ───────────────────────────── data model ─────────────────────────────

    /** One student and subject, with features as of quarter position k. */
    static final class Row {
        String localId, campus, grade, subject, lang;
        Double prior;
        Double[] q; // quarter scores by position (0-based)
        Double att;
        boolean sped, eco, eb;
        Double outcome; // spring STAAR percent (training rows only)
        // filled by the model
        double pred, pApp, pMeet, pMaster, pMeetAttPlus;
        Cut cut;

        Double first(int k) {
            for (int i = 0; i < k && i < q.length; i++) if (q[i] != null) return q[i];
            return null;
        }

        Double latest(int k) {
            for (int i = Math.min(k, q.length) - 1; i >= 0; i--) if (q[i] != null) return q[i];
            return null;
        }

        int latestPos(int k) {
            for (int i = Math.min(k, q.length) - 1; i >= 0; i--) if (q[i] != null) return i;
            return -1;
        }

        int firstPos(int k) {
            for (int i = 0; i < k && i < q.length; i++) if (q[i] != null) return i;
            return -1;
        }
    }

    static final class SubjectModel {
        double[] beta;
        double[] residuals; // sorted
        double dApp, dMeet, dMaster; // calibration shifts
        List<String> campuses;
    }

    static final class Fitted {
        String status, message;
        int k;
        List<Quarter> qT, qP;
        List<Row> current = new ArrayList<>();
        List<Row> training = new ArrayList<>();
        Map<String, StudentInfo> students;
        Map<String, String> campusNames;
        Map<String, Cut> cuts;
        Accuracy accuracy;
        double backtestCampusMae;
        List<String> subjects;
        Map<String, double[]> attNow, attLySame, attLyFinal;
        Map<String, Map<String, double[]>> attByQuarterT = new LinkedHashMap<>(), attByQuarterP = new LinkedHashMap<>();
        Map<String, String> campusOfT = new HashMap<>(), campusOfP = new HashMap<>();
    }

    // ───────────────────────────── fitting ─────────────────────────────

    private Fitted fit(int districtId, int ty, int py, List<Quarter> qT, List<Quarter> qP, int k) {
        Fitted f = new Fitted();
        f.k = k;
        f.qT = qT;
        f.qP = qP;
        f.cuts = repo.cuts();
        f.students = repo.students(districtId);
        f.campusNames = repo.campusNames(districtId);

        List<GrowthRow> gT = repo.growth(districtId, ty);
        List<GrowthRow> gP = repo.growth(districtId, py);
        if (gT.isEmpty()) {
            f.status = "no-data";
            f.message = "No quarter sheets are uploaded for this year yet.";
            return f;
        }
        int kP = Math.min(k, qP.size());
        Map<String, Row> cur = rows(gT, qT, k, f.campusOfT);
        // Keep every quarter of last year (for the trajectory); the model only uses the first kP.
        Map<String, Row> trn = rows(gP, qP, qP.size(), f.campusOfP);

        // Spring outcomes for last year's students = this year's STAAR column.
        Map<String, Double> staarT = new HashMap<>();
        for (GrowthRow g : gT) {
            if (g.staar() != null) staarT.putIfAbsent(g.localId() + "|" + g.subjectCode(), g.staar().doubleValue());
        }
        for (Row r : trn.values()) {
            for (String s : OUTCOME_SUBJECTS.getOrDefault(r.subject, List.of())) {
                Double v = staarT.get(r.localId + "|" + s);
                if (v != null) {
                    r.outcome = v;
                    break;
                }
            }
        }

        // Attendance as of the same point in each year.
        List<String> codesT = qT.subList(0, k).stream().map(Quarter::code).toList();
        List<String> codesP = qP.subList(0, kP).stream().map(Quarter::code).toList();
        f.attNow = repo.attendance(districtId, ty, codesT);
        f.attLySame = repo.attendance(districtId, py, codesP);
        f.attLyFinal = repo.attendance(districtId, py, qP.stream().map(Quarter::code).toList());
        for (Quarter q : qT.subList(0, k)) f.attByQuarterT.put(q.code(), repo.attendance(districtId, ty, List.of(q.code())));
        for (Quarter q : qP) f.attByQuarterP.put(q.code(), repo.attendance(districtId, py, List.of(q.code())));
        for (Row r : cur.values()) fillFeatures(r, f.attNow, f.students, f.cuts);
        for (Row r : trn.values()) fillFeatures(r, f.attLySame, f.students, f.cuts);

        Map<String, List<Row>> trainBySubject = trn.values().stream()
                .filter(r -> r.outcome != null && r.cut != null && usable(r, kP))
                .collect(Collectors.groupingBy(r -> r.subject));
        f.subjects = trainBySubject.entrySet().stream().filter(e -> e.getValue().size() >= MIN_TRAINING)
                .map(Map.Entry::getKey).sorted().toList();
        if (f.subjects.isEmpty()) {
            f.status = "no-outcomes";
            f.message = "Last year's students could not be matched to this year's STAAR results yet. "
                    + "The forecast needs last year's quarter sheets and this year's first quarter sheet.";
            return f;
        }

        // Backtest (students held out) on last year, then fit on all of last year.
        List<Row> oof = new ArrayList<>();
        for (String s : f.subjects) {
            List<Row> rs = trainBySubject.get(s);
            for (int fold = 0; fold < FOLDS; fold++) {
                final int ff = fold;
                List<Row> tr = rs.stream().filter(r -> Math.floorMod(r.localId.hashCode(), FOLDS) != ff).toList();
                List<Row> te = rs.stream().filter(r -> Math.floorMod(r.localId.hashCode(), FOLDS) == ff).toList();
                if (tr.size() < MIN_TRAINING || te.isEmpty()) continue;
                SubjectModel m = train(tr, kP);
                for (Row r : te) {
                    Row c = copy(r);
                    score(m, c, kP, false);
                    oof.add(c);
                }
            }
        }
        f.accuracy = accuracy(oof, f.campusNames);
        f.backtestCampusMae = f.accuracy.campusMeetMae();

        for (String s : f.subjects) {
            List<Row> rs = trainBySubject.get(s);
            SubjectModel m = train(rs, kP);
            for (Row r : rs) score(m, r, kP, false);
            f.training.addAll(rs);
            for (Row r : cur.values()) {
                if (!s.equals(r.subject) || r.cut == null || !usable(r, k)) continue;
                score(m, r, k, true);
                f.current.add(r);
            }
        }
        if (f.current.isEmpty()) {
            f.status = "no-data";
            f.message = "No students in the forecast subjects have scores for this quarter yet.";
        }
        return f;
    }

    private Map<String, Row> rows(List<GrowthRow> g, List<Quarter> quarters, int k, Map<String, String> campusOf) {
        Map<String, Integer> pos = new HashMap<>();
        for (int i = 0; i < quarters.size(); i++) pos.put(quarters.get(i).code(), i);
        Map<String, Row> out = new HashMap<>();
        for (GrowthRow x : g) {
            Integer p = pos.get(x.quarterCode());
            if (p == null || x.localId() == null) continue;
            if (x.campusCode() != null) campusOf.put(x.localId(), x.campusCode());
            if (p >= k) continue;
            Row r = out.computeIfAbsent(x.localId() + "|" + x.subjectCode(), z -> {
                Row n = new Row();
                n.localId = x.localId();
                n.subject = x.subjectCode();
                n.q = new Double[quarters.size()];
                return n;
            });
            if (x.quarterScore() != null) r.q[p] = Double.valueOf(x.quarterScore().doubleValue());
            if (r.prior == null && x.staar() != null) r.prior = x.staar().doubleValue();
            if (r.campus == null || p >= latestKnown(r)) {
                r.campus = x.campusCode();
                r.grade = ForecastJdbcRepository.normGrade(x.gradeCode());
                r.lang = x.testLang();
            }
        }
        return out;
    }

    private static int latestKnown(Row r) {
        for (int i = r.q.length - 1; i >= 0; i--) if (r.q[i] != null) return i;
        return -1;
    }

    private void fillFeatures(Row r, Map<String, double[]> att, Map<String, StudentInfo> students, Map<String, Cut> cuts) {
        double[] a = att.get(r.localId);
        r.att = a != null && a[1] >= 5 ? (1 - a[0] / a[1]) * 100 : null;
        StudentInfo s = students.get(r.localId);
        if (s != null) {
            r.sped = Boolean.TRUE.equals(s.specialEd());
            r.eco = Boolean.TRUE.equals(s.ecoDis());
            String eb = s.emergentBilingual() == null ? "" : s.emergentBilingual().trim().toLowerCase();
            r.eb = !eb.isEmpty() && !eb.startsWith("n") && !eb.equals("0");
        }
        Cut c = cuts.get(ForecastJdbcRepository.cutKey(r.subject, r.grade, r.lang));
        if (c == null) c = cuts.get(ForecastJdbcRepository.cutKey(r.subject, r.grade, "English"));
        r.cut = c != null && c.approach() != null && c.meet() != null && c.master() != null ? c : null;
    }

    private static boolean usable(Row r, int k) {
        return r.prior != null || r.latest(k) != null;
    }

    private static Row copy(Row r) {
        Row c = new Row();
        c.localId = r.localId;
        c.campus = r.campus;
        c.grade = r.grade;
        c.subject = r.subject;
        c.lang = r.lang;
        c.prior = r.prior;
        c.q = r.q;
        c.att = r.att;
        c.sped = r.sped;
        c.eco = r.eco;
        c.eb = r.eb;
        c.outcome = r.outcome;
        c.cut = r.cut;
        return c;
    }

    // ───────────────────────────── model ─────────────────────────────

    private double[] x(Row r, int k, List<String> campuses, double attShift) {
        Double first = r.first(k), latest = r.latest(k);
        double fallback = r.prior != null ? r.prior / 100 : 0.5;
        double qf = first != null ? first / 100 : latest != null ? latest / 100 : fallback;
        double ql = latest != null ? latest / 100 : qf;
        double att = r.att != null ? r.att + attShift : 95 + attShift;
        int g;
        try {
            g = Integer.parseInt(r.grade);
        } catch (Exception e) {
            g = 6;
        }
        double[] v = new double[11 + campuses.size()];
        v[0] = 1;
        v[1] = r.prior != null ? r.prior / 100 : 0;
        v[2] = r.prior != null ? 0 : 1;
        v[3] = qf;
        v[4] = ql;
        v[5] = (Math.max(50, Math.min(100, att)) - 95) / 10;
        v[6] = g - 6;
        v[7] = r.sped ? 1 : 0;
        v[8] = r.eco ? 1 : 0;
        v[9] = r.eb ? 1 : 0;
        v[10] = r.lang != null && r.lang.trim().toLowerCase().startsWith("s") ? 1 : 0;
        for (int i = 0; i < campuses.size(); i++) v[11 + i] = campuses.get(i).equals(r.campus) ? 1 : 0;
        return v;
    }

    private SubjectModel train(List<Row> rs, int k) {
        SubjectModel m = new SubjectModel();
        List<String> camps = rs.stream().map(r -> r.campus).filter(Objects::nonNull).distinct().sorted().toList();
        m.campuses = camps.size() > 1 ? camps.subList(1, camps.size()) : List.of();
        int p = 11 + m.campuses.size();
        double[][] xtx = new double[p][p];
        double[] xty = new double[p];
        List<double[]> xs = new ArrayList<>(rs.size());
        for (Row r : rs) {
            double[] v = x(r, k, m.campuses, 0);
            xs.add(v);
            double y = r.outcome / 100;
            for (int i = 0; i < p; i++) {
                xty[i] += v[i] * y;
                for (int j = 0; j < p; j++) xtx[i][j] += v[i] * v[j];
            }
        }
        for (int i = 1; i < p; i++) xtx[i][i] += LAMBDA; // do not shrink the intercept
        m.beta = solve(xtx, xty);
        double[] res = new double[rs.size()];
        double[] fit = new double[rs.size()];
        for (int i = 0; i < rs.size(); i++) {
            fit[i] = dot(m.beta, xs.get(i)) * 100;
            res[i] = rs.get(i).outcome - fit[i];
        }
        Arrays.sort(res);
        m.residuals = res;
        m.dApp = calibrate(rs, fit, res, r -> r.cut.approach());
        m.dMeet = calibrate(rs, fit, res, r -> r.cut.meet());
        m.dMaster = calibrate(rs, fit, res, r -> r.cut.master());
        return m;
    }

    /** Shift that makes the average chance equal last year's real share at this level. */
    private double calibrate(List<Row> rs, double[] fit, double[] res, java.util.function.ToIntFunction<Row> cut) {
        double target = 0;
        for (Row r : rs) target += r.outcome >= cut.applyAsInt(r) ? 1 : 0;
        target /= rs.size();
        double lo = -20, hi = 20;
        for (int it = 0; it < 40; it++) {
            double mid = (lo + hi) / 2, mean = 0;
            for (int i = 0; i < rs.size(); i++) mean += chance(res, cut.applyAsInt(rs.get(i)) + mid - fit[i]);
            mean /= rs.size();
            if (mean > target) lo = mid;
            else hi = mid;
        }
        return (lo + hi) / 2;
    }

    /** Share of last year's errors at least this big (empirical, no normal assumption). */
    private static double chance(double[] sortedRes, double need) {
        int lo = 0, hi = sortedRes.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sortedRes[mid] < need) lo = mid + 1;
            else hi = mid;
        }
        return 1 - (double) lo / sortedRes.length;
    }

    private void score(SubjectModel m, Row r, int k, boolean withAttendanceEffect) {
        r.pred = dot(m.beta, x(r, k, m.campuses, 0)) * 100;
        r.pApp = chance(m.residuals, r.cut.approach() + m.dApp - r.pred);
        r.pMeet = chance(m.residuals, r.cut.meet() + m.dMeet - r.pred);
        r.pMaster = chance(m.residuals, r.cut.master() + m.dMaster - r.pred);
        if (withAttendanceEffect) {
            double plus = dot(m.beta, x(r, k, m.campuses, 1)) * 100;
            r.pMeetAttPlus = chance(m.residuals, r.cut.meet() + m.dMeet - plus);
        }
    }

    private static double dot(double[] a, double[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    /** Gaussian elimination with partial pivoting (small, well-conditioned ridge system). */
    private static double[] solve(double[][] a0, double[] b0) {
        int n = b0.length;
        double[][] a = new double[n][];
        for (int i = 0; i < n; i++) a[i] = a0[i].clone();
        double[] b = b0.clone();
        for (int c = 0; c < n; c++) {
            int piv = c;
            for (int r = c + 1; r < n; r++) if (Math.abs(a[r][c]) > Math.abs(a[piv][c])) piv = r;
            double[] t = a[c];
            a[c] = a[piv];
            a[piv] = t;
            double tb = b[c];
            b[c] = b[piv];
            b[piv] = tb;
            if (Math.abs(a[c][c]) < 1e-12) continue;
            for (int r = c + 1; r < n; r++) {
                double fct = a[r][c] / a[c][c];
                if (fct == 0) continue;
                for (int j = c; j < n; j++) a[r][j] -= fct * a[c][j];
                b[r] -= fct * b[c];
            }
        }
        double[] x = new double[n];
        for (int r = n - 1; r >= 0; r--) {
            double s = b[r];
            for (int j = r + 1; j < n; j++) s -= a[r][j] * x[j];
            x[r] = Math.abs(a[r][r]) < 1e-12 ? 0 : s / a[r][r];
        }
        return x;
    }

    // ───────────────────────────── backtest ─────────────────────────────

    private Accuracy accuracy(List<Row> oof, Map<String, String> names) {
        if (oof.isEmpty()) return null;
        int exact = 0, within1 = 0, missed = 0, caught = 0, flagged = 0;
        double fMeet = 0, aMeet = 0;
        Map<String, double[]> byCampus = new TreeMap<>();
        for (Row r : oof) {
            int actual = level(r.outcome, r.cut), pred = level(r.pred, r.cut);
            if (actual == pred) exact++;
            if (Math.abs(actual - pred) <= 1) within1++;
            boolean miss = actual == 0, flag = r.pApp < 0.5;
            if (miss) missed++;
            if (flag) flagged++;
            if (miss && flag) caught++;
            fMeet += r.pMeet;
            aMeet += actual >= 2 ? 1 : 0;
            double[] c = byCampus.computeIfAbsent(r.campus == null ? "—" : r.campus, z -> new double[3]);
            c[0]++;
            c[1] += r.pMeet;
            c[2] += actual >= 2 ? 1 : 0;
        }
        List<CampusCheck> checks = new ArrayList<>();
        double mae = 0;
        int within3 = 0;
        for (Map.Entry<String, double[]> e : byCampus.entrySet()) {
            double[] c = e.getValue();
            if (c[0] < 30) continue;
            double fc = c[1] / c[0] * 100, ac = c[2] / c[0] * 100;
            checks.add(new CampusCheck(names.getOrDefault(e.getKey(), e.getKey()), round1(fc), round1(ac)));
            mae += Math.abs(fc - ac);
            if (Math.abs(fc - ac) <= 3) within3++;
        }
        mae = checks.isEmpty() ? 0 : mae / checks.size();
        int n = oof.size();
        return new Accuracy(n, round1(mae), within3, checks.size(), round1(100.0 * exact / n), round1(100.0 * within1 / n),
                round1(missed == 0 ? 0 : 100.0 * caught / missed), round1(flagged == 0 ? 0 : 100.0 * caught / flagged),
                round1(fMeet / n * 100), round1(aMeet / n * 100), checks);
    }

    private static int level(double v, Cut c) {
        return v >= c.master() ? 3 : v >= c.meet() ? 2 : v >= c.approach() ? 1 : 0;
    }

    // ───────────────────────────── assemble ─────────────────────────────

    private Overview assemble(Fitted f, String campusCode, String yearLabel, String trainingLabel) {
        String camp = campusCode == null || campusCode.isBlank() ? null : campusCode.trim();
        List<Row> cur = f.current.stream().filter(r -> camp == null || camp.equalsIgnoreCase(r.campus)).toList();
        List<Row> trn = f.training.stream().filter(r -> camp == null || camp.equalsIgnoreCase(r.campus)).toList();
        Quarter asOf = f.qT.get(f.k - 1);

        Totals totals = totals(cur, trn, f);
        List<TrendPoint> trend = trajectory(f, cur, trn);
        List<CampusForecast> campuses = f.current.stream().collect(Collectors.groupingBy(r -> r.campus == null ? "—" : r.campus))
                .entrySet().stream()
                .filter(e -> camp == null || camp.equalsIgnoreCase(e.getKey()))
                .map(e -> campus(e.getKey(), e.getValue(), f))
                .sorted(Comparator.comparing(CampusForecast::name))
                .toList();
        Map<String, Integer> riskCounts = new LinkedHashMap<>();
        Map<String, Integer> taken = new HashMap<>();
        List<AtRiskStudent> students = new ArrayList<>();
        for (Row r : cur.stream().filter(r -> r.pApp < 0.65).sorted(Comparator.comparingDouble(r -> r.pApp)).toList()) {
            String risk = riskOf(r);
            riskCounts.merge(risk, 1, Integer::sum);
            if (taken.merge(risk, 1, Integer::sum) <= 200) students.add(student(r, f));
        }
        double attEffect = cur.isEmpty() ? 0 : cur.stream().mapToDouble(r -> r.pMeetAttPlus - r.pMeet).average().orElse(0) * 100;
        return new Overview("ok", null, yearLabel, trainingLabel, asOf.code(), label(asOf), f.subjects, totals, trend, campuses,
                students, riskCounts, f.accuracy, attendance(f, camp), round2(attEffect));
    }

    private Totals totals(List<Row> cur, List<Row> trn, Fitted f) {
        int n = cur.size();
        double app = 0, meet = 0, master = 0, var = 0;
        int atRisk = 0;
        for (Row r : cur) {
            app += r.pApp;
            meet += r.pMeet;
            master += r.pMaster;
            var += r.pMeet * (1 - r.pMeet);
            if (r.pApp < 0.5) atRisk++;
        }
        double meetPct = n == 0 ? 0 : meet / n * 100;
        double half = n == 0 ? 0 : 1.96 * Math.sqrt(var) / n * 100 + Math.max(1.0, f.backtestCampusMae);
        Double[] now = nowLevels(cur, f.k);
        Double[] last = lastYear(trn);
        int students = (int) cur.stream().map(r -> r.localId).distinct().count();
        return new Totals(n, students, round1(n == 0 ? 0 : app / n * 100), round1(meetPct), round1(n == 0 ? 0 : master / n * 100),
                round1(Math.max(0, meetPct - half)), round1(Math.min(100, meetPct + half)), now[0], now[1], now[2], last[0], last[1], last[2], atRisk);
    }

    /** Share at each level by the latest quarter score (same cut rule as the dashboard's quarter flags). */
    private Double[] nowLevels(List<Row> rs, int k) {
        int n = 0, a = 0, m = 0, ms = 0;
        for (Row r : rs) {
            Double s = r.latest(k);
            if (s == null) continue;
            n++;
            int l = level(s, r.cut);
            if (l >= 1) a++;
            if (l >= 2) m++;
            if (l >= 3) ms++;
        }
        return n == 0 ? new Double[]{null, null, null} : new Double[]{round1(100.0 * a / n), round1(100.0 * m / n), round1(100.0 * ms / n)};
    }

    private Double[] lastYear(List<Row> trn) {
        if (trn.isEmpty()) return new Double[]{null, null, null};
        int a = 0, m = 0, ms = 0;
        for (Row r : trn) {
            int l = level(r.outcome, r.cut);
            if (l >= 1) a++;
            if (l >= 2) m++;
            if (l >= 3) ms++;
        }
        int n = trn.size();
        return new Double[]{round1(100.0 * a / n), round1(100.0 * m / n), round1(100.0 * ms / n)};
    }

    private List<TrendPoint> trajectory(Fitted f, List<Row> cur, List<Row> trn) {
        List<TrendPoint> out = new ArrayList<>();
        int len = Math.max(f.qT.size(), f.qP.size());
        for (int i = 0; i < len; i++) {
            final int pos = i;
            Double t = i < f.k ? meetShareAt(cur, pos) : null;
            Double l = i < f.qP.size() ? meetShareAt(trn, pos) : null;
            String lbl = i < f.qT.size() ? label(f.qT.get(i)) : label(f.qP.get(i));
            if (t != null || l != null) out.add(new TrendPoint(lbl, t, l, false));
        }
        double meet = cur.isEmpty() ? 0 : cur.stream().mapToDouble(r -> r.pMeet).average().orElse(0) * 100;
        out.add(new TrendPoint("STAAR", round1(meet), lastYear(trn)[1], true));
        return out;
    }

    /** Meets+ share by quarter score at one quarter position (rows that have a score there). */
    private Double meetShareAt(List<Row> rs, int pos) {
        int n = 0, m = 0;
        for (Row r : rs) {
            if (pos >= r.q.length || r.q[pos] == null) continue;
            n++;
            if (r.q[pos] >= r.cut.meet()) m++;
        }
        return n < 20 ? null : round1(100.0 * m / n);
    }

    private CampusForecast campus(String code, List<Row> rs, Fitted f) {
        int n = rs.size();
        double app = 0, meet = 0, master = 0, var = 0;
        int atRisk = 0;
        for (Row r : rs) {
            app += r.pApp;
            meet += r.pMeet;
            master += r.pMaster;
            var += r.pMeet * (1 - r.pMeet);
            if (r.pApp < 0.5) atRisk++;
        }
        double meetPct = meet / n * 100;
        double sampling = 1.96 * Math.sqrt(var) / n * 100;
        double half = sampling + Math.max(1.0, f.backtestCampusMae);
        List<Row> ly = f.training.stream().filter(r -> code.equalsIgnoreCase(r.campus)).toList();
        String confidence = n >= 300 && sampling <= 3 ? "High" : n >= 100 && sampling <= 5 ? "Medium" : "Low";
        return new CampusForecast(code, f.campusNames.getOrDefault(code, code), n, nowLevels(rs, f.k)[1],
                round1(app / n * 100), round1(meetPct), round1(master / n * 100),
                round1(Math.max(0, meetPct - half)), round1(Math.min(100, meetPct + half)),
                ly.size() >= 20 ? lastYear(ly)[1] : null, atRisk, confidence);
    }

    private AtRiskStudent student(Row r, Fitted f) {
        StudentInfo s = f.students.get(r.localId);
        String name = s == null ? null : (s.lastName() == null ? "" : s.lastName().trim()) + ", " + (s.firstName() == null ? "" : s.firstName().trim());
        Double first = r.first(f.k), latest = r.latest(f.k);
        int fp = r.firstPos(f.k), lp = r.latestPos(f.k);
        String fq = fp >= 0 ? label(f.qT.get(fp)) : null, lq = lp >= 0 ? label(f.qT.get(lp)) : null;
        List<String> reasons = new ArrayList<>();
        boolean drop = first != null && latest != null && lp > fp && first - latest >= 5;
        if (drop) reasons.add("Quarter score down " + Math.round(first - latest) + " pts since " + fq);
        if (latest != null && latest < r.cut.approach()) reasons.add(lq + " score " + Math.round(latest) + ", below the Approaches line (" + r.cut.approach() + ")");
        if (r.att != null && r.att < 90) reasons.add("Attendance " + round1(r.att) + "% so far");
        Cut prevCut = f.cuts.get(ForecastJdbcRepository.cutKey(r.subject, prevGrade(r.grade), r.lang));
        if (r.prior == null) reasons.add("No STAAR score from last year");
        else if (prevCut != null && prevCut.approach() != null && r.prior < prevCut.approach()) reasons.add("Did not meet Approaches on last year's STAAR");
        if (reasons.isEmpty()) reasons.add("Close to the Approaches line; small changes decide the result");
        String action = r.att != null && r.att < 90 ? "Attendance check-in with the family; pair with small-group catch-up"
                : drop ? "Reteach recent units in a small group and recheck after the next quarter"
                : latest != null && latest < r.cut.approach() ? "Targeted small-group work on " + r.subject + " skills below grade level"
                : "Keep monitoring; practice grade-level items to lock in Approaches";
        String risk = riskOf(r);
        return new AtRiskStudent(r.localId, name, r.campus, f.campusNames.getOrDefault(r.campus, r.campus), r.grade, r.subject, risk,
                round1(r.pApp * 100), round1(r.pMeet * 100), first == null ? null : round1(first), latest == null ? null : round1(latest),
                fq, lq, r.att == null ? null : round1(r.att), reasons, action);
    }

    private static String riskOf(Row r) {
        return r.pApp < 0.35 ? "High" : r.pApp < 0.5 ? "Medium" : "Watch";
    }

    private AttendanceForecast attendance(Fitted f, String camp) {
        java.util.function.Predicate<String> inT = id -> camp == null || camp.equalsIgnoreCase(f.campusOfT.get(id));
        java.util.function.Predicate<String> inP = id -> camp == null || camp.equalsIgnoreCase(f.campusOfP.get(id));
        Double now = rate(f.attNow, inT), same = rate(f.attLySame, inP), fin = rate(f.attLyFinal, inP);
        Double proj = now != null && same != null && fin != null ? round1(now + (fin - same)) : null;
        double shift = same != null && fin != null ? fin - same : 0;
        int chronicNow = 0, chronicProj = 0, students = 0;
        for (Map.Entry<String, double[]> e : f.attNow.entrySet()) {
            if (!inT.test(e.getKey()) || e.getValue()[1] < 10) continue;
            students++;
            double r = (1 - e.getValue()[0] / e.getValue()[1]) * 100;
            if (r < 90) chronicNow++;
            if (r + shift < 90) chronicProj++;
        }
        List<AttendancePoint> pts = new ArrayList<>();
        int len = Math.max(f.qT.size(), f.qP.size());
        for (int i = 0; i < len; i++) {
            Double t = i < f.k ? rate(f.attByQuarterT.get(f.qT.get(i).code()), inT) : null;
            Double l = i < f.qP.size() ? rate(f.attByQuarterP.get(f.qP.get(i).code()), inP) : null;
            String lbl = i < f.qT.size() ? label(f.qT.get(i)) : label(f.qP.get(i));
            if (t != null || l != null) pts.add(new AttendancePoint(lbl, t, l));
        }
        return new AttendanceForecast(now, same, fin, proj, chronicNow, chronicProj, students, pts);
    }

    private static Double rate(Map<String, double[]> m, java.util.function.Predicate<String> keep) {
        if (m == null) return null;
        double abs = 0, mem = 0;
        for (Map.Entry<String, double[]> e : m.entrySet()) {
            if (!keep.test(e.getKey())) continue;
            abs += e.getValue()[0];
            mem += e.getValue()[1];
        }
        return mem <= 0 ? null : round1((1 - abs / mem) * 100);
    }

    // ───────────────────────────── helpers ─────────────────────────────

    private Overview empty(String status, String message, String yearLabel, String trainingLabel, String quarterCode) {
        return new Overview(status, message, yearLabel, trainingLabel, quarterCode, quarterCode, List.of(), null, List.of(), List.of(),
                List.of(), Map.of(), null, null, null);
    }

    private static int indexOf(List<Quarter> qs, String code) {
        for (int i = 0; i < qs.size(); i++) if (qs.get(i).code().equalsIgnoreCase(code == null ? "" : code)) return i;
        return -1;
    }

    private static String label(Quarter q) {
        return q.name() != null && !q.name().isBlank() ? q.name().trim() : q.code();
    }

    private static String prevGrade(String g) {
        try {
            return String.valueOf(Integer.parseInt(g) - 1);
        } catch (Exception e) {
            return g;
        }
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }
}

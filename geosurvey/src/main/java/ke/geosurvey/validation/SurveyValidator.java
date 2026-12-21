package ke.geosurvey.validation;

import ke.geosurvey.domain.SurveyPoint;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Dataset-level quality checks. Rules:
 * <ol>
 *   <li>DUPLICATE_ID: same point name used more than once (ERROR)</li>
 *   <li>DUPLICATE_POSITION: different ids at the same spot within tolerance (WARNING)</li>
 *   <li>NOT_RTK_FIXED: solution is not survey-grade (WARNING)</li>
 *   <li>POOR_PRECISION: hrms above the allowed maximum (ERROR)</li>
 *   <li>ELEVATION_RANGE: implausible elevation (ERROR)</li>
 *   <li>ELEVATION_OUTLIER: robust z-score above threshold, tested per feature code (WARNING);
 *       an ERROR when also beyond the gross threshold and more than 5 m from the group median</li>
 * </ol>
 */
public final class SurveyValidator {

    /** Tunable thresholds, with sensible survey defaults. */
    public record Config(
            double maxHrmsMetres,
            double duplicatePositionToleranceMetres,
            double minElevation,
            double maxElevation,
            double outlierZThreshold,
            int minPointsForOutlierTest,
            double grossOutlierZThreshold,
            double grossOutlierMinDeviationMetres) {

        public static Config defaults() {
            return new Config(0.05, 0.005, -500, 6000, 3.5, 10, 10.0, 5.0);
        }
    }

    private final Config config;

    public SurveyValidator() {
        this(Config.defaults());
    }

    public SurveyValidator(Config config) {
        this.config = config;
    }

    public List<ValidationIssue> validate(List<SurveyPoint> points) {
        List<ValidationIssue> issues = new ArrayList<>();
        checkDuplicateIds(points, issues);
        checkDuplicatePositions(points, issues);
        points.forEach(p -> checkPoint(p, issues));
        checkElevationOutliers(points, issues);
        return issues;
    }

    /** Points with no ERROR-level issue: safe to feed into computations. */
    public List<SurveyPoint> usablePoints(List<SurveyPoint> points) {
        var errorIds = validate(points).stream()
                .filter(i -> i.severity() == Severity.ERROR)
                .map(ValidationIssue::pointId)
                .collect(java.util.stream.Collectors.toSet());
        return points.stream().filter(p -> !errorIds.contains(p.id())).toList();
    }

    // ---------------------------------------------------------------- rules

    private void checkDuplicateIds(List<SurveyPoint> points, List<ValidationIssue> out) {
        Map<String, Long> counts = new HashMap<>();
        points.forEach(p -> counts.merge(p.id(), 1L, Long::sum));
        counts.entrySet().stream()
                .filter(e -> e.getValue() > 1)
                .forEach(e -> out.add(new ValidationIssue(e.getKey(), Severity.ERROR, "DUPLICATE_ID",
                        "Point id used " + e.getValue() + " times")));
    }

    /** Grid-bucket approach: O(n) instead of comparing every pair. */
    private void checkDuplicatePositions(List<SurveyPoint> points, List<ValidationIssue> out) {
        double tol = config.duplicatePositionToleranceMetres();
        Map<String, SurveyPoint> seen = new HashMap<>();
        for (SurveyPoint p : points) {
            String key = Math.round(p.easting() / tol) + ":" + Math.round(p.northing() / tol);
            SurveyPoint prior = seen.putIfAbsent(key, p);
            if (prior != null && !prior.id().equals(p.id())) {
                out.add(new ValidationIssue(p.id(), Severity.WARNING, "DUPLICATE_POSITION",
                        "Same position as point " + prior.id()));
            }
        }
    }

    private void checkPoint(SurveyPoint p, List<ValidationIssue> out) {
        if (!p.fix().isSurveyGrade()) {
            out.add(new ValidationIssue(p.id(), Severity.WARNING, "NOT_RTK_FIXED",
                    "Fix quality is " + p.fix()));
        }
        if (!Double.isNaN(p.hrms()) && p.hrms() > config.maxHrmsMetres()) {
            out.add(new ValidationIssue(p.id(), Severity.ERROR, "POOR_PRECISION",
                    "hrms %.3f m exceeds %.3f m".formatted(p.hrms(), config.maxHrmsMetres())));
        }
        if (p.elevation() < config.minElevation() || p.elevation() > config.maxElevation()) {
            out.add(new ValidationIssue(p.id(), Severity.ERROR, "ELEVATION_RANGE",
                    "Elevation %.2f m is outside %.0f..%.0f".formatted(
                            p.elevation(), config.minElevation(), config.maxElevation())));
        }
    }

    /**
     * Robust outlier test using median and MAD (median absolute deviation).
     * Unlike mean/stddev it is not distorted by the very outliers it hunts.
     */
    private void checkElevationOutliers(List<SurveyPoint> points, List<ValidationIssue> out) {
        // Per feature code: a pipeline legitimately falls with the terrain, so comparing
        // it against pond or embankment points would flag valid data.
        points.stream()
                .collect(java.util.stream.Collectors.groupingBy(SurveyPoint::code))
                .values()
                .forEach(group -> checkGroupOutliers(group, out));
    }

    private void checkGroupOutliers(List<SurveyPoint> points, List<ValidationIssue> out) {
        if (points.size() < config.minPointsForOutlierTest()) {
            return;
        }
        double median = median(points, SurveyPoint::elevation);
        double mad = median(points, p -> Math.abs(p.elevation() - median));
        if (mad == 0) {
            return;
        }
        for (SurveyPoint p : points) {
            double z = 0.6745 * (p.elevation() - median) / mad;
            if (Math.abs(z) > config.outlierZThreshold()) {
                // Gross blunder (statistically extreme AND metres away): exclude from measurements.
                // Anything milder stays a warning for the surveyor to judge.
                boolean gross = Math.abs(z) > config.grossOutlierZThreshold()
                        && Math.abs(p.elevation() - median) > config.grossOutlierMinDeviationMetres();
                out.add(new ValidationIssue(p.id(), gross ? Severity.ERROR : Severity.WARNING, "ELEVATION_OUTLIER",
                        "Robust z-score %.1f (elevation %.2f m, median %.2f m)".formatted(
                                z, p.elevation(), median)));
            }
        }
    }

    private static double median(List<SurveyPoint> points, ToDoubleFunction<SurveyPoint> f) {
        double[] v = points.stream().mapToDouble(f).sorted().toArray();
        int n = v.length;
        return n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2.0;
    }
}

package ke.geosurvey.validation;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.SurveyPoint;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SurveyValidatorTest {

    private final SurveyValidator validator = new SurveyValidator();

    private static SurveyPoint pt(String id, double e, double n, double z, FixQuality fix, double hrms) {
        return new SurveyPoint(id, "X", e, n, z, fix, hrms);
    }

    private static SurveyPoint good(String id, double e, double n, double z) {
        return pt(id, e, n, z, FixQuality.RTK_FIXED, 0.01);
    }

    private static boolean has(List<ValidationIssue> issues, String rule, String pointId) {
        return issues.stream().anyMatch(i -> i.rule().equals(rule) && i.pointId().equals(pointId));
    }

    @Test
    void cleanDataProducesNoIssues() {
        var issues = validator.validate(List.of(good("1", 0, 0, 100), good("2", 10, 10, 101)));
        assertTrue(issues.isEmpty());
    }

    @Test
    void duplicateIdIsAnError() {
        var issues = validator.validate(List.of(good("1", 0, 0, 100), good("1", 10, 10, 101)));
        assertTrue(has(issues, "DUPLICATE_ID", "1"));
        assertEquals(Severity.ERROR, issues.getFirst().severity());
    }

    @Test
    void duplicatePositionIsAWarning() {
        var issues = validator.validate(List.of(good("1", 5, 5, 100), good("2", 5.001, 5.001, 100)));
        assertTrue(has(issues, "DUPLICATE_POSITION", "2"));
    }

    @Test
    void floatSolutionIsFlagged() {
        var issues = validator.validate(List.of(pt("1", 0, 0, 100, FixQuality.RTK_FLOAT, 0.02)));
        assertTrue(has(issues, "NOT_RTK_FIXED", "1"));
    }

    @Test
    void poorPrecisionIsAnError() {
        var issues = validator.validate(List.of(pt("1", 0, 0, 100, FixQuality.RTK_FIXED, 0.20)));
        assertTrue(has(issues, "POOR_PRECISION", "1"));
    }

    @Test
    void missingHrmsIsNotFlagged() {
        var issues = validator.validate(List.of(pt("1", 0, 0, 100, FixQuality.RTK_FIXED, Double.NaN)));
        assertTrue(issues.isEmpty());
    }

    @Test
    void implausibleElevationIsAnError() {
        var issues = validator.validate(List.of(good("1", 0, 0, 99999)));
        assertTrue(has(issues, "ELEVATION_RANGE", "1"));
    }

    @Test
    void robustOutlierIsDetected() {
        List<SurveyPoint> pts = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            pts.add(good("p" + i, i * 10, 0, 1650 + (i % 3) * 0.05));
        }
        pts.add(good("spike", 500, 0, 1700));

        var issues = validator.validate(pts);

        assertTrue(has(issues, "ELEVATION_OUTLIER", "spike"));
        assertFalse(has(issues, "ELEVATION_OUTLIER", "p0"));
    }

    @Test
    void outlierTestIsPerFeatureCodeSoSlopingLinesAreNotFlagged() {
        List<SurveyPoint> pts = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            pts.add(new SurveyPoint("flat" + i, "POND", i, 0, 1650.0 + (i % 2) * 0.01, FixQuality.RTK_FIXED, 0.01));
        }
        for (int i = 0; i < 12; i++) {
            pts.add(new SurveyPoint("pipe" + i, "PIPE", i, 50, 1700 - i * 5.0, FixQuality.RTK_FIXED, 0.01));
        }

        var issues = validator.validate(pts);

        assertTrue(issues.stream().noneMatch(i -> i.rule().equals("ELEVATION_OUTLIER")));
    }

    @Test
    void grossBlundersAreErrorsButSmallBumpsOnlyWarn() {
        List<SurveyPoint> pts = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            pts.add(good("p" + i, i * 10, 0, 1650 + (i % 3) * 0.05));
        }
        pts.add(good("bump", 500, 0, 1651.0));   // 1 m: suspicious, plausibly real
        pts.add(good("blunder", 600, 0, 1735.0)); // 85 m: certainly a typo or multipath

        var issues = validator.validate(pts);

        assertTrue(issues.stream().anyMatch(i -> i.pointId().equals("bump") && i.severity() == Severity.WARNING));
        assertTrue(issues.stream().anyMatch(i -> i.pointId().equals("blunder") && i.severity() == Severity.ERROR));
        assertTrue(validator.usablePoints(pts).stream().noneMatch(p -> p.id().equals("blunder")));
        assertTrue(validator.usablePoints(pts).stream().anyMatch(p -> p.id().equals("bump")));
    }

    @Test
    void usablePointsExcludesErrorsButKeepsWarnings() {
        var fine = good("ok", 0, 0, 100);
        var floatSol = pt("float", 10, 10, 100, FixQuality.RTK_FLOAT, 0.02);
        var bad = pt("bad", 20, 20, 100, FixQuality.RTK_FIXED, 0.5);

        var usable = validator.usablePoints(List.of(fine, floatSol, bad));

        assertEquals(List.of(fine, floatSol), usable);
    }
}

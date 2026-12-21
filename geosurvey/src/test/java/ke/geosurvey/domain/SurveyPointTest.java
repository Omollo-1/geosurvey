package ke.geosurvey.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SurveyPointTest {

    private static SurveyPoint pt(String id, double e, double n, double z) {
        return new SurveyPoint(id, "emb", e, n, z, FixQuality.RTK_FIXED, 0.012);
    }

    @Test
    void codeIsNormalisedToUpperCase() {
        assertEquals("EMB", pt("1", 0, 0, 0).code());
    }

    @Test
    void blankIdIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> pt("  ", 0, 0, 0));
    }

    @Test
    void distance2DUsesPythagoras() {
        assertEquals(5.0, pt("a", 0, 0, 0).distance2D(pt("b", 3, 4, 100)), 1e-9);
    }

    @Test
    void distance3DIncludesElevation() {
        assertEquals(Math.sqrt(3 * 3 + 4 * 4 + 12 * 12),
                pt("a", 0, 0, 0).distance3D(pt("b", 3, 4, 12)), 1e-9);
    }

    @Test
    void recordsHaveValueEquality() {
        assertEquals(pt("a", 1, 2, 3), pt("a", 1, 2, 3));
    }
}

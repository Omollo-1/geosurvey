package ke.geosurvey.compute;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.geometry.Geometry2D;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VolumeCalculatorTest {

    private static SurveyPoint pt(double e, double n, double z) {
        return new SurveyPoint("p" + e + "_" + n, "X", e, n, z, FixQuality.RTK_FIXED, 0.01);
    }

    private static final List<SurveyPoint> SQUARE_10 =
            List.of(pt(0, 0, 10), pt(10, 0, 10), pt(10, 10, 10), pt(0, 10, 10));

    @Test
    void flatGroundAboveDesignIsAllCut() {
        var r = VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10, 8.0, 1.0);
        assertEquals(200.0, r.cutM3(), 1e-6);
        assertEquals(0.0, r.fillM3(), 1e-6);
        assertEquals(200.0, r.netM3(), 1e-6);
        assertEquals(100.0, r.areaM2(), 1e-9);
        assertEquals(100, r.cells());
    }

    @Test
    void flatGroundBelowDesignIsAllFill() {
        var r = VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10, 12.0, 1.0);
        assertEquals(0.0, r.cutM3(), 1e-6);
        assertEquals(200.0, r.fillM3(), 1e-6);
        assertEquals(-200.0, r.netM3(), 1e-6);
    }

    @Test
    void onlyCellsInsideTheBoundaryCount() {
        // Right triangle half the area of the 10x10 square
        var tri = List.of(pt(0, 0, 10), pt(10, 0, 10), pt(0, 10, 10));
        var r = VolumeCalculator.gridVolume(SQUARE_10, tri, 9.0, 0.5);
        assertEquals(50.0, r.areaM2(), 3.0);
        assertEquals(r.areaM2() * 1.0, r.cutM3(), 1e-6);
    }

    @Test
    void cutAndFillBalanceAcrossASlope() {
        // Ground rises from z=0 at west to z=10 at east: design 5 splits it evenly
        var ground = List.of(pt(0, 0, 0), pt(0, 10, 0), pt(10, 0, 10), pt(10, 10, 10),
                pt(5, 0, 5), pt(5, 10, 5), pt(5, 5, 5), pt(0, 5, 0), pt(10, 5, 10));
        var r = VolumeCalculator.gridVolume(ground, SQUARE_10, 5.0, 1.0);
        assertTrue(r.cutM3() > 100 && r.fillM3() > 100);
        assertEquals(r.cutM3(), r.fillM3(), 0.05 * r.cutM3());
    }

    @Test
    void distantTerrainDoesNotBleedIntoTheInterpolation() {
        List<SurveyPoint> surface = new java.util.ArrayList<>(SQUARE_10); // ground at z=10 inside the boundary
        for (int i = 0; i < 1000; i++) {
            surface.add(pt(5_000 + i, 5_000, 100)); // a hill, 5 km away
        }
        var r = VolumeCalculator.gridVolume(surface, SQUARE_10, 8.0, 1.0);
        assertEquals(200.0, r.cutM3(), 1e-6); // exactly 100 cells x 2 m: the hill had no influence
    }

    @Test
    void fallsBackToAllPointsWhenFewAreNearby() {
        // Boundary has no surveyed points near it, but the survey does cover the area
        var far = List.of(pt(100, 100, 10), pt(110, 100, 10), pt(100, 110, 10), pt(110, 110, 10));
        var r = VolumeCalculator.gridVolume(far, SQUARE_10, 8.0, 1.0);
        assertEquals(200.0, r.cutM3(), 1e-6);
    }

    @Test
    void resultIsDeterministicDespiteParallelRows() {
        var a = VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10, 8.0, 0.25);
        var b = VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10, 8.0, 0.25);
        assertEquals(a.cutM3(), b.cutM3(), 1e-9);
        assertEquals(a.cells(), b.cells());
    }

    @Test
    void absurdGridsAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10, 8.0, 0.001));
    }

    @Test
    void badInputsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10, 8.0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> VolumeCalculator.gridVolume(SQUARE_10.subList(0, 2), SQUARE_10, 8.0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> VolumeCalculator.gridVolume(SQUARE_10, SQUARE_10.subList(0, 2), 8.0, 1));
    }

    @Test
    void endAreaMethod() {
        assertEquals(75.0, VolumeCalculator.endAreaVolume(List.of(10.0, 20.0), 5.0), 1e-9);
        assertEquals(75.0 + 125.0, VolumeCalculator.endAreaVolume(List.of(10.0, 20.0, 30.0), 5.0), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> VolumeCalculator.endAreaVolume(List.of(10.0), 5.0));
    }

    @Test
    void pointInPolygon() {
        assertTrue(Geometry2D.contains(SQUARE_10, 5, 5));
        assertFalse(Geometry2D.contains(SQUARE_10, 11, 5));
        assertFalse(Geometry2D.contains(SQUARE_10, 5, -0.1));
        var concave = List.of(pt(0, 0, 0), pt(10, 0, 0), pt(10, 10, 0), pt(5, 4, 0), pt(0, 10, 0));
        assertFalse(Geometry2D.contains(concave, 5, 8)); // inside the notch
        assertTrue(Geometry2D.contains(concave, 5, 2));
    }
}

package ke.geosurvey.geometry;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.SurveyPoint;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Geometry2DTest {

    private static SurveyPoint pt(double e, double n, double z) {
        return new SurveyPoint("p", "X", e, n, z, FixQuality.RTK_FIXED, 0.01);
    }

    @Test
    void squareAreaAndPerimeter() {
        var sq = List.of(pt(0, 0, 0), pt(10, 0, 0), pt(10, 10, 0), pt(0, 10, 0));
        assertEquals(100.0, Geometry2D.area(sq), 1e-9);
        assertEquals(40.0, Geometry2D.perimeter(sq), 1e-9);
    }

    @Test
    void areaIsIndependentOfDirection() {
        var cw = List.of(pt(0, 0, 0), pt(0, 10, 0), pt(10, 10, 0), pt(10, 0, 0));
        assertEquals(100.0, Geometry2D.area(cw), 1e-9);
    }

    @Test
    void areaKeepsPrecisionAtUtmMagnitudes() {
        double e0 = 250_000.123;
        double n0 = 9_900_000.456;
        var rect = List.of(pt(e0, n0, 0), pt(e0 + 20, n0, 0), pt(e0 + 20, n0 + 5, 0), pt(e0, n0 + 5, 0));
        assertEquals(100.0, Geometry2D.area(rect), 1e-6);
    }

    @Test
    void polygonNeedsThreePoints() {
        assertThrows(IllegalArgumentException.class, () -> Geometry2D.area(List.of(pt(0, 0, 0), pt(1, 1, 0))));
    }

    @Test
    void lineLengths() {
        var line = List.of(pt(0, 0, 0), pt(3, 4, 0), pt(3, 4, 12));
        assertEquals(5.0, Geometry2D.length2D(line), 1e-9);
        assertEquals(5.0 + 12.0, Geometry2D.length3D(line), 1e-9);
    }

    @Test
    void gradePercent() {
        assertEquals(10.0, Geometry2D.gradePercent(pt(0, 0, 100), pt(100, 0, 110)), 1e-9);
        assertEquals(-5.0, Geometry2D.gradePercent(pt(0, 0, 100), pt(0, 100, 95)), 1e-9);
    }

    @Test
    void gradeBetweenCoincidentPointsFails() {
        assertThrows(IllegalArgumentException.class,
                () -> Geometry2D.gradePercent(pt(1, 1, 0), pt(1, 1, 5)));
    }
}

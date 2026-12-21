package ke.geosurvey.geometry;

import ke.geosurvey.domain.SurveyPoint;

import java.util.List;

/**
 * Plane-surveying computations on projected coordinates (metres).
 * Valid for UTM / local grids. Do NOT feed it lat/lon degrees.
 */
public final class Geometry2D {

    private Geometry2D() { }

    /** Length of an open polyline through the points in order (horizontal). */
    public static double length2D(List<SurveyPoint> line) {
        double total = 0;
        for (int i = 1; i < line.size(); i++) {
            total += line.get(i - 1).distance2D(line.get(i));
        }
        return total;
    }

    /** Slope length of an open polyline (uses elevation too). */
    public static double length3D(List<SurveyPoint> line) {
        double total = 0;
        for (int i = 1; i < line.size(); i++) {
            total += line.get(i - 1).distance3D(line.get(i));
        }
        return total;
    }

    /** Perimeter of a closed ring; the closing edge is added automatically. */
    public static double perimeter(List<SurveyPoint> ring) {
        requireRing(ring);
        return length2D(ring) + ring.getLast().distance2D(ring.getFirst());
    }

    /**
     * Area of a simple polygon by the shoelace (Gauss) formula, in square metres.
     * Vertices must be in boundary order (either direction). Coordinates are
     * shifted to the first vertex to avoid precision loss with large UTM values.
     */
    public static double area(List<SurveyPoint> ring) {
        requireRing(ring);
        double x0 = ring.getFirst().easting();
        double y0 = ring.getFirst().northing();
        double sum = 0;
        int n = ring.size();
        for (int i = 0; i < n; i++) {
            SurveyPoint a = ring.get(i);
            SurveyPoint b = ring.get((i + 1) % n);
            sum += (a.easting() - x0) * (b.northing() - y0)
                 - (b.easting() - x0) * (a.northing() - y0);
        }
        return Math.abs(sum) / 2.0;
    }

    /** Ray-casting point-in-polygon test (boundary points count as undefined). */
    public static boolean contains(List<SurveyPoint> ring, double easting, double northing) {
        boolean inside = false;
        for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
            SurveyPoint a = ring.get(i);
            SurveyPoint b = ring.get(j);
            if ((a.northing() > northing) != (b.northing() > northing)
                    && easting < (b.easting() - a.easting()) * (northing - a.northing())
                            / (b.northing() - a.northing()) + a.easting()) {
                inside = !inside;
            }
        }
        return inside;
    }

    /** Grade between two points as a percentage (rise / run * 100). */
    public static double gradePercent(SurveyPoint from, SurveyPoint to) {
        double run = from.distance2D(to);
        if (run == 0) {
            throw new IllegalArgumentException("Points are at the same horizontal position");
        }
        return (to.elevation() - from.elevation()) / run * 100.0;
    }

    private static void requireRing(List<SurveyPoint> ring) {
        if (ring.size() < 3) {
            throw new IllegalArgumentException("A polygon needs at least 3 points, got " + ring.size());
        }
    }
}

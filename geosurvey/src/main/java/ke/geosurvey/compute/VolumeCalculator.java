package ke.geosurvey.compute;

import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.geometry.Geometry2D;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Earthwork volumes.
 *
 * <b>Grid method:</b> the area inside a boundary polygon is cut into square cells.
 * The ground elevation at each cell centre is interpolated from the surveyed points
 * (inverse-distance weighting over the nearest points) and compared with a flat
 * design level. Ground above design is CUT, below is FILL.
 * Only points within a margin of the boundary are used for interpolation.
 * Accuracy is limited by point density and by treating boundary cells as all-in or
 * all-out, so shrink the cell size and check that the result stabilises.
 * Cost is (cells x nearby points); a spatial index (k-d tree) would be the next step
 * for very dense surveys.
 *
 * <b>End-area method:</b> for cross-sections at a constant spacing.
 *
 * Rows are processed in parallel; the result is deterministic.
 */
public final class VolumeCalculator {

    public static final int MAX_CELLS = 4_000_000;
    private static final int NEIGHBOURS = 8;

    private VolumeCalculator() { }

    public record VolumeResult(
            double cutM3,
            double fillM3,
            double netM3,
            double areaM2,
            int cells,
            double designElevation,
            double cellSizeM) {
    }

    public static VolumeResult gridVolume(
            List<SurveyPoint> surface, List<SurveyPoint> boundary, double designElevation, double cellSize) {

        if (surface.size() < 3) {
            throw new IllegalArgumentException("Need at least 3 surface points, got " + surface.size());
        }
        if (boundary.size() < 3) {
            throw new IllegalArgumentException("Boundary needs at least 3 points");
        }
        if (!(cellSize > 0) || Double.isInfinite(cellSize)) {
            throw new IllegalArgumentException("Cell size must be a positive number");
        }

        double minE = boundary.stream().mapToDouble(SurveyPoint::easting).min().orElseThrow();
        double maxE = boundary.stream().mapToDouble(SurveyPoint::easting).max().orElseThrow();
        double minN = boundary.stream().mapToDouble(SurveyPoint::northing).min().orElseThrow();
        double maxN = boundary.stream().mapToDouble(SurveyPoint::northing).max().orElseThrow();

        long nx = (long) Math.ceil((maxE - minE) / cellSize);
        long ny = (long) Math.ceil((maxN - minN) / cellSize);
        if (nx * ny > MAX_CELLS) {
            throw new IllegalArgumentException("Grid would have " + (nx * ny)
                    + " cells (limit " + MAX_CELLS + "). Increase the cell size.");
        }

        // Only points near the boundary describe the ground inside it. Using the whole survey
        // would be slow (cost grows with points x cells) and would let distant terrain bleed
        // into the interpolation. Fall back to everything if too few points are nearby.
        double margin = Math.max(5 * cellSize, 0.25 * Math.max(maxE - minE, maxN - minN));
        List<SurveyPoint> nearby = surface.stream()
                .filter(p -> p.easting() >= minE - margin && p.easting() <= maxE + margin
                        && p.northing() >= minN - margin && p.northing() <= maxN + margin)
                .toList();
        List<SurveyPoint> used = nearby.size() >= 3 ? nearby : surface;

        double[] sx = used.stream().mapToDouble(SurveyPoint::easting).toArray();
        double[] sy = used.stream().mapToDouble(SurveyPoint::northing).toArray();
        double[] sz = used.stream().mapToDouble(SurveyPoint::elevation).toArray();

        double[] total = IntStream.range(0, (int) ny).parallel()
                .mapToObj(j -> row(j, (int) nx, minE, minN, cellSize, boundary, sx, sy, sz, designElevation))
                .reduce(new double[3], (a, b) -> new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]});

        double cellArea = cellSize * cellSize;
        double cut = total[0] * cellArea;
        double fill = total[1] * cellArea;
        int cells = (int) total[2];
        return new VolumeResult(cut, fill, cut - fill, cells * cellArea, cells, designElevation, cellSize);
    }

    /** Average end-area volume for equally spaced cross-section areas (m2) and spacing (m). */
    public static double endAreaVolume(List<Double> sectionAreas, double spacing) {
        if (sectionAreas.size() < 2) {
            throw new IllegalArgumentException("Need at least 2 cross-sections");
        }
        double sum = 0;
        for (int i = 1; i < sectionAreas.size(); i++) {
            sum += (sectionAreas.get(i - 1) + sectionAreas.get(i)) / 2.0 * spacing;
        }
        return sum;
    }

    // {cutSum, fillSum, cellCount} for one row of cells (still in metres of dz, not volume)
    private static double[] row(int j, int nx, double minE, double minN, double cell,
                                List<SurveyPoint> boundary, double[] sx, double[] sy, double[] sz,
                                double design) {
        double cut = 0;
        double fill = 0;
        int cells = 0;
        double n = minN + (j + 0.5) * cell;
        for (int i = 0; i < nx; i++) {
            double e = minE + (i + 0.5) * cell;
            if (!Geometry2D.contains(boundary, e, n)) {
                continue;
            }
            double dz = idw(e, n, sx, sy, sz) - design;
            if (dz > 0) {
                cut += dz;
            } else {
                fill -= dz;
            }
            cells++;
        }
        return new double[] {cut, fill, cells};
    }

    /** Inverse-distance-squared weighting over the k nearest points. */
    static double idw(double e, double n, double[] sx, double[] sy, double[] sz) {
        int k = Math.min(NEIGHBOURS, sx.length);
        double[] bestD = new double[k];
        int[] bestI = new int[k];
        java.util.Arrays.fill(bestD, Double.POSITIVE_INFINITY);

        for (int i = 0; i < sx.length; i++) {
            double de = sx[i] - e;
            double dn = sy[i] - n;
            double d2 = de * de + dn * dn;
            if (d2 < bestD[k - 1]) {
                int pos = k - 1;
                while (pos > 0 && bestD[pos - 1] > d2) {
                    bestD[pos] = bestD[pos - 1];
                    bestI[pos] = bestI[pos - 1];
                    pos--;
                }
                bestD[pos] = d2;
                bestI[pos] = i;
            }
        }
        if (bestD[0] < 1e-12) {
            return sz[bestI[0]];
        }
        double wSum = 0;
        double zSum = 0;
        for (int m = 0; m < k; m++) {
            double w = 1.0 / bestD[m];
            wSum += w;
            zSum += w * sz[bestI[m]];
        }
        return zSum / wSum;
    }
}

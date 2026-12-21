package ke.geosurvey.domain;

import java.util.Objects;

/**
 * One surveyed point in a projected coordinate system (e.g. UTM 37S / Arc 1960).
 * Immutable by design: a record gives equals/hashCode/toString for free.
 *
 * @param id        point name as recorded in the field
 * @param code      feature code (e.g. "SPILL", "EMB", "PIPE"); never null, may be empty
 * @param easting   metres
 * @param northing  metres
 * @param elevation metres
 * @param fix       GNSS solution quality
 * @param hrms      horizontal precision estimate in metres (NaN if not recorded)
 */
public record SurveyPoint(
        String id,
        String code,
        double easting,
        double northing,
        double elevation,
        FixQuality fix,
        double hrms) {

    public SurveyPoint {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("Point id must not be blank");
        }
        code = code == null ? "" : code.trim().toUpperCase();
        fix = fix == null ? FixQuality.UNKNOWN : fix;
    }

    /** Horizontal distance to another point, in metres. */
    public double distance2D(SurveyPoint other) {
        return Math.hypot(easting - other.easting, northing - other.northing);
    }

    /** Slope distance (3D) to another point, in metres. */
    public double distance3D(SurveyPoint other) {
        double dz = elevation - other.elevation;
        double d2 = distance2D(other);
        return Math.sqrt(d2 * d2 + dz * dz);
    }
}

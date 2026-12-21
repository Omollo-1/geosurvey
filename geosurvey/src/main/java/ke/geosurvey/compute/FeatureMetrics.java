package ke.geosurvey.compute;

import ke.geosurvey.domain.GeometryType;

/**
 * Measured properties of one feature (or one group of standalone points).
 * Fields that do not apply to the geometry type are null.
 */
public record FeatureMetrics(
        String code,
        GeometryType type,
        int pointCount,
        Double lengthM,
        Double length3dM,
        Double areaM2,
        Double perimeterM) {
}

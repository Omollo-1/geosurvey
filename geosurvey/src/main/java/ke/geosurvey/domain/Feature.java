package ke.geosurvey.domain;

import java.util.List;

/**
 * A surveyed feature built from coded points: a standalone point, a polyline or a
 * closed polygon. Sealed so every {@code switch} over features is checked by the
 * compiler: adding a new geometry type breaks every place that must handle it.
 */
public sealed interface Feature permits Feature.PointFeature, Feature.LineFeature, Feature.PolygonFeature {

    String code();

    GeometryType type();

    List<SurveyPoint> vertices();

    record PointFeature(String code, SurveyPoint point) implements Feature {
        @Override
        public GeometryType type() {
            return GeometryType.POINT;
        }

        @Override
        public List<SurveyPoint> vertices() {
            return List.of(point);
        }
    }

    record LineFeature(String code, List<SurveyPoint> vertices) implements Feature {
        public LineFeature {
            if (vertices.size() < 2) {
                throw new IllegalArgumentException("A line needs at least 2 points");
            }
            vertices = List.copyOf(vertices);
        }

        @Override
        public GeometryType type() {
            return GeometryType.LINE;
        }
    }

    record PolygonFeature(String code, List<SurveyPoint> vertices) implements Feature {
        public PolygonFeature {
            if (vertices.size() < 3) {
                throw new IllegalArgumentException("A polygon needs at least 3 points");
            }
            vertices = List.copyOf(vertices);
        }

        @Override
        public GeometryType type() {
            return GeometryType.POLYGON;
        }
    }
}

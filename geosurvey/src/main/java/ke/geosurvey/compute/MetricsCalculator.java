package ke.geosurvey.compute;

import ke.geosurvey.domain.Feature;
import ke.geosurvey.domain.GeometryType;
import ke.geosurvey.geometry.Geometry2D;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MetricsCalculator {

    private MetricsCalculator() { }

    public static List<FeatureMetrics> compute(List<Feature> features) {
        List<FeatureMetrics> out = new ArrayList<>();
        Map<String, Integer> standalone = new LinkedHashMap<>();

        for (Feature f : features) {
            switch (f) {
                case Feature.PolygonFeature poly -> out.add(new FeatureMetrics(
                        poly.code(), GeometryType.POLYGON, poly.vertices().size(),
                        null, null, Geometry2D.area(poly.vertices()), Geometry2D.perimeter(poly.vertices())));
                case Feature.LineFeature line -> out.add(new FeatureMetrics(
                        line.code(), GeometryType.LINE, line.vertices().size(),
                        Geometry2D.length2D(line.vertices()), Geometry2D.length3D(line.vertices()), null, null));
                case Feature.PointFeature pt -> standalone.merge(pt.code(), 1, Integer::sum);
            }
        }
        standalone.forEach((code, n) ->
                out.add(new FeatureMetrics(code, GeometryType.POINT, n, null, null, null, null)));
        return out;
    }
}

package ke.geosurvey.compute;

import ke.geosurvey.domain.Feature;
import ke.geosurvey.domain.GeometryType;
import ke.geosurvey.domain.SurveyPoint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Factory that turns coded points into features. Points are grouped by code in
 * the order of first appearance; within a group, survey order is preserved,
 * which is what defines the vertex order of lines and polygons.
 *
 * A group that is too small for its geometry (a "polygon" with 2 points) degrades
 * to individual points rather than failing the whole survey.
 */
public final class FeatureBuilder {

    private FeatureBuilder() { }

    public static List<Feature> build(List<SurveyPoint> points, CodeRules rules) {
        Map<String, List<SurveyPoint>> byCode = new LinkedHashMap<>();
        for (SurveyPoint p : points) {
            byCode.computeIfAbsent(p.code(), k -> new ArrayList<>()).add(p);
        }

        List<Feature> features = new ArrayList<>();
        byCode.forEach((code, group) -> {
            GeometryType wanted = code.isEmpty() ? GeometryType.POINT : rules.typeFor(code);
            if (wanted == GeometryType.POLYGON && group.size() >= 3) {
                features.add(new Feature.PolygonFeature(code, group));
            } else if (wanted == GeometryType.LINE && group.size() >= 2) {
                features.add(new Feature.LineFeature(code, group));
            } else {
                group.forEach(p -> features.add(new Feature.PointFeature(code, p)));
            }
        });
        return features;
    }
}

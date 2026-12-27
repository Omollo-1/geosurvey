package ke.geosurvey.compute;

import ke.geosurvey.domain.Feature;
import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.GeometryType;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.ingest.SurveyCsvParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FeatureBuilderTest {

    private static SurveyPoint pt(String id, String code, double e, double n) {
        return new SurveyPoint(id, code, e, n, 100, FixQuality.RTK_FIXED, 0.01);
    }

    @Test
    void defaultRulesBuildPolygonLineAndPoints() {
        List<SurveyPoint> pts = new ArrayList<>();
        pts.add(pt("1", "POND", 0, 0));
        pts.add(pt("2", "POND", 10, 0));
        pts.add(pt("3", "POND", 10, 10));
        pts.add(pt("4", "PIPE", 0, 20));
        pts.add(pt("5", "PIPE", 5, 25));
        pts.add(pt("6", "TREE", 50, 50));

        List<Feature> f = FeatureBuilder.build(pts, CodeRules.defaults());

        assertEquals(3, f.size());
        assertEquals(GeometryType.POLYGON, f.get(0).type());
        assertEquals(GeometryType.LINE, f.get(1).type());
        assertEquals(GeometryType.POINT, f.get(2).type());
        assertEquals("1", f.get(0).vertices().getFirst().id());
    }

    @Test
    void fishPondDefaultsToPolygon() {
        List<SurveyPoint> pts = List.of(
                pt("1", "FISH POND", 0, 0),
                pt("2", "FISH POND", 10, 0),
                pt("3", "FISH POND", 10, 10));

        List<Feature> features = FeatureBuilder.build(pts, CodeRules.defaults());

        assertEquals(1, features.size());
        assertEquals(GeometryType.POLYGON, features.getFirst().type());
        assertEquals("FISH POND", features.getFirst().code());
    }

    @Test
    void marikiRoadWaterAndPipelineCodesBuildOrderedLines() throws IOException {
        var parsed = new SurveyCsvParser().parse(Path.of("sample-data", "MARIKI_labelled.csv"));
        assertTrue(parsed.rejected().isEmpty());

        List<Feature> features = FeatureBuilder.build(parsed.points(), CodeRules.defaults());
        for (String code : List.of("ROAD", "WATER LINE", "WATER LINE/PAPYRUS",
                "PROPOSED PIPELINE", "EMBANKMENT ROAD")) {
            List<String> expectedIds = parsed.points().stream()
                    .filter(point -> point.code().equals(code))
                    .map(SurveyPoint::id)
                    .toList();
            Feature line = features.stream()
                    .filter(feature -> feature.code().equals(code))
                    .findFirst()
                    .orElseThrow();

            assertEquals(GeometryType.LINE, line.type(), code);
            assertEquals(expectedIds, line.vertices().stream().map(SurveyPoint::id).toList(), code);
        }
    }

    @Test
    void undersizedGroupsDegradeToPoints() {
        var f = FeatureBuilder.build(
                List.of(pt("1", "POND", 0, 0), pt("2", "POND", 1, 1), pt("3", "PIPE", 5, 5)),
                CodeRules.defaults());
        assertEquals(3, f.size());
        assertTrue(f.stream().allMatch(x -> x.type() == GeometryType.POINT));
    }

    @Test
    void customRulesOverrideDefaults() {
        CodeRules rules = CodeRules.parse("pipe:polygon, tree:line");
        assertEquals(GeometryType.POLYGON, rules.typeFor("PIPE"));
        assertEquals(GeometryType.LINE, rules.typeFor("TREE"));
        assertEquals(GeometryType.POLYGON, rules.typeFor("POND"));
        assertEquals("PIPE:POLYGON,TREE:LINE", rules.toSpec());
    }

    @Test
    void badRuleSpecsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> CodeRules.parse("POND"));
        assertThrows(IllegalArgumentException.class, () -> CodeRules.parse("POND:CIRCLE"));
        assertThrows(IllegalArgumentException.class, () -> CodeRules.parse(":LINE"));
    }

    @Test
    void uncodedPointsStayPoints() {
        var f = FeatureBuilder.build(List.of(pt("1", "", 0, 0), pt("2", "", 1, 1)), CodeRules.defaults());
        assertEquals(2, f.size());
    }

    @Test
    void metricsMatchHandCalculation() {
        List<SurveyPoint> pts = List.of(
                pt("1", "POND", 0, 0), pt("2", "POND", 40, 0), pt("3", "POND", 40, 30), pt("4", "POND", 0, 30),
                pt("5", "PIPE", 0, 100), pt("6", "PIPE", 30, 140),
                pt("7", "TREE", 9, 9), pt("8", "TREE", 8, 8));

        var metrics = MetricsCalculator.compute(FeatureBuilder.build(pts, CodeRules.defaults()));

        assertEquals(3, metrics.size());
        FeatureMetrics pond = metrics.get(0);
        assertEquals(1200.0, pond.areaM2(), 1e-9);
        assertEquals(140.0, pond.perimeterM(), 1e-9);
        assertNull(pond.lengthM());
        FeatureMetrics pipe = metrics.get(1);
        assertEquals(50.0, pipe.lengthM(), 1e-9);
        assertNull(pipe.areaM2());
        FeatureMetrics trees = metrics.get(2);
        assertEquals(2, trees.pointCount());
        assertEquals(GeometryType.POINT, trees.type());
    }
}

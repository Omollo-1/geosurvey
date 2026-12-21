package ke.geosurvey.export;

import ke.geosurvey.compute.CodeRules;
import ke.geosurvey.compute.FeatureBuilder;
import ke.geosurvey.compute.MetricsCalculator;
import ke.geosurvey.domain.Feature;
import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.domain.SurveyStatus;
import ke.geosurvey.geometry.UtmProjection;
import ke.geosurvey.json.Json;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.ValidationIssue;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ExportTest {

    private static Survey survey(String name) {
        return new Survey(UUID.randomUUID(), name, "proj", 32737, "", SurveyStatus.READY,
                Instant.parse("2026-12-20T10:00:00Z"), "jerry", 4, 0, "ok");
    }

    private static SurveyPoint utm(String id, String code, double lat, double lon, double z) {
        double[] en = UtmProjection.toUtm(37, true, lat, lon);
        return new SurveyPoint(id, code, en[0], en[1], z, FixQuality.RTK_FIXED, 0.01);
    }

    // clockwise on the map: SW -> NW -> NE -> SE
    private static List<SurveyPoint> clockwisePond() {
        return List.of(
                utm("1", "POND", -1.3000, 36.8000, 1650),
                utm("2", "POND", -1.2990, 36.8000, 1650),
                utm("3", "POND", -1.2990, 36.8010, 1650),
                utm("4", "POND", -1.3000, 36.8010, 1650));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> geoJson(List<SurveyPoint> pts, boolean vertices) {
        List<Feature> f = FeatureBuilder.build(pts, CodeRules.defaults());
        Object parsed = Json.parse(Json.write(GeoJsonWriter.featureCollection(survey("s"), f, vertices)));
        return (Map<String, Object>) parsed;
    }

    @Test
    @SuppressWarnings("unchecked")
    void polygonIsClosedCounterClockwiseAndInLonLat() {
        Map<String, Object> fc = geoJson(clockwisePond(), false);
        assertEquals("FeatureCollection", fc.get("type"));
        List<Object> features = (List<Object>) fc.get("features");
        assertEquals(1, features.size());

        Map<String, Object> geom = (Map<String, Object>) ((Map<String, Object>) features.getFirst()).get("geometry");
        assertEquals("Polygon", geom.get("type"));
        List<List<Double>> ring = ((List<List<List<Double>>>) geom.get("coordinates")).getFirst();

        assertEquals(5, ring.size());                       // 4 vertices + closing point
        assertEquals(ring.getFirst(), ring.getLast());      // closed
        assertEquals(36.8, ring.stream().mapToDouble(c -> c.get(0)).min().orElseThrow(), 1e-7);  // lon first
        assertEquals(-1.3, ring.stream().mapToDouble(c -> c.get(1)).min().orElseThrow(), 1e-7);  // then lat

        double twiceArea = 0;
        for (int i = 0; i < ring.size() - 1; i++) {
            twiceArea += ring.get(i).get(0) * ring.get(i + 1).get(1) - ring.get(i + 1).get(0) * ring.get(i).get(1);
        }
        assertTrue(twiceArea > 0, "RFC 7946 exterior rings must be counter-clockwise");
    }

    @Test
    @SuppressWarnings("unchecked")
    void propertiesCarryMeasurementsAndBboxIsPresent() {
        Map<String, Object> fc = geoJson(clockwisePond(), true);
        List<Object> features = (List<Object>) fc.get("features");
        assertEquals(5, features.size()); // polygon + 4 vertex points

        Map<String, Object> props = (Map<String, Object>) ((Map<String, Object>) features.getFirst()).get("properties");
        assertEquals("POND", props.get("code"));
        double area = (Double) props.get("areaM2");
        assertTrue(area > 11_000 && area < 13_000, "about 110m x 111m, got " + area);

        List<Double> bbox = (List<Double>) fc.get("bbox");
        assertEquals(4, bbox.size());
        assertEquals(36.8, bbox.get(0), 1e-7);
        assertEquals(-1.3, bbox.get(1), 1e-7);
    }

    @Test
    @SuppressWarnings("unchecked")
    void linesAndStandalonePointsBecomeTheRightGeometries() {
        List<SurveyPoint> pts = new ArrayList<>();
        pts.add(utm("1", "PIPE", -1.30, 36.80, 100));
        pts.add(utm("2", "PIPE", -1.31, 36.81, 90));
        pts.add(utm("3", "TREE", -1.32, 36.82, 80));
        Map<String, Object> fc = geoJson(pts, false);
        List<Object> features = (List<Object>) fc.get("features");
        assertEquals(2, features.size());
        assertEquals("LineString", ((Map<String, Object>) ((Map<String, Object>) features.get(0)).get("geometry")).get("type"));
        assertEquals("Point", ((Map<String, Object>) ((Map<String, Object>) features.get(1)).get("geometry")).get("type"));
    }

    @Test
    void emptyFeatureListGivesAValidCollectionWithoutBbox() {
        Map<String, Object> fc = GeoJsonWriter.featureCollection(survey("s"), List.of(), true);
        assertEquals(0, ((List<?>) fc.get("features")).size());
        assertFalse(fc.containsKey("bbox"));
    }

    @Test
    void csvQuotesCommasAndNeutralisesFormulas() {
        var pts = List.of(
                new SurveyPoint("A,1", "X", 1, 2, 3, FixQuality.RTK_FIXED, Double.NaN),
                new SurveyPoint("=HYPERLINK(\"http://evil\")", "+cmd", 1, 2, 3, FixQuality.DGPS, 0.02));
        String csv = CsvExporter.points(pts);
        String[] lines = csv.split("\r\n");
        assertEquals("Point,Code,Easting,Northing,Elevation,Fix,HRMS", lines[0]);
        assertEquals("\"A,1\",X,1.000,2.000,3.000,RTK_FIXED,", lines[1]);
        assertTrue(lines[2].startsWith("\"'=HYPERLINK(\"\"http://evil\"\")\",'+CMD"), lines[2]);
    }

    @Test
    void csvRoundTripsThroughTheParser() throws Exception {
        var pts = List.of(new SurveyPoint("P1", "POND", 250000.123, 9900000.456, 1650.25, FixQuality.RTK_FIXED, 0.011));
        var parsed = new ke.geosurvey.ingest.SurveyCsvParser()
                .parse(new java.io.StringReader(CsvExporter.points(pts)));
        assertEquals(pts, parsed.points());
    }

    @Test
    void reportEscapesEveryUserControlledValue() {
        Survey s = survey("<script>alert(1)</script>");
        var pts = List.of(
                new SurveyPoint("<img src=x onerror=alert(1)>", "<b>", 0, 0, 0, FixQuality.RTK_FIXED, 0.01));
        var issues = List.of(new ValidationIssue("<img src=x onerror=alert(1)>", Severity.ERROR, "R", "bad <i>input</i>"));
        String html = HtmlReport.render(s, MetricsCalculator.compute(
                FeatureBuilder.build(pts, CodeRules.defaults())), issues);

        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<img"));
        assertFalse(html.contains("<b>"));
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertTrue(html.contains("1 errors, 0 warnings"));
    }

    @Test
    void reportShowsMeasurementsWithUnits() {
        var pts = List.of(
                new SurveyPoint("1", "POND", 0, 0, 0, FixQuality.RTK_FIXED, 0.01),
                new SurveyPoint("2", "POND", 40, 0, 0, FixQuality.RTK_FIXED, 0.01),
                new SurveyPoint("3", "POND", 40, 30, 0, FixQuality.RTK_FIXED, 0.01),
                new SurveyPoint("4", "POND", 0, 30, 0, FixQuality.RTK_FIXED, 0.01));
        String html = HtmlReport.render(survey("Pond"), MetricsCalculator.compute(
                FeatureBuilder.build(pts, CodeRules.defaults())), List.of());
        assertTrue(html.contains("1,200.00"));
        assertTrue(html.contains("0.1200"));
        assertTrue(html.contains("140.00"));
    }
}

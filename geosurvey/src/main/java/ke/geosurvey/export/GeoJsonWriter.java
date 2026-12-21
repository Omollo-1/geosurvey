package ke.geosurvey.export;

import ke.geosurvey.compute.VolumeCalculator;
import ke.geosurvey.domain.Crs;
import ke.geosurvey.domain.Feature;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.geometry.Geometry2D;
import ke.geosurvey.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds an RFC 7946 GeoJSON FeatureCollection. GeoJSON is always WGS84 longitude/latitude,
 * so projected survey coordinates are converted with the survey's CRS. Polygon rings are
 * closed and wound counter-clockwise as the spec requires.
 */
public final class GeoJsonWriter {

    private GeoJsonWriter() { }

    public static Map<String, Object> featureCollection(Survey survey, List<Feature> features, boolean includeVertices) {
        Crs crs = survey.crs();
        List<Object> out = new ArrayList<>();
        double[] bbox = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};

        for (Feature f : features) {
            switch (f) {
                case Feature.PointFeature p -> out.add(pointFeature(crs, p.point(), "feature", bbox));
                case Feature.LineFeature l -> {
                    out.add(feature(
                            Json.obj("type", "LineString", "coordinates", coords(crs, l.vertices(), bbox)),
                            Json.obj("layer", "feature", "code", l.code(), "geometry", "LINE",
                                    "pointCount", l.vertices().size(),
                                    "lengthM", round(Geometry2D.length2D(l.vertices()), 3),
                                    "length3dM", round(Geometry2D.length3D(l.vertices()), 3))));
                    if (includeVertices) {
                        l.vertices().forEach(v -> out.add(pointFeature(crs, v, "vertex", bbox)));
                    }
                }
                case Feature.PolygonFeature poly -> {
                    out.add(feature(
                            Json.obj("type", "Polygon", "coordinates", List.of(ring(crs, poly.vertices(), bbox))),
                            Json.obj("layer", "feature", "code", poly.code(), "geometry", "POLYGON",
                                    "pointCount", poly.vertices().size(),
                                    "areaM2", round(Geometry2D.area(poly.vertices()), 3),
                                    "perimeterM", round(Geometry2D.perimeter(poly.vertices()), 3))));
                    if (includeVertices) {
                        poly.vertices().forEach(v -> out.add(pointFeature(crs, v, "vertex", bbox)));
                    }
                }
            }
        }

        Map<String, Object> fc = Json.obj("type", "FeatureCollection");
        if (bbox[0] != Double.POSITIVE_INFINITY) {
            fc.put("bbox", new double[] {round(bbox[0], 8), round(bbox[1], 8), round(bbox[2], 8), round(bbox[3], 8)});
        }
        fc.put("survey", Json.obj("id", survey.id().toString(), "name", survey.name(),
                "epsg", survey.crsEpsg(), "crs", crs.label()));
        fc.put("features", out);
        return fc;
    }

    /** The same CRS conversion for a single point, e.g. to centre a map. */
    public static double[] lonLat(Crs crs, SurveyPoint p) {
        double[] ll = crs.toLatLon(p.easting(), p.northing());
        return new double[] {ll[1], ll[0]};
    }

    public static Map<String, Object> volumeJson(VolumeCalculator.VolumeResult r, String boundaryCode) {
        return Json.obj(
                "boundaryCode", boundaryCode,
                "method", "IDW grid, cell-centre sampling",
                "designElevation", r.designElevation(),
                "cellSizeM", r.cellSizeM(),
                "cells", r.cells(),
                "areaM2", round(r.areaM2(), 3),
                "cutM3", round(r.cutM3(), 3),
                "fillM3", round(r.fillM3(), 3),
                "netM3", round(r.netM3(), 3));
    }

    // ------------------------------------------------------------------ internals

    private static Map<String, Object> pointFeature(Crs crs, SurveyPoint p, String layer, double[] bbox) {
        return feature(
                Json.obj("type", "Point", "coordinates", coord(crs, p, bbox)),
                Json.obj("layer", layer, "id", p.id(), "code", p.code(), "geometry", "POINT",
                        "elevation", round(p.elevation(), 3), "fix", p.fix().name(), "hrms", p.hrms()));
    }

    private static Map<String, Object> feature(Map<String, Object> geometry, Map<String, Object> properties) {
        return Json.obj("type", "Feature", "geometry", geometry, "properties", properties);
    }

    private static double[] coord(Crs crs, SurveyPoint p, double[] bbox) {
        double[] ll = crs.toLatLon(p.easting(), p.northing());
        double lon = round(ll[1], 8);
        double lat = round(ll[0], 8);
        bbox[0] = Math.min(bbox[0], lon);
        bbox[1] = Math.min(bbox[1], lat);
        bbox[2] = Math.max(bbox[2], lon);
        bbox[3] = Math.max(bbox[3], lat);
        return new double[] {lon, lat, round(p.elevation(), 3)};
    }

    private static List<double[]> coords(Crs crs, List<SurveyPoint> pts, double[] bbox) {
        List<double[]> list = new ArrayList<>(pts.size());
        pts.forEach(p -> list.add(coord(crs, p, bbox)));
        return list;
    }

    private static List<double[]> ring(Crs crs, List<SurveyPoint> pts, double[] bbox) {
        List<SurveyPoint> ordered = new ArrayList<>(pts);
        if (signedArea(ordered) < 0) {
            java.util.Collections.reverse(ordered); // clockwise in map space: flip to counter-clockwise
        }
        List<double[]> ring = coords(crs, ordered, bbox);
        ring.add(ring.getFirst()); // close the ring
        return ring;
    }

    /** Positive when vertices run counter-clockwise (easting right, northing up). */
    private static double signedArea(List<SurveyPoint> ring) {
        double x0 = ring.getFirst().easting();
        double y0 = ring.getFirst().northing();
        double sum = 0;
        for (int i = 0; i < ring.size(); i++) {
            SurveyPoint a = ring.get(i);
            SurveyPoint b = ring.get((i + 1) % ring.size());
            sum += (a.easting() - x0) * (b.northing() - y0) - (b.easting() - x0) * (a.northing() - y0);
        }
        return sum / 2.0;
    }

    private static double round(double v, int decimals) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return v;
        }
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }
}

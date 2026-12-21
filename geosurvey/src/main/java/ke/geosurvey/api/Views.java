package ke.geosurvey.api;

import ke.geosurvey.compute.FeatureMetrics;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.User;
import ke.geosurvey.json.Json;
import ke.geosurvey.service.Job;
import ke.geosurvey.validation.ValidationIssue;

import java.util.Map;

/** JSON shapes of the public API, in one place so the contract is easy to see and change. */
final class Views {

    private Views() { }

    static Map<String, Object> survey(Survey s) {
        return Json.obj(
                "id", s.id().toString(),
                "name", s.name(),
                "project", s.project(),
                "epsg", s.crsEpsg(),
                "crs", s.crs().label(),
                "rules", s.rules(),
                "status", s.status().name(),
                "createdAt", s.createdAt().toString(),
                "createdBy", s.createdBy(),
                "pointCount", s.pointCount(),
                "rejectedCount", s.rejectedCount(),
                "message", s.message());
    }

    static Map<String, Object> job(Job j) {
        return Json.obj(
                "id", j.id().toString(),
                "surveyId", j.surveyId().toString(),
                "state", j.state().name(),
                "rowsProcessed", j.rowsProcessed(),
                "message", j.message());
    }

    static Map<String, Object> issue(ValidationIssue i) {
        return Json.obj("pointId", i.pointId(), "severity", i.severity().name(),
                "rule", i.rule(), "message", i.message());
    }

    static Map<String, Object> metrics(FeatureMetrics m) {
        return Json.obj("code", m.code(), "type", m.type().name(), "pointCount", m.pointCount(),
                "lengthM", round(m.lengthM()), "length3dM", round(m.length3dM()),
                "areaM2", round(m.areaM2()), "perimeterM", round(m.perimeterM()));
    }

    static Map<String, Object> user(User u) {
        return Json.obj("username", u.username(), "role", u.role().name());
    }

    private static Double round(Double v) {
        return v == null ? null : Math.round(v * 1000.0) / 1000.0;
    }
}

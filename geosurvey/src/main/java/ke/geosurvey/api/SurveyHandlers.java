package ke.geosurvey.api;

import ke.geosurvey.compute.VolumeCalculator;
import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.export.CsvExporter;
import ke.geosurvey.export.GeoJsonWriter;
import ke.geosurvey.export.HtmlReport;
import ke.geosurvey.json.Json;
import ke.geosurvey.service.Job;
import ke.geosurvey.service.NotFoundException;
import ke.geosurvey.service.SurveyService;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.ValidationIssue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Survey, job, analysis and export endpoints. */
final class SurveyHandlers {

    private static final int DEFAULT_ISSUE_LIMIT = 500;
    private static final int MAX_ISSUE_LIMIT = 5_000;

    private final SurveyService service;
    private final long maxUploadBytes;

    SurveyHandlers(SurveyService service, long maxUploadBytes) {
        this.service = service;
        this.maxUploadBytes = maxUploadBytes;
    }

    void register(ApiServer s) {
        s.route("GET", "/api/health", null, r -> Response.ok(Json.obj("status", "ok")));

        s.route("POST", "/api/surveys", Role.SURVEYOR, this::upload);
        s.route("GET", "/api/surveys", Role.VIEWER, this::list);
        s.route("GET", "/api/surveys/{id}", Role.VIEWER, r -> Response.ok(Views.survey(service.get(r.uuid("id")))));
        s.route("DELETE", "/api/surveys/{id}", Role.ADMIN, this::delete);

        s.route("GET", "/api/jobs/{id}", Role.VIEWER, this::job);
        s.route("GET", "/api/surveys/{id}/issues", Role.VIEWER, this::issues);
        s.route("GET", "/api/surveys/{id}/geojson", Role.VIEWER, this::geojson);
        s.route("GET", "/api/surveys/{id}/metrics", Role.VIEWER, this::metrics);
        s.route("POST", "/api/surveys/{id}/volume", Role.VIEWER, this::volume);
        s.route("GET", "/api/surveys/{id}/export.csv", Role.VIEWER, this::exportCsv);
        s.route("GET", "/api/surveys/{id}/report", Role.VIEWER, this::report);
    }

    // ------------------------------------------------------------------- handlers

    private Response upload(Request r) throws Exception {
        String name = r.requireQuery("name");
        String project = r.query("project");
        String rules = r.query("rules");
        int epsg = parseEpsg(r.requireQuery("epsg"));
        service.validateSubmission(name, project, epsg, rules); // reject before reading the body

        Path file = r.uploadToTempFile(maxUploadBytes);
        SurveyService.Submission sub = service.submit(file, name, project, epsg, rules, r.user().username());
        return Response.json(202, Json.obj("survey", Views.survey(sub.survey()), "jobId", sub.job().id().toString()))
                .withHeader("Location", "/api/jobs/" + sub.job().id());
    }

    private Response list(Request r) {
        return Response.ok(Json.obj("surveys", service.list().stream().map(Views::survey).toList()));
    }

    private Response delete(Request r) {
        if (!service.delete(r.uuid("id"))) {
            throw new NotFoundException("Survey not found");
        }
        return Response.noContent();
    }

    private Response job(Request r) {
        Job job = service.job(r.uuid("id")).orElseThrow(() -> new NotFoundException("Job not found"));
        return Response.ok(Views.job(job));
    }

    private Response issues(Request r) {
        UUID id = r.uuid("id");
        List<ValidationIssue> all = service.issues(id);
        int limit = DEFAULT_ISSUE_LIMIT;
        if (r.query("limit") != null) {
            try {
                limit = Math.max(1, Math.min(MAX_ISSUE_LIMIT, Integer.parseInt(r.query("limit"))));
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("limit must be a whole number");
            }
        }
        long errors = all.stream().filter(i -> i.severity() == Severity.ERROR).count();
        return Response.ok(Json.obj(
                "total", all.size(), "errors", errors, "warnings", all.size() - errors,
                "shown", Math.min(limit, all.size()),
                "issues", all.stream().limit(limit).map(Views::issue).toList()));
    }

    private Response geojson(Request r) {
        UUID id = r.uuid("id");
        Survey survey = service.get(id);
        boolean vertices = !"false".equalsIgnoreCase(r.query("points"));
        return Response.ok(GeoJsonWriter.featureCollection(survey, service.features(id), vertices));
    }

    private Response metrics(Request r) {
        return Response.ok(Json.obj("metrics", service.metrics(r.uuid("id")).stream().map(Views::metrics).toList()));
    }

    private Response volume(Request r) throws Exception {
        UUID id = r.uuid("id");
        Map<String, Object> body = r.jsonBody();
        String code = AuthHandlers.text(body, "boundaryCode");
        double design = number(body, "designElevation", null);
        double cell = number(body, "cellSize", 1.0);
        VolumeCalculator.VolumeResult result = service.volume(id, code, design, cell);
        return Response.ok(GeoJsonWriter.volumeJson(result, code.trim().toUpperCase(java.util.Locale.ROOT)));
    }

    private Response exportCsv(Request r) {
        UUID id = r.uuid("id");
        return Response.attachment("text/csv; charset=utf-8", "survey-" + id + ".csv",
                CsvExporter.points(service.usablePoints(id)));
    }

    private Response report(Request r) {
        UUID id = r.uuid("id");
        Survey s = service.get(id);
        return Response.html(HtmlReport.render(s, service.metrics(id), service.issues(id)));
    }

    // -------------------------------------------------------------------- helpers

    private static int parseEpsg(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("epsg must be a whole number, e.g. 32737");
        }
    }

    private static double number(Map<String, Object> body, String key, Double fallback) {
        Object v = body.get(key);
        if (v == null && fallback != null) {
            return fallback;
        }
        if (!(v instanceof Number n)) {
            throw new IllegalArgumentException("'" + key + "' must be a number");
        }
        return n.doubleValue();
    }
}

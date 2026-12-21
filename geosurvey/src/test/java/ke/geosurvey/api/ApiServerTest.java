package ke.geosurvey.api;

import ke.geosurvey.Application;
import ke.geosurvey.config.AppConfig;
import ke.geosurvey.json.Json;
import ke.geosurvey.testutil.MutableClock;
import ke.geosurvey.testutil.TestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** End-to-end: a real server on a real port, driven through real HTTP. */
class ApiServerTest {

    private static final String ADMIN = "admin";
    private static final String ADMIN_PW = "admin-password-1";

    private record Res(int status, String body, HttpHeaders headers) {
        @SuppressWarnings("unchecked")
        Map<String, Object> json() {
            return (Map<String, Object>) Json.parse(body);
        }

        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private Application app;
    private String base;

    @BeforeEach
    void start() throws IOException {
        Logger.getLogger("").setLevel(Level.WARNING); // keep test output readable
        startWith(AppConfig.forTesting());
    }

    private void startWith(AppConfig config) throws IOException {
        if (app != null) {
            app.close();
        }
        app = Application.start(config, clock);
        base = "http://127.0.0.1:" + app.port();
    }

    @AfterEach
    void stop() {
        app.close();
    }

    // ------------------------------------------------------------------- helpers

    private Res call(String method, String path, String token, String contentType, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        if (contentType != null) {
            b.header("Content-Type", contentType);
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body(), r.headers());
    }

    private Res get(String path, String token) throws Exception {
        return call("GET", path, token, null, null);
    }

    private Res postJson(String path, String token, Object body) throws Exception {
        return call("POST", path, token, "application/json", Json.write(body));
    }

    private String login(String user, String pw) throws Exception {
        Res r = postJson("/api/auth/login", null, Json.obj("username", user, "password", pw));
        assertEquals(200, r.status(), r.body());
        return (String) r.json().get("token");
    }

    private String adminToken() throws Exception {
        return login(ADMIN, ADMIN_PW);
    }

    private String viewerToken(String name) throws Exception {
        assertEquals(201, postJson("/api/auth/register", null, Json.obj("username", name, "password", "password-" + name)).status());
        return login(name, "password-" + name);
    }

    private String surveyorToken(String name) throws Exception {
        String viewer = viewerToken(name);
        Res r = call("PUT", "/api/users/" + name + "/role", adminToken(), "application/json", "{\"role\":\"SURVEYOR\"}");
        assertEquals(200, r.status(), r.body());
        return viewer; // same token: roles are read fresh on every request
    }

    private Res upload(String token, String name, String csv) throws Exception {
        return call("POST", "/api/surveys?name=" + java.net.URLEncoder.encode(name, "UTF-8")
                + "&project=Demo&epsg=32737", token, "text/csv", csv);
    }

    @SuppressWarnings("unchecked")
    private String uploadAndWait(String token, String name, String csv) throws Exception {
        Res r = upload(token, name, csv);
        assertEquals(202, r.status(), r.body());
        String jobId = (String) r.json().get("jobId");
        assertNotNull(r.header("Location"));
        for (int i = 0; i < 200; i++) {
            Map<String, Object> job = get("/api/jobs/" + jobId, token).json();
            if (!"QUEUED".equals(job.get("state")) && !"RUNNING".equals(job.get("state"))) {
                return (String) ((Map<String, Object>) r.json().get("survey")).get("id");
            }
            Thread.sleep(25);
        }
        throw new AssertionError("job never finished");
    }

    // ---------------------------------------------------------------- public side

    @Test
    void healthIsPublicAndResponsesCarrySecurityHeaders() throws Exception {
        Res r = get("/api/health", null);
        assertEquals(200, r.status());
        assertEquals("ok", r.json().get("status"));
        assertEquals("nosniff", r.header("X-Content-Type-Options"));
        assertEquals("no-store", r.header("Cache-Control"));
        assertEquals("DENY", r.header("X-Frame-Options"));
        assertEquals("no-referrer", r.header("Referrer-Policy"));
    }

    @Test
    void webUiIsServedWithAContentSecurityPolicy() throws Exception {
        Res page = get("/", null);
        assertEquals(200, page.status());
        assertTrue(page.header("Content-Type").startsWith("text/html"));
        assertTrue(page.body().contains("GeoSurvey"));
        String csp = page.header("Content-Security-Policy");
        assertNotNull(csp);
        assertTrue(csp.contains("default-src 'self'"));
        assertTrue(csp.contains("https://tile.openstreetmap.org"));
        assertFalse(csp.contains("unsafe-inline"));
        assertFalse(csp.contains("unsafe-eval"));

        Res js = get("/app.js", null);
        assertEquals(200, js.status());
        assertTrue(js.header("Content-Type").contains("javascript"));
        assertEquals(200, get("/style.css", null).status());
    }

    @Test
    void unknownPathsAndMethods() throws Exception {
        assertEquals(404, get("/nope", null).status());
        assertEquals(404, call("POST", "/nope", null, null, null).status());
        assertEquals(405, call("DELETE", "/api/health", null, null, null).status());
        // no way to read files off the server disk
        assertEquals(404, get("/%2e%2e/%2e%2e/etc/passwd", null).status());
        assertEquals(404, get("/web/index.html", null).status());
    }

    // ----------------------------------------------------------------------- auth

    @Test
    void protectedEndpointsRejectMissingAndBadTokens() throws Exception {
        Res none = get("/api/surveys", null);
        assertEquals(401, none.status());
        assertEquals("Bearer", none.header("WWW-Authenticate"));
        assertEquals(401, get("/api/surveys", "not-a-token").status());

        String good = adminToken();
        String tampered = good.substring(0, good.length() - 2) + (good.endsWith("AA") ? "BB" : "AA");
        assertEquals(401, get("/api/surveys", tampered).status());
        assertEquals(200, get("/api/surveys", good).status());
    }

    @Test
    void tokensExpire() throws Exception {
        String token = adminToken();
        assertEquals(200, get("/api/auth/me", token).status());
        clock.advance(Duration.ofHours(2)); // test config: 1 hour lifetime
        assertEquals(401, get("/api/auth/me", token).status());
    }

    @Test
    void registerLoginAndMe() throws Exception {
        String token = viewerToken("jerry");
        Map<String, Object> me = get("/api/auth/me", token).json();
        assertEquals("jerry", me.get("username"));
        assertEquals("VIEWER", me.get("role"));
        assertFalse(get("/api/auth/me", token).body().contains("pbkdf2"));
    }

    @Test
    void registrationValidatesAndRejectsDuplicates() throws Exception {
        viewerToken("jerry");
        assertEquals(409, postJson("/api/auth/register", null, Json.obj("username", "jerry", "password", "another-pass")).status());
        assertEquals(400, postJson("/api/auth/register", null, Json.obj("username", "x", "password", "long-enough-pw")).status());
        assertEquals(400, postJson("/api/auth/register", null, Json.obj("username", "valid.name", "password", "short")).status());
        assertEquals(400, postJson("/api/auth/register", null, Json.obj("username", 5.0, "password", "long-enough-pw")).status());
        assertEquals(400, call("POST", "/api/auth/register", null, "application/json", "{not json").status());
        assertEquals(400, call("POST", "/api/auth/register", null, "application/json", "").status());
    }

    @Test
    void wrongPasswordAndUnknownUserLookIdentical() throws Exception {
        viewerToken("jerry");
        Res wrong = postJson("/api/auth/login", null, Json.obj("username", "jerry", "password", "wrong-password"));
        Res ghost = postJson("/api/auth/login", null, Json.obj("username", "nobody", "password", "wrong-password"));
        assertEquals(401, wrong.status());
        assertEquals(401, ghost.status());
        assertEquals(wrong.body(), ghost.body());
    }

    @Test
    void repeatedFailuresLockTheAccountWithRetryAfter() throws Exception {
        viewerToken("jerry");
        for (int i = 0; i < 5; i++) {
            assertEquals(401, postJson("/api/auth/login", null, Json.obj("username", "jerry", "password", "bad-guess-" + i)).status());
        }
        Res locked = postJson("/api/auth/login", null, Json.obj("username", "jerry", "password", "password-jerry"));
        assertEquals(429, locked.status());
        assertEquals("60", locked.header("Retry-After"));
        clock.advance(Duration.ofSeconds(61));
        assertEquals(200, postJson("/api/auth/login", null, Json.obj("username", "jerry", "password", "password-jerry")).status());
    }

    @Test
    void oversizedJsonBodyIsRefused() throws Exception {
        String huge = "{\"username\":\"" + "a".repeat(100_000) + "\"}";
        assertEquals(413, call("POST", "/api/auth/login", null, "application/json", huge).status());
    }

    // ---------------------------------------------------------------------- roles

    @Test
    void rolesGateTheEndpointsAndChangesApplyImmediately() throws Exception {
        String token = viewerToken("vera");
        assertEquals(200, get("/api/surveys", token).status());
        assertEquals(403, upload(token, "Nope", TestData.SURVEY_CSV).status());
        assertEquals(403, get("/api/users", token).status());

        String admin = adminToken();
        assertEquals(200, call("PUT", "/api/users/vera/role", admin, "application/json", "{\"role\":\"surveyor\"}").status());
        assertEquals(202, upload(token, "Now allowed", TestData.SURVEY_CSV).status()); // same token

        assertEquals(200, call("PUT", "/api/users/vera/role", admin, "application/json", "{\"role\":\"VIEWER\"}").status());
        assertEquals(403, upload(token, "Demoted", TestData.SURVEY_CSV).status());
    }

    @Test
    void adminCannotChangeOwnRoleOrUseUnknownRoles() throws Exception {
        String admin = adminToken();
        assertEquals(409, call("PUT", "/api/users/admin/role", admin, "application/json", "{\"role\":\"VIEWER\"}").status());
        viewerToken("vera");
        assertEquals(400, call("PUT", "/api/users/vera/role", admin, "application/json", "{\"role\":\"GOD\"}").status());
        assertEquals(404, call("PUT", "/api/users/ghost/role", admin, "application/json", "{\"role\":\"VIEWER\"}").status());
        Res users = get("/api/users", admin);
        assertEquals(200, users.status());
        assertEquals(2, ((List<?>) users.json().get("users")).size());
    }

    // -------------------------------------------------------------- survey workflow

    @Test
    @SuppressWarnings("unchecked")
    void fullWorkflowUploadProcessAnalyseExport() throws Exception {
        String token = surveyorToken("sue");
        String id = uploadAndWait(token, "Njengu dam", TestData.SURVEY_CSV);

        Map<String, Object> survey = get("/api/surveys/" + id, token).json();
        assertEquals("READY", survey.get("status"));
        assertEquals(22.0, survey.get("pointCount"));
        assertEquals(1.0, survey.get("rejectedCount"));
        assertEquals("WGS 84 / UTM zone 37S", survey.get("crs"));
        assertEquals("sue", survey.get("createdBy"));
        assertEquals(1, ((List<?>) get("/api/surveys", token).json().get("surveys")).size());

        // data quality
        Map<String, Object> issues = get("/api/surveys/" + id + "/issues", token).json();
        assertEquals(6.0, issues.get("total"));
        assertEquals(4.0, issues.get("errors"));
        assertEquals(2, ((List<?>) get("/api/surveys/" + id + "/issues?limit=2", token).json().get("issues")).size());

        // measurements
        List<Map<String, Object>> metrics = (List<Map<String, Object>>) get("/api/surveys/" + id + "/metrics", token).json().get("metrics");
        Map<String, Object> pond = metrics.stream().filter(m -> "POND".equals(m.get("code"))).findFirst().orElseThrow();
        assertEquals(1200.0, pond.get("areaM2"));
        assertEquals(140.0, pond.get("perimeterM"));

        // map data: 3 features + 18 vertices, or just 3 without vertices
        Res geo = get("/api/surveys/" + id + "/geojson", token);
        assertEquals(21, ((List<?>) geo.json().get("features")).size());
        assertEquals(3, ((List<?>) get("/api/surveys/" + id + "/geojson?points=false", token).json().get("features")).size());
        List<Double> bbox = (List<Double>) geo.json().get("bbox");
        assertTrue(bbox.get(0) > 36 && bbox.get(0) < 40, "longitude in Kenya's zone 37: " + bbox);

        // volume
        Res vol = postJson("/api/surveys/" + id + "/volume", token, Json.obj("boundaryCode", "pond", "designElevation", 1650.0, "cellSize", 2.0));
        assertEquals(200, vol.status(), vol.body());
        assertEquals(300.0, vol.json().get("cells"));
        assertEquals(1200.0, vol.json().get("areaM2"));
        assertTrue((Double) vol.json().get("cutM3") > 0);
        assertEquals(400, postJson("/api/surveys/" + id + "/volume", token, Json.obj("boundaryCode", "POND")).status());
        assertEquals(400, postJson("/api/surveys/" + id + "/volume", token, Json.obj("boundaryCode", "PIPE", "designElevation", 1.0)).status());
        assertEquals(400, postJson("/api/surveys/" + id + "/volume", token, Json.obj("boundaryCode", "POND", "designElevation", 1650.0, "cellSize", 0.0)).status());

        // exports
        Res csv = get("/api/surveys/" + id + "/export.csv", token);
        assertEquals(200, csv.status());
        assertTrue(csv.header("Content-Disposition").startsWith("attachment; filename=\"survey-"));
        List<String> lines = csv.body().lines().toList();
        assertEquals(19, lines.size()); // header + 18 usable points
        assertTrue(lines.stream().noneMatch(l -> l.startsWith("21,") || l.startsWith("20,") || l.startsWith("19,")));
        Res report = get("/api/surveys/" + id + "/report", token);
        assertTrue(report.header("Content-Type").startsWith("text/html"));
        assertTrue(report.body().contains("1,200.00"));
        assertTrue(report.header("Content-Security-Policy").contains("default-src 'none'"));
    }

    @Test
    void hostileSurveyNameIsEscapedInTheReportAndTreatedAsDataInJson() throws Exception {
        String token = surveyorToken("sue");
        String id = uploadAndWait(token, "<script>alert(1)</script>", TestData.SURVEY_CSV);
        String html = get("/api/surveys/" + id + "/report", token).body();
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertEquals("<script>alert(1)</script>", get("/api/surveys/" + id, token).json().get("name"));
    }

    @Test
    void badUploadsAreRejectedWithoutCreatingSurveys() throws Exception {
        String token = surveyorToken("sue");
        assertEquals(400, call("POST", "/api/surveys?epsg=32737", token, "text/csv", TestData.SURVEY_CSV).status()); // no name
        assertEquals(400, call("POST", "/api/surveys?name=x", token, "text/csv", TestData.SURVEY_CSV).status());      // no epsg
        Res wrongCrs = call("POST", "/api/surveys?name=x&epsg=4326", token, "text/csv", TestData.SURVEY_CSV);
        assertEquals(400, wrongCrs.status());
        assertTrue(wrongCrs.body().contains("Unsupported EPSG"));
        assertEquals(400, call("POST", "/api/surveys?name=x&epsg=abc", token, "text/csv", TestData.SURVEY_CSV).status());
        assertEquals(400, call("POST", "/api/surveys?name=x&epsg=32737&rules=POND:BLOB", token, "text/csv", TestData.SURVEY_CSV).status());
        assertEquals(400, call("POST", "/api/surveys?name=x&epsg=32737", token, "text/csv", "").status());
        assertEquals(0, ((List<?>) get("/api/surveys", token).json().get("surveys")).size());
    }

    @Test
    void badFilesFailTheSurveyAndBlockComputation() throws Exception {
        String token = surveyorToken("sue");
        String id = uploadAndWait(token, "Broken", "id,e,n\n1,1,1\n");
        Map<String, Object> s = get("/api/surveys/" + id, token).json();
        assertEquals("FAILED", s.get("status"));
        assertTrue(((String) s.get("message")).contains("elevation"));
        assertEquals(409, get("/api/surveys/" + id + "/geojson", token).status());
        assertEquals(409, get("/api/surveys/" + id + "/metrics", token).status());
    }

    @Test
    void uploadLimitIsEnforcedWhetherOrNotLengthIsDeclared() throws Exception {
        AppConfig base0 = AppConfig.forTesting();
        startWith(new AppConfig(base0.host(), 0, base0.jwtSecret(), false, base0.tokenTtl(), base0.adminUser(),
                base0.adminPassword(), null, null, null, 1024, base0.pbkdf2Iterations()));
        String token = surveyorToken("sue");
        Set<String> before = tempUploads();

        String big = "id,e,n,z\n" + "1,1,1,1\n".repeat(600); // ~4.8 KB
        assertEquals(413, call("POST", "/api/surveys?name=x&epsg=32737", token, "text/csv", big).status());

        // chunked: no Content-Length, so only the streaming check can catch it
        HttpRequest chunked = HttpRequest.newBuilder(URI.create(base + "/api/surveys?name=x&epsg=32737"))
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(big.getBytes())))
                .build();
        assertEquals(413, client.send(chunked, HttpResponse.BodyHandlers.ofString()).statusCode());

        assertEquals(before, tempUploads(), "rejected uploads must not leave temp files behind");
    }

    @Test
    void identifiersAreValidated() throws Exception {
        String token = adminToken();
        assertEquals(400, get("/api/surveys/not-a-uuid", token).status());
        assertEquals(404, get("/api/surveys/00000000-0000-0000-0000-000000000000", token).status());
        assertEquals(404, get("/api/jobs/00000000-0000-0000-0000-000000000000", token).status());
        assertEquals(400, get("/api/jobs/1%27%20OR%20%271%27=%271", token).status());
    }

    @Test
    void onlyAdminsCanDelete() throws Exception {
        String sue = surveyorToken("sue");
        String id = uploadAndWait(sue, "To delete", TestData.SURVEY_CSV);
        assertEquals(403, call("DELETE", "/api/surveys/" + id, sue, null, null).status());

        String admin = adminToken();
        assertEquals(204, call("DELETE", "/api/surveys/" + id, admin, null, null).status());
        assertEquals(404, call("DELETE", "/api/surveys/" + id, admin, null, null).status());
        assertEquals(404, get("/api/surveys/" + id, admin).status());
    }

    @Test
    void manyUsersUploadingAtOnce() throws Exception {
        String token = surveyorToken("sue");
        int n = 6;
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int k = i;
                futures.add(pool.submit(() -> uploadAndWait(token, "Parallel " + k, TestData.SURVEY_CSV)));
            }
            Set<String> ids = new HashSet<>();
            for (Future<String> f : futures) {
                String id = f.get();
                ids.add(id);
                assertEquals("READY", get("/api/surveys/" + id, token).json().get("status"));
            }
            assertEquals(n, ids.size());
        }
        assertEquals(n, ((List<?>) get("/api/surveys", token).json().get("surveys")).size());
    }

    private static Set<String> tempUploads() throws IOException {
        Set<String> names = new HashSet<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(Path.of(System.getProperty("java.io.tmpdir")), "geosurvey-upload-*")) {
            ds.forEach(p -> names.add(p.getFileName().toString()));
        }
        return names;
    }
}

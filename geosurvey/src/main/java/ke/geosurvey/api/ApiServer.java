package ke.geosurvey.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ke.geosurvey.config.AppConfig;
import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;
import ke.geosurvey.json.Json;
import ke.geosurvey.security.AuthException;
import ke.geosurvey.security.AuthService;
import ke.geosurvey.security.JwtService;
import ke.geosurvey.service.ConflictException;
import ke.geosurvey.service.NotFoundException;
import ke.geosurvey.service.SurveyService;
import ke.geosurvey.store.UserRepository;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * HTTP front door built on the JDK's own {@code com.sun.net.httpserver}: routing,
 * authentication, role checks, error mapping and security headers live here; the
 * endpoints themselves are in {@link AuthHandlers} and {@link SurveyHandlers}.
 * Each request runs on its own virtual thread.
 */
public final class ApiServer implements AutoCloseable {

    private record Route(String method, List<String> segments, Role minRole, Handler handler) { }

    private record StaticFile(String contentType, byte[] body) { }

    private static final Logger LOG = Logger.getLogger(ApiServer.class.getName());

    private static final String UI_CSP = "default-src 'self'; script-src 'self' https://cdnjs.cloudflare.com; "
            + "style-src 'self' https://cdnjs.cloudflare.com; "
            + "img-src 'self' data: https://tile.openstreetmap.org https://*.tile.openstreetmap.org "
            + "https://cdnjs.cloudflare.com; "
            + "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";

    private final HttpServer http;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final List<Route> routes = new ArrayList<>();
    private final Map<String, StaticFile> statics = new HashMap<>();
    private final JwtService jwt;
    private final UserRepository users;

    public ApiServer(AppConfig config, SurveyService surveys, AuthService auth,
                     UserRepository users, JwtService jwt) throws IOException {
        this.jwt = jwt;
        this.users = users;
        this.http = HttpServer.create(new InetSocketAddress(config.host(), config.port()), 0);
        this.http.setExecutor(executor);
        this.http.createContext("/", this::dispatch);

        new AuthHandlers(auth, users).register(this);
        new SurveyHandlers(surveys, config.maxUploadBytes()).register(this);

        loadStatic("/", "index.html", "text/html; charset=utf-8");
        loadStatic("/index.html", "index.html", "text/html; charset=utf-8");
        loadStatic("/app.js", "app.js", "text/javascript; charset=utf-8");
        loadStatic("/style.css", "style.css", "text/css; charset=utf-8");
    }

    /** Register an endpoint. {@code minRole == null} means public. Path segments like {id} are captured. */
    void route(String method, String pattern, Role minRole, Handler handler) {
        routes.add(new Route(method, segments(pattern), minRole, handler));
    }

    public void start() {
        http.start();
    }

    public int port() {
        return http.getAddress().getPort();
    }

    @Override
    public void close() {
        http.stop(1);
        executor.shutdown();
    }

    // dispatch

    private void dispatch(HttpExchange ex) {
        long t0 = System.nanoTime();
        Response resp;
        String who = "-";
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        try {
            StaticFile file = "GET".equals(method) ? statics.get(path) : null;
            if (file != null) {
                resp = new Response(200, file.contentType(), file.body(),
                        Map.of("Content-Security-Policy", UI_CSP));
            } else {
                Map<String, String> params = new HashMap<>();
                Route route = match(method, path, params);
                Request req = new Request(ex, params);
                if (route.minRole() != null) {
                    authenticate(req, route.minRole());
                    who = req.user().username();
                }
                resp = route.handler().handle(req);
            }
        } catch (Exception | Error t) {
            resp = errorResponse(t);
        }
        try {
            send(ex, resp);
        } catch (IOException ex2) {
            LOG.fine("Client went away: " + ex2.getMessage());
        } finally {
            ex.close();
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        LOG.info(method + " " + path + " -> " + resp.status() + " " + ms + "ms user=" + who);
    }

    private Route match(String method, String path, Map<String, String> params) {
        List<String> parts = segments(path);
        boolean pathKnown = false;
        for (Route r : routes) {
            Map<String, String> captured = new HashMap<>();
            if (!matches(r.segments(), parts, captured)) {
                continue;
            }
            pathKnown = true;
            if (r.method().equals(method)) {
                params.putAll(captured);
                return r;
            }
        }
        throw pathKnown ? new ApiException(405, "Method not allowed") : new ApiException(404, "Not found");
    }

    private static boolean matches(List<String> pattern, List<String> actual, Map<String, String> out) {
        if (pattern.size() != actual.size()) {
            return false;
        }
        for (int i = 0; i < pattern.size(); i++) {
            String p = pattern.get(i);
            if (p.startsWith("{") && p.endsWith("}")) {
                out.put(p.substring(1, p.length() - 1), actual.get(i));
            } else if (!p.equals(actual.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<String> segments(String path) {
        List<String> out = new ArrayList<>();
        for (String s : path.split("/")) {
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private void authenticate(Request req, Role min) {
        String header = req.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new ApiException(401, "Authentication required");
        }
        JwtService.Claims claims = jwt.verify(header.substring(7).trim())
                .orElseThrow(() -> new ApiException(401, "Invalid or expired token"));
        // Re-read the user so role changes and deleted accounts take effect immediately.
        User user = users.find(claims.subject())
                .orElseThrow(() -> new ApiException(401, "Account no longer exists"));
        req.setUser(user);
        if (!user.role().atLeast(min)) {
            throw new ApiException(403, "Your role (" + user.role() + ") is not allowed to do this");
        }
    }

    private Response errorResponse(Throwable t) {
        return switch (t) {
            case ApiException a -> error(a.status(), a.getMessage());
            case AuthException a -> switch (a.reason()) {
                case INVALID_CREDENTIALS -> error(401, a.getMessage());
                case LOCKED -> error(429, a.getMessage()).withHeader("Retry-After", "60");
                case USERNAME_TAKEN -> error(409, a.getMessage());
                case NOT_FOUND -> error(404, a.getMessage());
            };
            case NotFoundException n -> error(404, n.getMessage());
            case ConflictException c -> error(409, c.getMessage());
            case IllegalArgumentException i -> error(400, i.getMessage());
            default -> {
                LOG.log(Level.SEVERE, "Unhandled error", t);
                yield error(500, "Internal server error"); // never leak internals to the client
            }
        };
    }

    private static Response error(int status, String message) {
        Response r = Response.json(status, Json.obj("error", message));
        return status == 401 ? r.withHeader("WWW-Authenticate", "Bearer") : r;
    }

    private static void send(HttpExchange ex, Response r) throws IOException {
        var h = ex.getResponseHeaders();
        h.set("Content-Type", r.contentType());
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "no-referrer");
        h.set("X-Frame-Options", "DENY");
        if (r.contentType().startsWith("application/json")) {
            h.set("Cache-Control", "no-store");
        }
        r.headers().forEach(h::set);
        byte[] body = r.body();
        if (body.length == 0) {
            ex.sendResponseHeaders(r.status(), -1);
            return;
        }
        ex.sendResponseHeaders(r.status(), body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private void loadStatic(String urlPath, String resource, String contentType) {
        try (InputStream in = ApiServer.class.getResourceAsStream("/web/" + resource)) {
            if (in == null) {
                LOG.warning("Static resource missing: /web/" + resource);
                return;
            }
            statics.put(urlPath, new StaticFile(contentType, in.readAllBytes()));
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Cannot load /web/" + resource, ex);
        }
    }
}

package ke.geosurvey.api;

import com.sun.net.httpserver.HttpExchange;
import ke.geosurvey.domain.User;
import ke.geosurvey.json.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A thin, safe view of one HTTP request. */
public final class Request {

    private static final int MAX_JSON_BYTES = 64 * 1024;

    private final HttpExchange exchange;
    private final Map<String, String> pathParams;
    private Map<String, String> query;
    private User user;

    Request(HttpExchange exchange, Map<String, String> pathParams) {
        this.exchange = exchange;
        this.pathParams = pathParams;
    }

    public String method() {
        return exchange.getRequestMethod();
    }

    public String header(String name) {
        return exchange.getRequestHeaders().getFirst(name);
    }

    public String path(String name) {
        return pathParams.get(name);
    }

    public UUID uuid(String name) {
        try {
            return UUID.fromString(pathParams.get(name));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(400, "Invalid id");
        }
    }

    /** @return the query parameter or null */
    public String query(String name) {
        if (query == null) {
            query = parseQuery(exchange.getRequestURI().getRawQuery());
        }
        return query.get(name);
    }

    public String requireQuery(String name) {
        String v = query(name);
        if (v == null || v.isBlank()) {
            throw new ApiException(400, "Missing query parameter '" + name + "'");
        }
        return v;
    }

    /** The authenticated user; only valid on routes that require a role. */
    public User user() {
        return user;
    }

    void setUser(User user) {
        this.user = user;
    }

    public Map<String, Object> jsonBody() throws IOException {
        byte[] raw = exchange.getRequestBody().readNBytes(MAX_JSON_BYTES + 1);
        if (raw.length > MAX_JSON_BYTES) {
            throw new ApiException(413, "JSON body too large");
        }
        if (raw.length == 0) {
            throw new ApiException(400, "A JSON body is required");
        }
        try {
            return Json.parseObject(new String(raw, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(400, ex.getMessage());
        }
    }

    /**
     * Stream the request body to a private temp file, enforcing a size cap while reading
     * (a lying or missing Content-Length cannot bypass it). The caller owns the file.
     */
    public Path uploadToTempFile(long maxBytes) throws IOException {
        String declared = header("Content-Length");
        if (declared != null) {
            try {
                if (Long.parseLong(declared.trim()) > maxBytes) {
                    throw new ApiException(413, "Upload exceeds the " + (maxBytes / (1024 * 1024)) + " MB limit");
                }
            } catch (NumberFormatException ignored) {
                // fall through: the streaming check below still applies
            }
        }
        Path tmp = Files.createTempFile("geosurvey-upload-", ".csv");
        boolean ok = false;
        try (InputStream in = exchange.getRequestBody(); OutputStream out = Files.newOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new ApiException(413, "Upload exceeds the " + (maxBytes / (1024 * 1024)) + " MB limit");
                }
                out.write(buf, 0, n);
            }
            if (total == 0) {
                throw new ApiException(400, "Empty upload: send the CSV file as the request body");
            }
            ok = true;
            return tmp;
        } finally {
            if (!ok) {
                Files.deleteIfExists(tmp);
            }
        }
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            map.put(k, v);
        }
        return map;
    }
}

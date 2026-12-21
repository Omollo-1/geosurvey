package ke.geosurvey.api;

import ke.geosurvey.json.Json;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public record Response(int status, String contentType, byte[] body, Map<String, String> headers) {

    private static final byte[] EMPTY = new byte[0];

    public static Response json(int status, Object body) {
        return new Response(status, "application/json; charset=utf-8",
                Json.write(body).getBytes(StandardCharsets.UTF_8), Map.of());
    }

    public static Response ok(Object body) {
        return json(200, body);
    }

    public static Response noContent() {
        return new Response(204, "application/json", EMPTY, Map.of());
    }

    public static Response html(String html) {
        return new Response(200, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8),
                Map.of("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'"));
    }

    /** A file download. {@code filename} must be a server-generated safe name, never user text. */
    public static Response attachment(String contentType, String filename, String text) {
        return new Response(200, contentType, text.getBytes(StandardCharsets.UTF_8),
                Map.of("Content-Disposition", "attachment; filename=\"" + filename + "\""));
    }

    public static Response bytes(String contentType, byte[] body, Map<String, String> headers) {
        return new Response(200, contentType, body, headers);
    }

    public Response withHeader(String name, String value) {
        Map<String, String> h = new LinkedHashMap<>(headers);
        h.put(name, value);
        return new Response(status, contentType, body, h);
    }
}

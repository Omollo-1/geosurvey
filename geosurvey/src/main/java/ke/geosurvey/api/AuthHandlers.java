package ke.geosurvey.api;

import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;
import ke.geosurvey.json.Json;
import ke.geosurvey.security.AuthService;
import ke.geosurvey.store.UserRepository;

import java.util.List;
import java.util.Map;

/** Authentication and user-administration endpoints. */
final class AuthHandlers {

    private final AuthService auth;
    private final UserRepository users;

    AuthHandlers(AuthService auth, UserRepository users) {
        this.auth = auth;
        this.users = users;
    }

    void register(ApiServer s) {
        s.route("POST", "/api/auth/register", null, this::register);
        s.route("POST", "/api/auth/login", null, this::login);
        s.route("GET", "/api/auth/me", Role.VIEWER, r -> Response.ok(Views.user(r.user())));
        s.route("GET", "/api/users", Role.ADMIN, this::listUsers);
        s.route("PUT", "/api/users/{username}/role", Role.ADMIN, this::setRole);
    }

    private Response register(Request r) throws Exception {
        Map<String, Object> body = r.jsonBody();
        User u = auth.register(text(body, "username"), text(body, "password"));
        return Response.json(201, Views.user(u));
    }

    private Response login(Request r) throws Exception {
        Map<String, Object> body = r.jsonBody();
        AuthService.LoginResult result = auth.login(text(body, "username"), text(body, "password"));
        return Response.ok(Json.obj("token", result.token(), "tokenType", "Bearer", "user", Views.user(result.user())));
    }

    private Response listUsers(Request r) {
        List<Map<String, Object>> list = users.list().stream().map(Views::user).toList();
        return Response.ok(Json.obj("users", list));
    }

    private Response setRole(Request r) throws Exception {
        String username = r.path("username");
        if (username.equals(r.user().username())) {
            throw new ApiException(409, "You cannot change your own role");
        }
        String roleName = text(r.jsonBody(), "role");
        Role role;
        try {
            role = Role.valueOf(roleName.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unknown role. Use VIEWER, SURVEYOR or ADMIN");
        }
        auth.setRole(username, role);
        return Response.ok(Json.obj("username", username, "role", role.name()));
    }

    static String text(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (!(v instanceof String s)) {
            throw new IllegalArgumentException("'" + key + "' must be a string");
        }
        return s;
    }
}

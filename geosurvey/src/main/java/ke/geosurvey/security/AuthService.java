package ke.geosurvey.security;

import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;
import ke.geosurvey.store.UserRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Registration, login and role management.
 *
 * Security notes:
 * <ul>
 *   <li>Unknown user and wrong password are indistinguishable (same error, and a dummy
 *       hash is verified so response time does not reveal which usernames exist).</li>
 *   <li>5 consecutive failures lock the username for 60 seconds. Trade-off: an attacker
 *       can temporarily lock a known username; that is accepted over unlimited guessing.</li>
 *   <li>Self-registration only ever creates VIEWER accounts.</li>
 * </ul>
 */
public final class AuthService {

    public record LoginResult(String token, User user) { }

    private record Attempts(int failures, Instant lockedUntil) { }

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_.-]{3,32}");
    private static final int MAX_FAILURES = 5;
    private static final Duration LOCK_TIME = Duration.ofSeconds(60);
    private static final int MAX_TRACKED = 10_000;

    private final UserRepository users;
    private final PasswordHasher hasher;
    private final JwtService jwt;
    private final Clock clock;
    private final String dummyHash;
    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

    public AuthService(UserRepository users, PasswordHasher hasher, JwtService jwt, Clock clock) {
        this.users = users;
        this.hasher = hasher;
        this.jwt = jwt;
        this.clock = clock;
        this.dummyHash = hasher.hash("dummy-password-for-timing");
    }

    public User register(String username, String password) {
        return create(username, password, Role.VIEWER);
    }

    /** Create the admin account if it does not exist yet; returns true when created. */
    public boolean seedAdmin(String username, String password) {
        if (users.find(username).isPresent()) {
            return false;
        }
        create(username, password, Role.ADMIN);
        return true;
    }

    public LoginResult login(String username, String password) {
        Instant now = clock.instant();
        Attempts a = attempts.get(username);
        if (a != null && a.lockedUntil() != null && a.lockedUntil().isAfter(now)) {
            throw new AuthException(AuthException.Reason.LOCKED,
                    "Too many failed attempts. Try again in a minute.");
        }

        Optional<User> user = users.find(username);
        boolean ok;
        if (user.isPresent()) {
            ok = hasher.verify(password, user.get().passwordHash());
        } else {
            hasher.verify(password, dummyHash); // spend the same time as a real check
            ok = false;
        }

        if (!ok) {
            recordFailure(username, a, now);
            throw new AuthException(AuthException.Reason.INVALID_CREDENTIALS, "Invalid username or password");
        }
        attempts.remove(username);
        User u = user.get();
        return new LoginResult(jwt.issue(u.username(), u.role()), u);
    }

    public void setRole(String username, Role role) {
        if (!users.updateRole(username, role)) {
            throw new AuthException(AuthException.Reason.NOT_FOUND, "No such user");
        }
    }

    // ------------------------------------------------------------------ internals

    private User create(String username, String password, Role role) {
        if (username == null || !USERNAME.matcher(username).matches()) {
            throw new IllegalArgumentException("Username must be 3-32 characters: letters, digits, . _ -");
        }
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new IllegalArgumentException("Password must be 8-128 characters");
        }
        User user = new User(username, hasher.hash(password), role);
        if (!users.create(user)) {
            throw new AuthException(AuthException.Reason.USERNAME_TAKEN, "Username already taken");
        }
        return user;
    }

    private void recordFailure(String username, Attempts previous, Instant now) {
        if (attempts.size() > MAX_TRACKED) {
            attempts.clear(); // bound memory under a username-spraying attack
        }
        int failures = (previous == null || (previous.lockedUntil() != null && !previous.lockedUntil().isAfter(now)))
                ? 1 : previous.failures() + 1;
        Instant lock = failures >= MAX_FAILURES ? now.plus(LOCK_TIME) : null;
        attempts.put(username, new Attempts(failures, lock));
    }
}

package ke.geosurvey.security;

import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;
import ke.geosurvey.store.InMemoryUserRepository;
import ke.geosurvey.testutil.MutableClock;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class SecurityTest {

    private static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private final PasswordHasher hasher = new PasswordHasher(1_000); // fast for tests
    private final JwtService jwt = new JwtService(SECRET, Duration.ofHours(1), clock);
    private final InMemoryUserRepository users = new InMemoryUserRepository();
    private final AuthService auth = new AuthService(users, hasher, jwt, clock);

    // ------------------------------------------------------------ password hashing

    @Test
    void hashVerifiesOnlyTheRightPassword() {
        String h = hasher.hash("correct horse");
        assertTrue(hasher.verify("correct horse", h));
        assertFalse(hasher.verify("correct horsf", h));
    }

    @Test
    void sameDifferentPasswordGetsDifferentSalts() {
        assertNotEquals(hasher.hash("same-password"), hasher.hash("same-password"));
    }

    @Test
    void hashEmbedsItsWorkFactorSoItCanBeRaisedLater() {
        String h = new PasswordHasher(1_000).hash("password-123");
        assertTrue(h.startsWith("pbkdf2-sha256$1000$"));
        assertTrue(new PasswordHasher(5_000).verify("password-123", h));
    }

    @Test
    void garbageStoredHashesNeverVerify() {
        for (String bad : new String[] {"", "x", "a$b$c$d", "pbkdf2-sha256$abc$AA$AA", "pbkdf2-sha256$99999999$AA$AA"}) {
            assertFalse(hasher.verify("whatever", bad));
        }
    }

    // ------------------------------------------------------------------------ JWT

    @Test
    void issuedTokenVerifies() {
        var claims = jwt.verify(jwt.issue("jerry", Role.SURVEYOR)).orElseThrow();
        assertEquals("jerry", claims.subject());
        assertEquals(Role.SURVEYOR, claims.role());
    }

    @Test
    void tokenExpires() {
        String token = jwt.issue("jerry", Role.VIEWER);
        clock.advance(Duration.ofMinutes(59));
        assertTrue(jwt.verify(token).isPresent());
        clock.advance(Duration.ofMinutes(2));
        assertTrue(jwt.verify(token).isEmpty());
    }

    @Test
    void tamperedPayloadIsRejected() {
        String[] parts = jwt.issue("jerry", Role.VIEWER).split("\\.");
        String evil = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"jerry\",\"role\":\"ADMIN\",\"iat\":1,\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        assertTrue(jwt.verify(parts[0] + "." + evil + "." + parts[2]).isEmpty());
    }

    @Test
    void algNoneTokensAreRejected() {
        var enc = Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = enc.encodeToString(
                "{\"sub\":\"x\",\"role\":\"ADMIN\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        assertTrue(jwt.verify(header + "." + payload + ".").isEmpty());
        assertTrue(jwt.verify(header + "." + payload).isEmpty());
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        var other = new JwtService("ffffffffffffffffffffffffffffffff".getBytes(StandardCharsets.UTF_8),
                Duration.ofHours(1), clock);
        assertTrue(jwt.verify(other.issue("jerry", Role.ADMIN)).isEmpty());
    }

    @Test
    void garbageTokensAreRejectedWithoutThrowing() {
        for (String bad : new String[] {"", "a.b.c", "....", "not a token", "a.b"}) {
            assertTrue(jwt.verify(bad).isEmpty());
        }
    }

    @Test
    void shortSecretIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new JwtService("short".getBytes(StandardCharsets.UTF_8), Duration.ofHours(1), clock));
    }

    // ---------------------------------------------------------------- auth service

    @Test
    void registerThenLogin() {
        User u = auth.register("jerry", "s3cret-pass");
        assertEquals(Role.VIEWER, u.role());
        var result = auth.login("jerry", "s3cret-pass");
        assertEquals("jerry", jwt.verify(result.token()).orElseThrow().subject());
    }

    @Test
    void selfRegistrationNeverGrantsPrivileges() {
        assertEquals(Role.VIEWER, auth.register("sneaky", "password-1").role());
    }

    @Test
    void duplicateUsernameIsRejected() {
        auth.register("jerry", "password-1");
        var ex = assertThrows(AuthException.class, () -> auth.register("jerry", "password-2"));
        assertEquals(AuthException.Reason.USERNAME_TAKEN, ex.reason());
    }

    @Test
    void weakInputsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> auth.register("ab", "password-1"));
        assertThrows(IllegalArgumentException.class, () -> auth.register("bad name!", "password-1"));
        assertThrows(IllegalArgumentException.class, () -> auth.register("jerry", "short"));
        assertThrows(IllegalArgumentException.class, () -> auth.register("jerry", null));
    }

    @Test
    void wrongPasswordAndUnknownUserGiveTheSameError() {
        auth.register("jerry", "password-1");
        var a = assertThrows(AuthException.class, () -> auth.login("jerry", "wrong-password"));
        var b = assertThrows(AuthException.class, () -> auth.login("nobody", "wrong-password"));
        assertEquals(a.reason(), b.reason());
        assertEquals(a.getMessage(), b.getMessage());
    }

    @Test
    void accountLocksAfterFiveFailuresAndUnlocksAfterAMinute() {
        auth.register("jerry", "password-1");
        for (int i = 0; i < 5; i++) {
            assertThrows(AuthException.class, () -> auth.login("jerry", "nope-nope"));
        }
        // even the right password is refused while locked
        var locked = assertThrows(AuthException.class, () -> auth.login("jerry", "password-1"));
        assertEquals(AuthException.Reason.LOCKED, locked.reason());

        clock.advance(Duration.ofSeconds(61));
        assertNotNull(auth.login("jerry", "password-1").token());
    }

    @Test
    void successfulLoginResetsTheFailureCounter() {
        auth.register("jerry", "password-1");
        for (int i = 0; i < 4; i++) {
            assertThrows(AuthException.class, () -> auth.login("jerry", "nope-nope"));
        }
        auth.login("jerry", "password-1");
        for (int i = 0; i < 4; i++) {
            assertThrows(AuthException.class, () -> auth.login("jerry", "nope-nope"));
        }
        assertNotNull(auth.login("jerry", "password-1")); // 4 failures again, still not locked
    }

    @Test
    void seedAdminIsIdempotentAndSetRoleWorks() {
        assertTrue(auth.seedAdmin("admin", "admin-password"));
        assertFalse(auth.seedAdmin("admin", "another-password"));
        assertEquals(Role.ADMIN, auth.login("admin", "admin-password").user().role());

        auth.register("jerry", "password-1");
        auth.setRole("jerry", Role.SURVEYOR);
        assertEquals(Role.SURVEYOR, users.find("jerry").orElseThrow().role());
        assertThrows(AuthException.class, () -> auth.setRole("ghost", Role.ADMIN));
    }

    @Test
    void userToStringNeverShowsTheHash() {
        User u = auth.register("jerry", "password-1");
        assertFalse(u.toString().contains("pbkdf2"));
    }
}

package ke.geosurvey.security;

import ke.geosurvey.domain.Role;
import ke.geosurvey.json.Json;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * HS256 JSON Web Tokens, implemented directly on {@code javax.crypto.Mac}.
 *
 * Hardening that matters: the header must be byte-for-byte the one we issue (so
 * {@code alg: none} and algorithm-confusion tokens are rejected), the signature is
 * compared in constant time, and expiry is mandatory.
 */
public final class JwtService {

    public record Claims(String subject, Role role, Instant expiresAt) { }

    private static final String HEADER = b64("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secret;
    private final Duration ttl;
    private final Clock clock;

    public JwtService(byte[] secret, Duration ttl, Clock clock) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes");
        }
        this.secret = secret.clone();
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(String subject, Role role) {
        long iat = clock.instant().getEpochSecond();
        long exp = iat + ttl.toSeconds();
        String payload = b64(Json.write(Json.obj(
                "sub", subject, "role", role.name(), "iat", iat, "exp", exp)).getBytes(StandardCharsets.UTF_8));
        String signingInput = HEADER + "." + payload;
        return signingInput + "." + b64(hmac(signingInput));
    }

    public Optional<Claims> verify(String token) {
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3 || !parts[0].equals(HEADER)) {
                return Optional.empty();
            }
            byte[] expected = hmac(parts[0] + "." + parts[1]);
            byte[] provided = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expected, provided)) {
                return Optional.empty();
            }
            Map<String, Object> payload = Json.parseObject(
                    new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            Instant exp = Instant.ofEpochSecond(((Number) payload.get("exp")).longValue());
            if (!exp.isAfter(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(new Claims(
                    (String) payload.get("sub"), Role.valueOf((String) payload.get("role")), exp));
        } catch (RuntimeException ex) {
            return Optional.empty(); // malformed anything = not authenticated
        }
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}

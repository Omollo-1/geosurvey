package ke.geosurvey.config;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Map;

/**
 * Runtime configuration, read from environment variables (12-factor style) so the same
 * jar runs on a laptop, in Docker, or in the cloud.
 *
 * <pre>
 * GEOSURVEY_HOST            bind address                    (default 0.0.0.0)
 * GEOSURVEY_PORT            port, 0 = any free port         (default 8080)
 * GEOSURVEY_JWT_SECRET      >= 32 chars; if unset a random one is generated and
 *                           every restart logs everybody out
 * GEOSURVEY_TOKEN_HOURS     login lifetime                  (default 8)
 * GEOSURVEY_ADMIN_USER      admin username                  (default admin)
 * GEOSURVEY_ADMIN_PASSWORD  admin password; if unset and no admin exists, one is
 *                           generated and logged ONCE
 * GEOSURVEY_DB_URL          jdbc:postgresql://host:5432/db  (unset = in-memory storage)
 * GEOSURVEY_DB_USER, GEOSURVEY_DB_PASSWORD
 * GEOSURVEY_MAX_UPLOAD_MB   CSV upload limit                (default 100)
 * GEOSURVEY_PBKDF2_ITERATIONS password hashing work factor  (default 210000)
 * </pre>
 */
public record AppConfig(
        String host,
        int port,
        byte[] jwtSecret,
        boolean jwtSecretGenerated,
        Duration tokenTtl,
        String adminUser,
        String adminPassword,
        String dbUrl,
        String dbUser,
        String dbPassword,
        long maxUploadBytes,
        int pbkdf2Iterations) {

    public static AppConfig fromEnv(Map<String, String> env) {
        String secretText = env.get("GEOSURVEY_JWT_SECRET");
        byte[] secret;
        boolean generated = false;
        if (secretText == null || secretText.isBlank()) {
            secret = new byte[48];
            new SecureRandom().nextBytes(secret);
            generated = true;
        } else if (secretText.length() < 32) {
            throw new IllegalArgumentException("GEOSURVEY_JWT_SECRET must be at least 32 characters");
        } else {
            secret = secretText.getBytes(StandardCharsets.UTF_8);
        }

        String dbUrl = blankToNull(env.get("GEOSURVEY_DB_URL"));
        if (dbUrl != null && !dbUrl.startsWith("jdbc:postgresql:")) {
            throw new IllegalArgumentException("GEOSURVEY_DB_URL must start with jdbc:postgresql:");
        }

        return new AppConfig(
                env.getOrDefault("GEOSURVEY_HOST", "0.0.0.0"),
                intEnv(env, "GEOSURVEY_PORT", 8080, 0, 65_535),
                secret,
                generated,
                Duration.ofHours(intEnv(env, "GEOSURVEY_TOKEN_HOURS", 8, 1, 720)),
                env.getOrDefault("GEOSURVEY_ADMIN_USER", "admin"),
                blankToNull(env.get("GEOSURVEY_ADMIN_PASSWORD")),
                dbUrl,
                blankToNull(env.get("GEOSURVEY_DB_USER")),
                blankToNull(env.get("GEOSURVEY_DB_PASSWORD")),
                intEnv(env, "GEOSURVEY_MAX_UPLOAD_MB", 100, 1, 2_048) * 1024L * 1024L,
                intEnv(env, "GEOSURVEY_PBKDF2_ITERATIONS", 210_000, 10_000, 5_000_000));
    }

    /** Loopback, free port, in-memory storage, cheap hashing: for tests and embedding only. */
    public static AppConfig forTesting() {
        return new AppConfig("127.0.0.1", 0,
                "test-secret-test-secret-test-secret-123".getBytes(StandardCharsets.UTF_8), false,
                Duration.ofHours(1), "admin", "admin-password-1", null, null, null,
                5L * 1024 * 1024, 1_000);
    }

    private static int intEnv(Map<String, String> env, String name, int def, int min, int max) {
        String v = env.get(name);
        if (v == null || v.isBlank()) {
            return def;
        }
        try {
            int n = Integer.parseInt(v.trim());
            if (n < min || n > max) {
                throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
            }
            return n;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(name + " must be a whole number");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    @Override
    public String toString() { // never print secrets
        return "AppConfig[host=" + host + ", port=" + port + ", db=" + (dbUrl != null ? "postgres" : "memory") + "]";
    }
}

package ke.geosurvey.store;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.domain.SurveyStatus;
import ke.geosurvey.domain.User;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.ValidationIssue;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test against a real PostgreSQL database. It is skipped unless
 * GEOSURVEY_TEST_DB_URL is set, and it is NOT picked up by a plain {@code mvn test}
 * (the name ends in IT). Run it with:
 *
 * <pre>
 * docker run --rm -p 5432:5432 -e POSTGRES_PASSWORD=test postgres:18
 * GEOSURVEY_TEST_DB_URL=jdbc:postgresql://localhost:5432/postgres \
 * GEOSURVEY_TEST_DB_USER=postgres GEOSURVEY_TEST_DB_PASSWORD=test \
 *   mvn test -Dtest=JdbcSurveyRepositoryIT
 * </pre>
 *
 * WARNING: it deletes all rows in the GeoSurvey tables of that database. Use a scratch database.
 */
class JdbcSurveyRepositoryIT {

    private Db db;
    private JdbcSurveyRepository repo;

    @BeforeEach
    void connect() throws Exception {
        String url = System.getenv("GEOSURVEY_TEST_DB_URL");
        Assumptions.assumeTrue(url != null, "GEOSURVEY_TEST_DB_URL not set: skipping PostgreSQL integration test");
        db = Db.of(url, System.getenv("GEOSURVEY_TEST_DB_USER"), System.getenv("GEOSURVEY_TEST_DB_PASSWORD"));
        Migrator.migrate(db);
        try (Connection c = db.connection(); Statement st = c.createStatement()) {
            st.execute("TRUNCATE users, surveys, survey_points, validation_issues CASCADE");
        }
        repo = new JdbcSurveyRepository(db);
    }

    private static Survey survey() {
        return new Survey(UUID.randomUUID(), "IT survey", "proj", 32737, "POND:POLYGON", SurveyStatus.PROCESSING,
                Instant.now().truncatedTo(ChronoUnit.MILLIS), "jerry", 0, 0, null);
    }

    @Test
    void migrationIsIdempotent() {
        Migrator.migrate(db);
        Migrator.migrate(db);
    }

    @Test
    void surveyRoundTrip() {
        Survey s = survey();
        repo.create(s);
        assertEquals(s, repo.find(s.id()).orElseThrow());
        repo.update(s.withCounts(10, 2).withStatus(SurveyStatus.READY, "done"));
        Survey got = repo.find(s.id()).orElseThrow();
        assertEquals(SurveyStatus.READY, got.status());
        assertEquals(10, got.pointCount());
        assertEquals(List.of(got), repo.list());
    }

    @Test
    void pointsRoundTripInOrderIncludingMissingHrms() {
        Survey s = survey();
        repo.create(s);
        var a = new SurveyPoint("A", "POND", 250000.123, 9900000.456, 1650.25, FixQuality.RTK_FIXED, 0.011);
        var b = new SurveyPoint("B", "PIPE", 250010.5, 9900010.5, 1649.75, FixQuality.RTK_FLOAT, Double.NaN);
        repo.addPoints(s.id(), List.of(a));
        repo.addPoints(s.id(), List.of(b));
        assertEquals(List.of(a, b), repo.points(s.id()));
    }

    @Test
    void coordinatesRemainQueryableWithoutSpatialExtensions() throws Exception {
        Survey s = survey();
        repo.create(s);
        repo.addPoints(s.id(), List.of(new SurveyPoint("A", "X", 250000, 9900000, 1650, FixQuality.RTK_FIXED, 0.01)));
        String sql = "SELECT easting, northing, elevation, "
                + "SQRT(POWER(easting - 250003, 2) + POWER(northing - 9900004, 2)) AS distance "
                + "FROM survey_points WHERE survey_id = ?";
        try (Connection c = db.connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, s.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(250000, rs.getDouble("easting"), 0);
                assertEquals(9900000, rs.getDouble("northing"), 0);
                assertEquals(1650, rs.getDouble("elevation"), 0);
                assertEquals(5, rs.getDouble("distance"), 0.000001);
            }
        }
    }

    @Test
    void issuesAreReplacedAndDeleteCascades() {
        Survey s = survey();
        repo.create(s);
        repo.addPoints(s.id(), List.of(new SurveyPoint("A", "X", 1, 2, 3, FixQuality.RTK_FIXED, 0.01)));
        repo.replaceIssues(s.id(), List.of(new ValidationIssue("A", Severity.ERROR, "R1", "m")));
        repo.replaceIssues(s.id(), List.of(new ValidationIssue("B", Severity.WARNING, "R2", "n")));
        assertEquals(1, repo.issues(s.id()).size());
        assertEquals("B", repo.issues(s.id()).getFirst().pointId());

        assertTrue(repo.delete(s.id()));
        assertTrue(repo.points(s.id()).isEmpty());
        assertTrue(repo.issues(s.id()).isEmpty());
        assertFalse(repo.delete(s.id()));
    }

    @Test
    void usersAreUniqueAndRolesChange() {
        var users = new JdbcUserRepository(db);
        var u = new User("jerry", "hash", Role.VIEWER);
        assertTrue(users.create(u));
        assertFalse(users.create(u));
        assertTrue(users.updateRole("jerry", Role.ADMIN));
        assertEquals(Role.ADMIN, users.find("jerry").orElseThrow().role());
        assertFalse(users.updateRole("ghost", Role.ADMIN));
    }

    @Test
    void sqlInjectionAttemptsAreJustData() {
        var users = new JdbcUserRepository(db);
        String evil = "x'); DROP TABLE users; --";
        assertTrue(users.create(new User(evil, "hash", Role.VIEWER)));
        assertEquals(evil, users.find(evil).orElseThrow().username());
        assertTrue(users.find("nobody' OR '1'='1").isEmpty());
    }
}

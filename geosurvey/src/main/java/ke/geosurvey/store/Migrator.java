package ke.geosurvey.store;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Tiny forward-only schema migrator (the idea behind Flyway, in about 60 lines).
 * Migration files live in {@code db/migration} on the classpath and are applied once,
 * in order, each inside a transaction, guarded by an advisory lock so that two
 * instances starting together cannot both migrate.
 */
public final class Migrator {

    private static final Logger LOG = Logger.getLogger(Migrator.class.getName());
    private static final long LOCK_ID = 727_274L;

    /** Ordered list; add a new file here when you add a migration. */
    private static final List<String> MIGRATIONS = List.of("V1__init.sql", "V2__plain_postgresql.sql");

    private Migrator() { }

    public static void migrate(Db db) {
        try (Connection c = db.connection()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.execute("SELECT pg_advisory_lock(" + LOCK_ID + ")");
                st.execute("CREATE TABLE IF NOT EXISTS schema_version ("
                        + "version INT PRIMARY KEY, name TEXT NOT NULL, applied_at TIMESTAMPTZ NOT NULL DEFAULT now())");
                c.commit();

                Set<Integer> applied = new HashSet<>();
                try (ResultSet rs = st.executeQuery("SELECT version FROM schema_version")) {
                    while (rs.next()) {
                        applied.add(rs.getInt(1));
                    }
                }
                for (String name : MIGRATIONS) {
                    int version = Integer.parseInt(name.substring(1, name.indexOf("__")));
                    if (applied.contains(version)) {
                        continue;
                    }
                    LOG.info("Applying migration " + name);
                    try {
                        st.execute(read(name));
                        try (PreparedStatement ps = c.prepareStatement(
                                "INSERT INTO schema_version (version, name) VALUES (?, ?)")) {
                            ps.setInt(1, version);
                            ps.setString(2, name);
                            ps.executeUpdate();
                        }
                        c.commit();
                    } catch (SQLException ex) {
                        c.rollback();
                        throw ex;
                    }
                }
            } finally {
                try (Statement st = c.createStatement()) {
                    st.execute("SELECT pg_advisory_unlock(" + LOCK_ID + ")");
                    c.commit();
                } catch (SQLException ignored) {
                    // connection closing releases the session lock anyway
                }
            }
        } catch (SQLException ex) {
            throw new RepositoryException("migrate schema", ex);
        }
    }

    private static String read(String name) {
        try (InputStream in = Migrator.class.getResourceAsStream("/db/migration/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing migration resource: " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read migration " + name, ex);
        }
    }
}

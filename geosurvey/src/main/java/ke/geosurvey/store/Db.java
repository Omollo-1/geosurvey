package ke.geosurvey.store;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Source of JDBC connections. A one-method interface keeps the repositories free of any
 * pooling library. For production load, back this with HikariCP:
 * {@code Db db = hikariDataSource::getConnection;}
 */
@FunctionalInterface
public interface Db {

    Connection connection() throws SQLException;

    /** Plain DriverManager: a new connection per call. Fine for a capstone, not for high load. */
    static Db of(String url, String user, String password) {
        return () -> DriverManager.getConnection(url, user, password);
    }
}

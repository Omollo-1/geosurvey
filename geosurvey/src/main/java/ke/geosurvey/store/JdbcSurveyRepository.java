package ke.geosurvey.store;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.domain.SurveyStatus;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.ValidationIssue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL implementation. Coordinates are stored as numeric columns; geospatial
 * calculations and projections are handled by the application.
 *
 * Every statement is parameterised; there is no string-built SQL with user data.
 */
public final class JdbcSurveyRepository implements SurveyRepository {

    private static final int FETCH_SIZE = 5_000;

    private final Db db;

    public JdbcSurveyRepository(Db db) {
        this.db = db;
    }

    @Override
    public void create(Survey s) {
        String sql = "INSERT INTO surveys (id, name, project, crs_epsg, rules, status, created_at, created_by,"
                + " point_count, rejected_count, message) VALUES (?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = db.connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, s.id());
            ps.setString(2, s.name());
            ps.setString(3, s.project());
            ps.setInt(4, s.crsEpsg());
            ps.setString(5, s.rules());
            ps.setString(6, s.status().name());
            ps.setObject(7, OffsetDateTime.ofInstant(s.createdAt(), ZoneOffset.UTC));
            ps.setString(8, s.createdBy());
            ps.setInt(9, s.pointCount());
            ps.setInt(10, s.rejectedCount());
            ps.setString(11, s.message());
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new RepositoryException("create survey", ex);
        }
    }

    @Override
    public Optional<Survey> find(UUID id) {
        try (Connection c = db.connection();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM surveys WHERE id = ?")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(survey(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new RepositoryException("find survey", ex);
        }
    }

    @Override
    public List<Survey> list() {
        try (Connection c = db.connection();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM surveys ORDER BY created_at DESC");
             ResultSet rs = ps.executeQuery()) {
            List<Survey> out = new ArrayList<>();
            while (rs.next()) {
                out.add(survey(rs));
            }
            return out;
        } catch (SQLException ex) {
            throw new RepositoryException("list surveys", ex);
        }
    }

    @Override
    public void update(Survey s) {
        String sql = "UPDATE surveys SET status = ?, message = ?, point_count = ?, rejected_count = ? WHERE id = ?";
        try (Connection c = db.connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, s.status().name());
            ps.setString(2, s.message());
            ps.setInt(3, s.pointCount());
            ps.setInt(4, s.rejectedCount());
            ps.setObject(5, s.id());
            if (ps.executeUpdate() == 0) {
                throw new IllegalStateException("No such survey: " + s.id());
            }
        } catch (SQLException ex) {
            throw new RepositoryException("update survey", ex);
        }
    }

    @Override
    public void addPoints(UUID surveyId, List<SurveyPoint> batch) {
        String sql = "INSERT INTO survey_points (survey_id, point_id, code, fix, hrms, easting, northing, elevation)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = db.connection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                for (SurveyPoint p : batch) {
                    ps.setObject(1, surveyId);
                    ps.setString(2, p.id());
                    ps.setString(3, p.code());
                    ps.setString(4, p.fix().name());
                    if (Double.isNaN(p.hrms())) {
                        ps.setNull(5, Types.DOUBLE);
                    } else {
                        ps.setDouble(5, p.hrms());
                    }
                    ps.setDouble(6, p.easting());
                    ps.setDouble(7, p.northing());
                    ps.setDouble(8, p.elevation());
                    ps.addBatch();
                }
                ps.executeBatch();
                c.commit();
            } catch (SQLException ex) {
                c.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new RepositoryException("add points", ex);
        }
    }

    @Override
    public List<SurveyPoint> points(UUID surveyId) {
        String sql = "SELECT point_id, code, easting, northing, elevation, fix, hrms"
                + " FROM survey_points WHERE survey_id = ? ORDER BY id";
        try (Connection c = db.connection()) {
            c.setAutoCommit(false); // required by the PostgreSQL driver for cursor-based fetching
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setFetchSize(FETCH_SIZE);
                ps.setObject(1, surveyId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<SurveyPoint> out = new ArrayList<>();
                    while (rs.next()) {
                        double hrms = rs.getDouble("hrms");
                        if (rs.wasNull()) {
                            hrms = Double.NaN;
                        }
                        out.add(new SurveyPoint(rs.getString("point_id"), rs.getString("code"),
                                rs.getDouble("easting"), rs.getDouble("northing"), rs.getDouble("elevation"),
                                FixQuality.valueOf(rs.getString("fix")), hrms));
                    }
                    return out;
                }
            }
        } catch (SQLException ex) {
            throw new RepositoryException("read points", ex);
        }
    }

    @Override
    public void replaceIssues(UUID surveyId, List<ValidationIssue> issues) {
        try (Connection c = db.connection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement del = c.prepareStatement("DELETE FROM validation_issues WHERE survey_id = ?")) {
                    del.setObject(1, surveyId);
                    del.executeUpdate();
                }
                String sql = "INSERT INTO validation_issues (survey_id, point_id, severity, rule, message)"
                        + " VALUES (?,?,?,?,?)";
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    for (ValidationIssue i : issues) {
                        ps.setObject(1, surveyId);
                        ps.setString(2, i.pointId());
                        ps.setString(3, i.severity().name());
                        ps.setString(4, i.rule());
                        ps.setString(5, i.message());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                c.commit();
            } catch (SQLException ex) {
                c.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new RepositoryException("save issues", ex);
        }
    }

    @Override
    public List<ValidationIssue> issues(UUID surveyId) {
        String sql = "SELECT point_id, severity, rule, message FROM validation_issues WHERE survey_id = ? ORDER BY id";
        try (Connection c = db.connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, surveyId);
            try (ResultSet rs = ps.executeQuery()) {
                List<ValidationIssue> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new ValidationIssue(rs.getString("point_id"),
                            Severity.valueOf(rs.getString("severity")), rs.getString("rule"), rs.getString("message")));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new RepositoryException("read issues", ex);
        }
    }

    @Override
    public boolean delete(UUID id) {
        try (Connection c = db.connection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM surveys WHERE id = ?")) {
            ps.setObject(1, id);
            return ps.executeUpdate() > 0; // ON DELETE CASCADE removes points and issues
        } catch (SQLException ex) {
            throw new RepositoryException("delete survey", ex);
        }
    }

    private static Survey survey(ResultSet rs) throws SQLException {
        return new Survey(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("project"),
                rs.getInt("crs_epsg"),
                rs.getString("rules"),
                SurveyStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getString("created_by"),
                rs.getInt("point_count"),
                rs.getInt("rejected_count"),
                rs.getString("message"));
    }
}

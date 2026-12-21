package ke.geosurvey.store;

import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class JdbcUserRepository implements UserRepository {

    private final Db db;

    public JdbcUserRepository(Db db) {
        this.db = db;
    }

    @Override
    public Optional<User> find(String username) {
        try (Connection c = db.connection();
             PreparedStatement ps = c.prepareStatement("SELECT username, password_hash, role FROM users WHERE username = ?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(user(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new RepositoryException("find user", ex);
        }
    }

    @Override
    public boolean create(User user) {
        // ON CONFLICT makes "create if absent" a single atomic statement
        String sql = "INSERT INTO users (username, password_hash, role) VALUES (?,?,?) ON CONFLICT (username) DO NOTHING";
        try (Connection c = db.connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, user.username());
            ps.setString(2, user.passwordHash());
            ps.setString(3, user.role().name());
            return ps.executeUpdate() == 1;
        } catch (SQLException ex) {
            throw new RepositoryException("create user", ex);
        }
    }

    @Override
    public boolean updateRole(String username, Role role) {
        try (Connection c = db.connection();
             PreparedStatement ps = c.prepareStatement("UPDATE users SET role = ? WHERE username = ?")) {
            ps.setString(1, role.name());
            ps.setString(2, username);
            return ps.executeUpdate() == 1;
        } catch (SQLException ex) {
            throw new RepositoryException("update role", ex);
        }
    }

    @Override
    public List<User> list() {
        try (Connection c = db.connection();
             PreparedStatement ps = c.prepareStatement("SELECT username, password_hash, role FROM users ORDER BY username");
             ResultSet rs = ps.executeQuery()) {
            List<User> out = new ArrayList<>();
            while (rs.next()) {
                out.add(user(rs));
            }
            return out;
        } catch (SQLException ex) {
            throw new RepositoryException("list users", ex);
        }
    }

    private static User user(ResultSet rs) throws SQLException {
        return new User(rs.getString("username"), rs.getString("password_hash"), Role.valueOf(rs.getString("role")));
    }
}

package ke.geosurvey.store;

import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryUserRepository implements UserRepository {

    private final Map<String, User> users = new ConcurrentHashMap<>();

    @Override
    public Optional<User> find(String username) {
        return Optional.ofNullable(users.get(username));
    }

    @Override
    public boolean create(User user) {
        return users.putIfAbsent(user.username(), user) == null;
    }

    @Override
    public boolean updateRole(String username, Role role) {
        return users.computeIfPresent(username, (k, u) -> new User(u.username(), u.passwordHash(), role)) != null;
    }

    @Override
    public List<User> list() {
        return users.values().stream().sorted(Comparator.comparing(User::username)).toList();
    }
}

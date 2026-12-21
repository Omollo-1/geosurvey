package ke.geosurvey.store;

import ke.geosurvey.domain.Role;
import ke.geosurvey.domain.User;

import java.util.List;
import java.util.Optional;

public interface UserRepository {

    Optional<User> find(String username);

    /** @return false if the username already exists (atomic: no check-then-insert race) */
    boolean create(User user);

    /** @return false if no such user */
    boolean updateRole(String username, Role role);

    List<User> list();
}

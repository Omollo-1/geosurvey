package ke.geosurvey.domain;

public record User(String username, String passwordHash, Role role) {

    /** Never print the hash, even by accident in a log line. */
    @Override
    public String toString() {
        return "User[username=" + username + ", role=" + role + "]";
    }
}

package ke.geosurvey.domain;

/** Ordered by privilege: each role can do everything the roles before it can. */
public enum Role {
    VIEWER, SURVEYOR, ADMIN;

    public boolean atLeast(Role required) {
        return this.ordinal() >= required.ordinal();
    }
}

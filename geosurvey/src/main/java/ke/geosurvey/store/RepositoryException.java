package ke.geosurvey.store;

/** Unchecked wrapper so persistence failures do not leak {@code SQLException} into the domain. */
public final class RepositoryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RepositoryException(String operation, Throwable cause) {
        super("Database error during: " + operation, cause);
    }
}

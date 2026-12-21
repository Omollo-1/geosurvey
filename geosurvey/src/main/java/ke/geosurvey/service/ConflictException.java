package ke.geosurvey.service;

/** The request is valid but not possible in the current state (e.g. survey still processing). */
public final class ConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConflictException(String message) {
        super(message);
    }
}

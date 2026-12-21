package ke.geosurvey.security;

public final class AuthException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Reason { INVALID_CREDENTIALS, LOCKED, USERNAME_TAKEN, NOT_FOUND }

    private final Reason reason;

    public AuthException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}

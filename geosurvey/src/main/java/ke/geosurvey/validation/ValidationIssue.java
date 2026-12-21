package ke.geosurvey.validation;

/**
 * A single finding about a point. {@code rule} is a stable machine-readable
 * key (useful later for API responses and dashboards).
 */
public record ValidationIssue(String pointId, Severity severity, String rule, String message) {

    @Override
    public String toString() {
        return "[" + severity + "] " + pointId + " (" + rule + "): " + message;
    }
}

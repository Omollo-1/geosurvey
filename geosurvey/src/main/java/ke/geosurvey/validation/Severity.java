package ke.geosurvey.validation;

public enum Severity {
    /** Suspicious but usable; surveyor should review. */
    WARNING,
    /** Point should not be used for computations. */
    ERROR
}

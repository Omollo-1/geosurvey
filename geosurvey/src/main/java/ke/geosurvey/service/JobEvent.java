package ke.geosurvey.service;

public record JobEvent(Kind kind, Job job) {

    public enum Kind { STARTED, PROGRESS, COMPLETED, FAILED }
}

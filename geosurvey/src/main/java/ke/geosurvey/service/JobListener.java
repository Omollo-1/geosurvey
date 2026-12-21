package ke.geosurvey.service;

/** Observer for job lifecycle events (logging, metrics, websockets later...). */
@FunctionalInterface
public interface JobListener {

    void onEvent(JobEvent event);
}

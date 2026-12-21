package ke.geosurvey.service;

import java.util.logging.Logger;

/** Writes one log line per job lifecycle event. */
public final class LoggingJobListener implements JobListener {

    private static final Logger LOG = Logger.getLogger("ke.geosurvey.jobs");

    @Override
    public void onEvent(JobEvent e) {
        Job j = e.job();
        LOG.info("job " + j.id() + " survey " + j.surveyId() + " " + e.kind()
                + " rows=" + j.rowsProcessed() + (j.message().isEmpty() ? "" : " msg=" + j.message()));
    }
}

package ke.geosurvey.service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Tracks background jobs and fans lifecycle events out to listeners (Observer pattern). */
public final class JobRegistry {

    private static final Logger LOG = Logger.getLogger(JobRegistry.class.getName());
    private static final Duration KEEP_FINISHED = Duration.ofHours(1);

    private final Map<UUID, Job> jobs = new ConcurrentHashMap<>();
    private final List<JobListener> listeners = new CopyOnWriteArrayList<>();
    private final Clock clock;

    public JobRegistry(Clock clock) {
        this.clock = clock;
    }

    public void addListener(JobListener listener) {
        listeners.add(listener);
    }

    Job create(UUID surveyId) {
        prune();
        Job job = new Job(surveyId);
        jobs.put(job.id(), job);
        return job;
    }

    public Optional<Job> find(UUID id) {
        return Optional.ofNullable(jobs.get(id));
    }

    public int size() {
        return jobs.size();
    }

    void publish(JobEvent.Kind kind, Job job) {
        JobEvent event = new JobEvent(kind, job);
        for (JobListener l : listeners) {
            try {
                l.onEvent(event);
            } catch (RuntimeException ex) {
                // A broken listener must never break an ingestion.
                LOG.log(Level.WARNING, "Job listener failed", ex);
            }
        }
    }

    private void prune() {
        var cutoff = clock.instant().minus(KEEP_FINISHED);
        jobs.values().removeIf(j -> j.isFinished() && j.finishedAt() != null && j.finishedAt().isBefore(cutoff));
    }
}

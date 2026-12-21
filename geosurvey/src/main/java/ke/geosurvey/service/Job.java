package ke.geosurvey.service;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Progress record for one background ingestion. Safe to read from any thread. */
public final class Job {

    public enum State { QUEUED, RUNNING, DONE, FAILED }

    private final UUID id = UUID.randomUUID();
    private final UUID surveyId;
    private final AtomicLong rowsProcessed = new AtomicLong();
    private volatile State state = State.QUEUED;
    private volatile String message = "";
    private volatile Instant finishedAt;

    Job(UUID surveyId) {
        this.surveyId = surveyId;
    }

    public UUID id() {
        return id;
    }

    public UUID surveyId() {
        return surveyId;
    }

    public State state() {
        return state;
    }

    public long rowsProcessed() {
        return rowsProcessed.get();
    }

    public String message() {
        return message;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public boolean isFinished() {
        return state == State.DONE || state == State.FAILED;
    }

    void markRunning() {
        state = State.RUNNING;
    }

    long countRow() {
        return rowsProcessed.incrementAndGet();
    }

    void markDone(String msg, Instant at) {
        message = msg;
        finishedAt = at;
        state = State.DONE;
    }

    void markFailed(String msg, Instant at) {
        message = msg;
        finishedAt = at;
        state = State.FAILED;
    }
}

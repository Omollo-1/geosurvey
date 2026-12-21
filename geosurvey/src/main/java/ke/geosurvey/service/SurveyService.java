package ke.geosurvey.service;

import ke.geosurvey.compute.CodeRules;
import ke.geosurvey.compute.FeatureBuilder;
import ke.geosurvey.compute.FeatureMetrics;
import ke.geosurvey.compute.MetricsCalculator;
import ke.geosurvey.compute.VolumeCalculator;
import ke.geosurvey.domain.Crs;
import ke.geosurvey.domain.Feature;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.domain.SurveyStatus;
import ke.geosurvey.ingest.RowResult;
import ke.geosurvey.ingest.SurveyCsvParser;
import ke.geosurvey.store.SurveyRepository;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.SurveyValidator;
import ke.geosurvey.validation.ValidationIssue;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Application service: accepts uploads, runs ingestion in the background, and answers
 * read/compute requests. Knows nothing about HTTP.
 */
public final class SurveyService implements AutoCloseable {

    public record Submission(Survey survey, Job job) { }

    private static final Logger LOG = Logger.getLogger(SurveyService.class.getName());
    private static final int BATCH_SIZE = 5_000;
    private static final int PROGRESS_EVERY = 10_000;
    private static final int MAX_STORED_PARSE_ERRORS = 1_000;

    private final SurveyRepository repo;
    private final SurveyValidator validator;
    private final JobRegistry jobs;
    private final Clock clock;
    private final ExecutorService executor;

    public SurveyService(SurveyRepository repo, SurveyValidator validator, JobRegistry jobs,
                         Clock clock, ExecutorService executor) {
        this.repo = repo;
        this.validator = validator;
        this.jobs = jobs;
        this.clock = clock;
        this.executor = executor;
    }

    // ----------------------------------------------------------------- ingestion

    /**
     * Register a survey and process {@code csv} in the background. The service takes
     * ownership of the file and deletes it when processing ends.
     *
     * @throws IllegalArgumentException for bad name/EPSG/rules (file is deleted too)
     */
    public Submission submit(Path csv, String name, String project, int epsg, String rules, String user) {
        Survey survey;
        try {
            survey = newSurvey(name, project, epsg, rules, user);
        } catch (RuntimeException ex) {
            deleteQuietly(csv);
            throw ex;
        }
        repo.create(survey);
        Job job = jobs.create(survey.id());
        try {
            executor.submit(() -> process(csv, survey, job));
        } catch (RuntimeException ex) { // executor shut down
            deleteQuietly(csv);
            fail(survey, job, "Server is shutting down");
            throw new ConflictException("Server is shutting down");
        }
        return new Submission(survey, job);
    }

    /** Fail fast on bad parameters before a (possibly huge) upload body is read. */
    public void validateSubmission(String name, String project, int epsg, String rules) {
        newSurvey(name, project, epsg, rules, "-");
    }

    private Survey newSurvey(String name, String project, int epsg, String rules, String user) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.length() > 120) {
            throw new IllegalArgumentException("Survey name is required (max 120 characters)");
        }
        String p = project == null || project.isBlank() ? "Default" : project.trim();
        if (p.length() > 120) {
            throw new IllegalArgumentException("Project name is too long (max 120 characters)");
        }
        new Crs(epsg); // validates
        String r = CodeRules.parse(rules).toSpec(); // validates and normalises
        return new Survey(UUID.randomUUID(), n, p, epsg, r, SurveyStatus.PROCESSING,
                clock.instant(), user, 0, 0, "Queued");
    }

    private void process(Path csv, Survey survey, Job job) {
        job.markRunning();
        jobs.publish(JobEvent.Kind.STARTED, job);
        try (BufferedReader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            List<SurveyPoint> all = new ArrayList<>();
            List<SurveyPoint> batch = new ArrayList<>(BATCH_SIZE);
            List<ValidationIssue> issues = new ArrayList<>();
            int[] rejected = {0};

            new SurveyCsvParser().parse(reader, row -> {
                switch (row) {
                    case RowResult.Ok ok -> {
                        all.add(ok.point());
                        batch.add(ok.point());
                        if (batch.size() >= BATCH_SIZE) {
                            repo.addPoints(survey.id(), List.copyOf(batch));
                            batch.clear();
                        }
                    }
                    case RowResult.Rejected bad -> {
                        rejected[0]++;
                        if (issues.size() < MAX_STORED_PARSE_ERRORS) {
                            issues.add(new ValidationIssue("line " + bad.line(), Severity.ERROR,
                                    "PARSE_ERROR", bad.reason()));
                        }
                    }
                }
                long n = job.countRow();
                if (n % PROGRESS_EVERY == 0) {
                    jobs.publish(JobEvent.Kind.PROGRESS, job);
                }
            });
            if (!batch.isEmpty()) {
                repo.addPoints(survey.id(), List.copyOf(batch));
            }
            if (all.isEmpty()) {
                repo.replaceIssues(survey.id(), issues);
                repo.update(survey.withCounts(0, rejected[0]));
                fail(survey.withCounts(0, rejected[0]), job, "No valid points found in the file");
                return;
            }

            issues.addAll(validator.validate(all));
            repo.replaceIssues(survey.id(), issues);

            String msg = "%d points, %d rejected rows, %d issues".formatted(all.size(), rejected[0], issues.size());
            repo.update(survey.withCounts(all.size(), rejected[0]).withStatus(SurveyStatus.READY, msg));
            job.markDone(msg, clock.instant());
            jobs.publish(JobEvent.Kind.COMPLETED, job);
        } catch (IllegalArgumentException ex) { // e.g. missing required column: the user's file, not our bug
            fail(survey, job, ex.getMessage());
        } catch (IOException | RuntimeException ex) {
            LOG.log(Level.SEVERE, "Ingestion failed for survey " + survey.id(), ex);
            fail(survey, job, "Processing failed. Check the file and try again.");
        } finally {
            deleteQuietly(csv);
        }
    }

    private void fail(Survey survey, Job job, String message) {
        try {
            Survey current = repo.find(survey.id()).orElse(survey);
            repo.update(current.withStatus(SurveyStatus.FAILED, message));
        } catch (RuntimeException ex) {
            LOG.log(Level.WARNING, "Could not record failure for survey " + survey.id(), ex);
        }
        job.markFailed(message, clock.instant());
        jobs.publish(JobEvent.Kind.FAILED, job);
    }

    // --------------------------------------------------------------------- reads

    public List<Survey> list() {
        return repo.list();
    }

    public Survey get(UUID id) {
        return repo.find(id).orElseThrow(() -> new NotFoundException("Survey not found"));
    }

    public Optional<Job> job(UUID id) {
        return jobs.find(id);
    }

    public List<ValidationIssue> issues(UUID id) {
        get(id);
        return repo.issues(id);
    }

    /** All stored points, including ones that failed validation. */
    public List<SurveyPoint> allPoints(UUID id) {
        requireReady(id);
        return repo.points(id);
    }

    /** Points with no ERROR-level issue: the ones safe to compute with. */
    public List<SurveyPoint> usablePoints(UUID id) {
        requireReady(id);
        Set<String> bad = repo.issues(id).stream()
                .filter(i -> i.severity() == Severity.ERROR)
                .map(ValidationIssue::pointId)
                .collect(Collectors.toSet());
        return repo.points(id).stream().filter(p -> !bad.contains(p.id())).toList();
    }

    public List<Feature> features(UUID id) {
        Survey s = requireReady(id);
        return FeatureBuilder.build(usablePoints(id), CodeRules.parse(s.rules()));
    }

    public List<FeatureMetrics> metrics(UUID id) {
        return MetricsCalculator.compute(features(id));
    }

    public VolumeCalculator.VolumeResult volume(UUID id, String boundaryCode, double design, double cellSize) {
        String code = boundaryCode == null ? "" : boundaryCode.trim().toUpperCase(Locale.ROOT);
        List<Feature> features = features(id);
        Feature.PolygonFeature boundary = features.stream()
                .filter(f -> f instanceof Feature.PolygonFeature && f.code().equals(code))
                .map(f -> (Feature.PolygonFeature) f)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No polygon feature with code '" + code
                        + "'. Polygon codes in this survey: "
                        + features.stream().filter(f -> f instanceof Feature.PolygonFeature)
                                .map(Feature::code).distinct().toList()));
        return VolumeCalculator.gridVolume(usablePoints(id), boundary.vertices(), design, cellSize);
    }

    public boolean delete(UUID id) {
        return repo.delete(id);
    }

    private Survey requireReady(UUID id) {
        Survey s = get(id);
        if (s.status() == SurveyStatus.PROCESSING) {
            throw new ConflictException("Survey is still being processed");
        }
        if (s.status() == SurveyStatus.FAILED) {
            throw new ConflictException("Survey processing failed: " + s.message());
        }
        return s;
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Could not delete temp file " + p, ex);
        }
    }
}

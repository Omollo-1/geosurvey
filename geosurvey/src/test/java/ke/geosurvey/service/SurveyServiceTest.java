package ke.geosurvey.service;

import ke.geosurvey.compute.FeatureMetrics;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.domain.SurveyStatus;
import ke.geosurvey.store.InMemorySurveyRepository;
import ke.geosurvey.testutil.TestData;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.SurveyValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class SurveyServiceTest {

    private InMemorySurveyRepository repo;
    private JobRegistry jobs;
    private SurveyService service;
    private final List<JobEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        repo = new InMemorySurveyRepository();
        jobs = new JobRegistry(Clock.systemUTC());
        jobs.addListener(events::add);
        service = new SurveyService(repo, new SurveyValidator(), jobs, Clock.systemUTC(),
                Executors.newVirtualThreadPerTaskExecutor());
    }

    @AfterEach
    void tearDown() {
        service.close();
    }

    private static Path csv(String content) throws IOException {
        Path p = Files.createTempFile("svc-test-", ".csv");
        Files.writeString(p, content);
        return p;
    }

    private Job await(Job job) throws InterruptedException {
        for (int i = 0; i < 200 && !job.isFinished(); i++) {
            Thread.sleep(25);
        }
        assertTrue(job.isFinished(), "job did not finish: " + job.state());
        return job;
    }

    private UUID readySurvey() throws Exception {
        var sub = service.submit(csv(TestData.SURVEY_CSV), "Test survey", "proj", 32737, "", "jerry");
        assertEquals(Job.State.DONE, await(sub.job()).state());
        return sub.survey().id();
    }

    @Test
    void ingestionStoresPointsAndRecordsIssues() throws Exception {
        UUID id = readySurvey();

        Survey s = service.get(id);
        assertEquals(SurveyStatus.READY, s.status());
        assertEquals(22, s.pointCount());
        assertEquals(1, s.rejectedCount());

        var issues = service.issues(id);
        assertEquals(6, issues.size());
        assertTrue(issues.stream().anyMatch(i -> i.rule().equals("PARSE_ERROR") && i.pointId().equals("line 24")));
        assertTrue(issues.stream().anyMatch(i -> i.rule().equals("DUPLICATE_ID") && i.pointId().equals("21")));
        // errors: parse error, duplicate id, poor precision, 85 m blunder; warnings: float solution, 1 m bump
        assertEquals(4, issues.stream().filter(i -> i.severity() == Severity.ERROR).count());
        assertEquals(2, issues.stream().filter(i -> i.severity() == Severity.WARNING).count());
    }

    @Test
    void usablePointsExcludeErrorPoints() throws Exception {
        UUID id = readySurvey();
        List<String> usable = service.usablePoints(id).stream().map(SurveyPoint::id).toList();
        assertEquals(18, usable.size());
        assertFalse(usable.contains("19"));   // 85 m elevation blunder
        assertTrue(usable.contains("16"));    // 1 m bump: warning only, kept
        assertFalse(usable.contains("20"));   // poor precision
        assertFalse(usable.contains("21"));   // duplicate id
        assertTrue(usable.contains("7"));     // warning only: float solution is kept
        assertEquals(22, service.allPoints(id).size());
    }

    @Test
    void metricsMatchHandCalculations() throws Exception {
        UUID id = readySurvey();
        List<FeatureMetrics> m = service.metrics(id);
        FeatureMetrics pond = m.stream().filter(x -> x.code().equals("POND")).findFirst().orElseThrow();
        assertEquals(1200.0, pond.areaM2(), 1e-6);
        assertEquals(140.0, pond.perimeterM(), 1e-6);
        FeatureMetrics pipe = m.stream().filter(x -> x.code().equals("PIPE")).findFirst().orElseThrow();
        assertEquals(162.16, pipe.lengthM(), 0.01);
        assertTrue(m.stream().noneMatch(x -> x.code().equals("SPILL")), "SPILL points were all excluded");
        // the 85 m blunder (point 19) must not inflate the embankment's slope length
        FeatureMetrics emb = m.stream().filter(x -> x.code().equals("EMB")).findFirst().orElseThrow();
        assertEquals(90.0, emb.lengthM(), 1e-6);
        assertTrue(emb.length3dM() > 90.0 && emb.length3dM() < 91.0, "slope length " + emb.length3dM());
    }

    @Test
    void volumeUsesTheNamedPolygonAndRejectsOthers() throws Exception {
        UUID id = readySurvey();
        var v = service.volume(id, "pond", 1650.0, 2.0);
        assertEquals(1200.0, v.areaM2(), 1e-6);   // 20 x 15 cells of 2 m, exactly tiling the rectangle
        assertTrue(v.cutM3() > 0);
        var ex = assertThrows(IllegalArgumentException.class, () -> service.volume(id, "PIPE", 1650.0, 2.0));
        assertTrue(ex.getMessage().contains("POND"), ex.getMessage());
    }

    @Test
    void customRulesChangeTheFeatures() throws Exception {
        var sub = service.submit(csv(TestData.SURVEY_CSV), "Rules", "proj", 32737, "PIPE:POLYGON", "jerry");
        await(sub.job());
        FeatureMetrics pipe = service.metrics(sub.survey().id()).stream()
                .filter(x -> x.code().equals("PIPE")).findFirst().orElseThrow();
        assertNotNull(pipe.areaM2());
        assertNull(pipe.lengthM());
    }

    @Test
    void missingColumnFailsTheSurveyWithAReadableMessage() throws Exception {
        var sub = service.submit(csv("id,e,n\n1,1,1\n"), "Bad header", "p", 32737, "", "jerry");
        assertEquals(Job.State.FAILED, await(sub.job()).state());
        Survey s = service.get(sub.survey().id());
        assertEquals(SurveyStatus.FAILED, s.status());
        assertTrue(s.message().contains("elevation"), s.message());
        assertThrows(ConflictException.class, () -> service.metrics(s.id()));
    }

    @Test
    void fileWithNoValidRowsFails() throws Exception {
        var sub = service.submit(csv("id,e,n,z\nx,y,z,w\n"), "Nothing", "p", 32737, "", "jerry");
        assertEquals(Job.State.FAILED, await(sub.job()).state());
        assertTrue(service.get(sub.survey().id()).message().contains("No valid points"));
    }

    @Test
    void badParametersAreRejectedAndTheTempFileIsDeleted() throws Exception {
        Path f = csv(TestData.SURVEY_CSV);
        assertThrows(IllegalArgumentException.class, () -> service.submit(f, "ok", "p", 4326, "", "jerry"));
        assertFalse(Files.exists(f));

        Path g = csv(TestData.SURVEY_CSV);
        assertThrows(IllegalArgumentException.class, () -> service.submit(g, "  ", "p", 32737, "", "jerry"));
        assertFalse(Files.exists(g));

        Path h = csv(TestData.SURVEY_CSV);
        assertThrows(IllegalArgumentException.class, () -> service.submit(h, "ok", "p", 32737, "POND:BLOB", "jerry"));
        assertFalse(Files.exists(h));
        assertTrue(service.list().isEmpty(), "rejected submissions must not leave surveys behind");
    }

    @Test
    void tempFileIsDeletedAfterProcessing() throws Exception {
        Path f = csv(TestData.SURVEY_CSV);
        await(service.submit(f, "s", "p", 32737, "", "jerry").job());
        assertFalse(Files.exists(f));
    }

    @Test
    void listenersSeeStartedThenCompleted() throws Exception {
        UUID id = readySurvey();
        var kinds = events.stream().filter(e -> e.job().surveyId().equals(id)).map(JobEvent::kind).toList();
        assertEquals(List.of(JobEvent.Kind.STARTED, JobEvent.Kind.COMPLETED), kinds);
    }

    @Test
    void aBrokenListenerCannotBreakIngestion() throws Exception {
        jobs.addListener(e -> {
            throw new IllegalStateException("listener bug");
        });
        UUID id = readySurvey();
        assertEquals(SurveyStatus.READY, service.get(id).status());
    }

    @Test
    void largeFilesAreStreamedInBatches() throws Exception {
        StringBuilder sb = new StringBuilder("id,code,e,n,z,fix,hrms\n");
        int n = 23_456; // not a multiple of the 5000 batch size
        for (int i = 0; i < n; i++) {
            sb.append(i).append(",TREE,").append(250000 + i * 0.5).append(',').append(9900000 + (i % 100)).append(",1650,4,0.01\n");
        }
        var sub = service.submit(csv(sb.toString()), "Big", "p", 32737, "", "jerry");
        await(sub.job());
        assertEquals(n, service.get(sub.survey().id()).pointCount());
        assertEquals(n, repo.points(sub.survey().id()).size());
        assertEquals(n, sub.job().rowsProcessed());
    }

    @Test
    void severalUploadsAtOnceAllComplete() throws Exception {
        List<Job> started = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            started.add(service.submit(csv(TestData.SURVEY_CSV), "S" + i, "p", 32737, "", "jerry").job());
        }
        for (Job j : started) {
            assertEquals(Job.State.DONE, await(j).state());
        }
        assertEquals(8, service.list().size());
    }

    @Test
    void computationsAreRefusedWhileStillProcessing() throws Exception {
        // One worker that we keep busy, so the survey stays PROCESSING
        ExecutorService single = Executors.newSingleThreadExecutor();
        CountDownLatch release = new CountDownLatch(1);
        Future<?> blocker = single.submit(() -> {
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        SurveyService slow = new SurveyService(repo, new SurveyValidator(), jobs, Clock.systemUTC(), single);
        var sub = slow.submit(csv(TestData.SURVEY_CSV), "Slow", "p", 32737, "", "jerry");

        assertEquals(SurveyStatus.PROCESSING, slow.get(sub.survey().id()).status());
        assertThrows(ConflictException.class, () -> slow.metrics(sub.survey().id()));

        release.countDown();
        blocker.get();
        await(sub.job());
        assertFalse(slow.metrics(sub.survey().id()).isEmpty());
        slow.close();
    }

    @Test
    void deleteRemovesTheSurvey() throws Exception {
        UUID id = readySurvey();
        assertTrue(service.delete(id));
        assertThrows(NotFoundException.class, () -> service.get(id));
        assertFalse(service.delete(id));
    }

    @Test
    void unknownSurveyIsNotFound() {
        assertThrows(NotFoundException.class, () -> service.get(UUID.randomUUID()));
        assertThrows(NotFoundException.class, () -> service.issues(UUID.randomUUID()));
    }

    @Test
    void finishedJobsArePrunedAfterAnHour() throws Exception {
        var clock = new ke.geosurvey.testutil.MutableClock(java.time.Instant.parse("2026-12-20T10:00:00Z"));
        JobRegistry reg = new JobRegistry(clock);
        SurveyService svc = new SurveyService(repo, new SurveyValidator(), reg, clock,
                Executors.newVirtualThreadPerTaskExecutor());
        var first = svc.submit(csv(TestData.SURVEY_CSV), "A", "p", 32737, "", "jerry");
        await(first.job());
        clock.advance(java.time.Duration.ofHours(2));
        svc.submit(csv(TestData.SURVEY_CSV), "B", "p", 32737, "", "jerry"); // creating a job triggers pruning
        assertTrue(reg.find(first.job().id()).isEmpty());
        svc.close();
    }
}

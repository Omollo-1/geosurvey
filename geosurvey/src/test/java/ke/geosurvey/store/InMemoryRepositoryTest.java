package ke.geosurvey.store;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.domain.SurveyStatus;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.ValidationIssue;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class InMemoryRepositoryTest {

    private final InMemorySurveyRepository repo = new InMemorySurveyRepository();

    private static Survey survey(String name, Instant at) {
        return new Survey(UUID.randomUUID(), name, "proj", 32737, "", SurveyStatus.PROCESSING, at, "jerry", 0, 0, null);
    }

    private static SurveyPoint pt(String id) {
        return new SurveyPoint(id, "X", 1, 2, 3, FixQuality.RTK_FIXED, 0.01);
    }

    @Test
    void createFindListNewestFirst() {
        Survey a = survey("old", Instant.parse("2026-01-01T00:00:00Z"));
        Survey b = survey("new", Instant.parse("2026-06-01T00:00:00Z"));
        repo.create(a);
        repo.create(b);
        assertEquals("new", repo.list().getFirst().name());
        assertEquals(a, repo.find(a.id()).orElseThrow());
        assertTrue(repo.find(UUID.randomUUID()).isEmpty());
    }

    @Test
    void updateReplacesTheSurvey() {
        Survey s = survey("s", Instant.now());
        repo.create(s);
        repo.update(s.withStatus(SurveyStatus.READY, "ok").withCounts(5, 1));
        Survey got = repo.find(s.id()).orElseThrow();
        assertEquals(SurveyStatus.READY, got.status());
        assertEquals(5, got.pointCount());
        assertThrows(IllegalStateException.class, () -> repo.update(survey("ghost", Instant.now())));
    }

    @Test
    void pointsKeepInsertionOrderAcrossBatches() {
        Survey s = survey("s", Instant.now());
        repo.create(s);
        repo.addPoints(s.id(), List.of(pt("1"), pt("2")));
        repo.addPoints(s.id(), List.of(pt("3")));
        assertEquals(List.of("1", "2", "3"), repo.points(s.id()).stream().map(SurveyPoint::id).toList());
        assertThrows(IllegalStateException.class, () -> repo.addPoints(UUID.randomUUID(), List.of(pt("x"))));
    }

    @Test
    void issuesAreReplacedNotAppended() {
        Survey s = survey("s", Instant.now());
        repo.create(s);
        repo.replaceIssues(s.id(), List.of(new ValidationIssue("1", Severity.ERROR, "R", "m")));
        repo.replaceIssues(s.id(), List.of(new ValidationIssue("2", Severity.WARNING, "R", "m")));
        assertEquals(1, repo.issues(s.id()).size());
        assertEquals("2", repo.issues(s.id()).getFirst().pointId());
    }

    @Test
    void deleteRemovesEverything() {
        Survey s = survey("s", Instant.now());
        repo.create(s);
        repo.addPoints(s.id(), List.of(pt("1")));
        assertTrue(repo.delete(s.id()));
        assertFalse(repo.delete(s.id()));
        assertTrue(repo.points(s.id()).isEmpty());
        assertTrue(repo.find(s.id()).isEmpty());
    }

    @Test
    void concurrentWritersDoNotLoseOrCorruptPoints() throws Exception {
        Survey s = survey("s", Instant.now());
        repo.create(s);
        int threads = 8;
        int perThread = 2_000;
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int base = t * perThread;
                fs.add(pool.submit(() -> {
                    go.await();
                    for (int i = 0; i < perThread; i++) {
                        repo.addPoints(s.id(), List.of(pt("p" + (base + i))));
                    }
                    return null;
                }));
            }
            go.countDown();
            for (var f : fs) {
                f.get();
            }
        }
        assertEquals(threads * perThread, repo.points(s.id()).size());
        assertEquals(threads * perThread, repo.points(s.id()).stream().map(SurveyPoint::id).distinct().count());
    }

    @Test
    void userRepositoryCreateIsAtomicPerUsername() {
        var users = new InMemoryUserRepository();
        var u = new ke.geosurvey.domain.User("a", "h", ke.geosurvey.domain.Role.VIEWER);
        assertTrue(users.create(u));
        assertFalse(users.create(u));
        assertEquals(1, users.list().size());
        assertFalse(users.updateRole("ghost", ke.geosurvey.domain.Role.ADMIN));
    }
}

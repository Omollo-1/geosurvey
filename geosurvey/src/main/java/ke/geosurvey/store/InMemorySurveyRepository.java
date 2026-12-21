package ke.geosurvey.store;

import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.validation.ValidationIssue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Thread-safe, non-persistent repository: used by tests and when no database is configured. */
public final class InMemorySurveyRepository implements SurveyRepository {

    private final Map<UUID, Survey> surveys = new ConcurrentHashMap<>();
    private final Map<UUID, List<SurveyPoint>> points = new ConcurrentHashMap<>();
    private final Map<UUID, List<ValidationIssue>> issues = new ConcurrentHashMap<>();

    @Override
    public void create(Survey survey) {
        if (surveys.putIfAbsent(survey.id(), survey) != null) {
            throw new IllegalStateException("Survey already exists: " + survey.id());
        }
        points.put(survey.id(), Collections.synchronizedList(new ArrayList<>()));
    }

    @Override
    public Optional<Survey> find(UUID id) {
        return Optional.ofNullable(surveys.get(id));
    }

    @Override
    public List<Survey> list() {
        return surveys.values().stream()
                .sorted(Comparator.comparing(Survey::createdAt).reversed())
                .toList();
    }

    @Override
    public void update(Survey survey) {
        if (surveys.replace(survey.id(), survey) == null) {
            throw new IllegalStateException("No such survey: " + survey.id());
        }
    }

    @Override
    public void addPoints(UUID surveyId, List<SurveyPoint> batch) {
        List<SurveyPoint> list = points.get(surveyId);
        if (list == null) {
            throw new IllegalStateException("No such survey: " + surveyId);
        }
        list.addAll(batch);
    }

    @Override
    public List<SurveyPoint> points(UUID surveyId) {
        List<SurveyPoint> list = points.get(surveyId);
        if (list == null) {
            return List.of();
        }
        synchronized (list) {
            return List.copyOf(list);
        }
    }

    @Override
    public void replaceIssues(UUID surveyId, List<ValidationIssue> newIssues) {
        issues.put(surveyId, List.copyOf(newIssues));
    }

    @Override
    public List<ValidationIssue> issues(UUID surveyId) {
        return issues.getOrDefault(surveyId, List.of());
    }

    @Override
    public boolean delete(UUID id) {
        points.remove(id);
        issues.remove(id);
        return surveys.remove(id) != null;
    }
}

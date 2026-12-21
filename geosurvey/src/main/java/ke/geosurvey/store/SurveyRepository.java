package ke.geosurvey.store;

import ke.geosurvey.domain.Survey;
import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.validation.ValidationIssue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for survey persistence. The application depends only on this interface, so
 * the in-memory implementation (tests, demos) and the PostgreSQL one are interchangeable.
 */
public interface SurveyRepository {

    void create(Survey survey);

    Optional<Survey> find(UUID id);

    /** Newest first. */
    List<Survey> list();

    void update(Survey survey);

    void addPoints(UUID surveyId, List<SurveyPoint> batch);

    /** Points in the order they were added. */
    List<SurveyPoint> points(UUID surveyId);

    void replaceIssues(UUID surveyId, List<ValidationIssue> issues);

    List<ValidationIssue> issues(UUID surveyId);

    /** @return true if a survey was deleted (points and issues go with it) */
    boolean delete(UUID id);
}

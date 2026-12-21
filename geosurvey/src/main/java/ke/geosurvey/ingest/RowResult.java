package ke.geosurvey.ingest;

import ke.geosurvey.domain.SurveyPoint;

/**
 * Outcome of parsing a single CSV row. A sealed interface means the compiler
 * forces every consumer to handle both cases (exhaustive pattern matching).
 */
public sealed interface RowResult permits RowResult.Ok, RowResult.Rejected {

    int line();

    record Ok(int line, SurveyPoint point) implements RowResult { }

    record Rejected(int line, String reason) implements RowResult { }
}

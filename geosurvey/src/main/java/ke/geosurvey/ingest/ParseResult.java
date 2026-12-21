package ke.geosurvey.ingest;

import ke.geosurvey.domain.SurveyPoint;

import java.util.List;

/** Collected outcome of parsing a whole file. */
public record ParseResult(List<SurveyPoint> points, List<RowResult.Rejected> rejected) {

    public ParseResult {
        points = List.copyOf(points);
        rejected = List.copyOf(rejected);
    }

    public int totalRows() {
        return points.size() + rejected.size();
    }
}

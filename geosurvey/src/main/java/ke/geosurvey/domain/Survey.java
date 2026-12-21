package ke.geosurvey.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One uploaded survey: Project (a label) → Survey → points → features.
 * Immutable; state changes produce a new copy via the {@code with...} methods.
 *
 * @param rules feature-code overrides, e.g. "POND:POLYGON,PIPE:LINE" (empty = defaults)
 */
public record Survey(
        UUID id,
        String name,
        String project,
        int crsEpsg,
        String rules,
        SurveyStatus status,
        Instant createdAt,
        String createdBy,
        int pointCount,
        int rejectedCount,
        String message) {

    public Crs crs() {
        return new Crs(crsEpsg);
    }

    public Survey withStatus(SurveyStatus newStatus, String newMessage) {
        return new Survey(id, name, project, crsEpsg, rules, newStatus, createdAt, createdBy,
                pointCount, rejectedCount, newMessage);
    }

    public Survey withCounts(int points, int rejected) {
        return new Survey(id, name, project, crsEpsg, rules, status, createdAt, createdBy,
                points, rejected, message);
    }
}

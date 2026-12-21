package ke.geosurvey.domain;

import java.util.Locale;

/**
 * GNSS solution quality. Only RTK_FIXED is survey-grade (centimetre level).
 */
public enum FixQuality {
    RTK_FIXED,
    RTK_FLOAT,
    DGPS,
    SINGLE,
    UNKNOWN;

    /** Lenient parser: accepts "FIXED", "rtk fixed", "4", "float", "5", etc. */
    public static FixQuality parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return UNKNOWN;
        }
        String s = raw.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
        return switch (s) {
            case "4", "FIXED", "RTK_FIXED", "FIX" -> RTK_FIXED;
            case "5", "FLOAT", "RTK_FLOAT" -> RTK_FLOAT;
            case "2", "DGPS", "DIFF" -> DGPS;
            case "1", "SINGLE", "AUTONOMOUS", "AUTO" -> SINGLE;
            default -> UNKNOWN;
        };
    }

    public boolean isSurveyGrade() {
        return this == RTK_FIXED;
    }
}

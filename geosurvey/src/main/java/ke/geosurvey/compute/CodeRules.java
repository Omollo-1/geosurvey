package ke.geosurvey.compute;

import ke.geosurvey.domain.GeometryType;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Strategy that decides which geometry a feature code produces (POND to polygon,
 * PIPE to line ...). A survey stores only its overrides as a compact string such as
 * {@code "POND:POLYGON,PIPE:LINE"}; anything not mentioned falls back to the defaults,
 * and unknown codes are plain points.
 */
public final class CodeRules {

    private static final Map<String, GeometryType> DEFAULTS = Map.ofEntries(
            Map.entry("POND", GeometryType.POLYGON),
            Map.entry("FISH POND", GeometryType.POLYGON),
            Map.entry("RESERVOIR", GeometryType.POLYGON),
            Map.entry("BOUNDARY", GeometryType.POLYGON),
            Map.entry("PLOT", GeometryType.POLYGON),
            Map.entry("BUILDING", GeometryType.POLYGON),
            Map.entry("PIPE", GeometryType.LINE),
            Map.entry("PIPELINE", GeometryType.LINE),
            Map.entry("PROPOSED PIPELINE", GeometryType.LINE),
            Map.entry("ROAD", GeometryType.LINE),
            Map.entry("EMB", GeometryType.LINE),
            Map.entry("EMBANKMENT", GeometryType.LINE),
            Map.entry("EMBANKMENT ROAD", GeometryType.LINE),
            Map.entry("SPILL", GeometryType.LINE),
            Map.entry("WATERLINE", GeometryType.LINE),
            Map.entry("WATER LINE", GeometryType.LINE),
            Map.entry("WATER LINE/PAPYRUS", GeometryType.LINE),
            Map.entry("FENCE", GeometryType.LINE));

    private final Map<String, GeometryType> overrides;

    private CodeRules(Map<String, GeometryType> overrides) {
        this.overrides = overrides;
    }

    public static CodeRules defaults() {
        return new CodeRules(Map.of());
    }

    /** Parse {@code "CODE:TYPE,CODE:TYPE"}; blank means defaults only. */
    public static CodeRules parse(String spec) {
        if (spec == null || spec.isBlank()) {
            return defaults();
        }
        Map<String, GeometryType> map = new LinkedHashMap<>();
        for (String part : spec.split(",")) {
            String[] kv = part.trim().split(":");
            if (kv.length != 2 || kv[0].isBlank()) {
                throw new IllegalArgumentException("Bad rule '" + part.trim() + "'. Use CODE:POINT|LINE|POLYGON");
            }
            try {
                map.put(kv[0].trim().toUpperCase(Locale.ROOT),
                        GeometryType.valueOf(kv[1].trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Unknown geometry type '" + kv[1].trim()
                        + "' in rule '" + part.trim() + "'. Use POINT, LINE or POLYGON");
            }
        }
        return new CodeRules(Map.copyOf(map));
    }

    public GeometryType typeFor(String code) {
        GeometryType t = overrides.get(code);
        if (t == null) {
            t = DEFAULTS.get(code);
        }
        return t == null ? GeometryType.POINT : t;
    }

    /** The overrides only, in a form {@link #parse} accepts. */
    public String toSpec() {
        return overrides.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + ":" + e.getValue())
                .collect(Collectors.joining(","));
    }
}

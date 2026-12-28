package ke.geosurvey.ingest;

import ke.geosurvey.domain.FixQuality;
import ke.geosurvey.domain.SurveyPoint;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Streaming parser for survey CSV files.
 *
 * <ul>
 *   <li>Reads line by line, so a 500 MB file never sits in memory.</li>
 *   <li>Header names are matched case-insensitively against aliases
 *       (E/Easting/X, N/Northing/Y, Z/Elevation/Height ...), so different
 *       receiver exports work without code changes.</li>
 *   <li>A bad row never aborts the file; it becomes a {@link RowResult.Rejected}.</li>
 *   <li>Supports RFC 4180 quoted fields (including embedded commas and escaped quotes).</li>
 * </ul>
 */
public final class SurveyCsvParser {

    private static final Map<String, Set<String>> ALIASES = Map.of(
            "id", Set.of("id", "point", "pointid", "name", "pt", "pointname"),
            "code", Set.of("code", "desc", "description", "featurecode"),
            "easting", Set.of("easting", "e", "x"),
            "northing", Set.of("northing", "n", "y"),
            "elevation", Set.of("elevation", "elev", "z", "h", "height"),
            "fix", Set.of("fix", "quality", "fixquality", "solution"),
            "hrms", Set.of("hrms", "hprecision", "hacc", "precision"));

    private static final String[] REQUIRED = {"id", "easting", "northing", "elevation"};

    private final char delimiter;

    public SurveyCsvParser() {
        this(',');
    }

    public SurveyCsvParser(char delimiter) {
        this.delimiter = delimiter;
    }

    /** Convenience: parse a whole file and collect the results. */
    public ParseResult parse(Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(reader);
        }
    }

    /** Parse any reader and collect the results. */
    public ParseResult parse(Reader reader) throws IOException {
        List<SurveyPoint> points = new ArrayList<>();
        List<RowResult.Rejected> rejected = new ArrayList<>();
        parse(reader, result -> {
            switch (result) {
                case RowResult.Ok ok -> points.add(ok.point());
                case RowResult.Rejected bad -> rejected.add(bad);
            }
        });
        return new ParseResult(points, rejected);
    }

    /** Streaming API: each row is pushed to the consumer as soon as it is parsed. */
    public void parse(Reader reader, Consumer<RowResult> sink) throws IOException {
        BufferedReader br = reader instanceof BufferedReader b ? b : new BufferedReader(reader);

        String headerLine = br.readLine();
        if (headerLine == null) {
            throw new IllegalArgumentException("File is empty: no header row");
        }
        if (headerLine.startsWith("\uFEFF")) {
            headerLine = headerLine.substring(1); // Excel "CSV UTF-8" byte-order mark
        }
        boolean headerlessNjengu = isHeaderlessNjengu(headerLine);
        Map<String, Integer> columns = headerlessNjengu
                ? Map.of("id", 0, "northing", 1, "easting", 2, "elevation", 3, "code", 4)
                : mapHeader(headerLine);

        int lineNo = 1;
        if (headerlessNjengu) {
            sink.accept(parseRow(lineNo, headerLine, columns));
        }
        String line;
        while ((line = br.readLine()) != null) {
            lineNo++;
            if (line.isBlank()) {
                continue;
            }
            sink.accept(parseRow(lineNo, line, columns));
        }
    }

    // ---------------------------------------------------------------- internals

    private Map<String, Integer> mapHeader(String headerLine) {
        String[] cells = split(headerLine);
        Map<String, Integer> found = new HashMap<>();
        Integer explicitCode = null;
        for (int i = 0; i < cells.length; i++) {
            String norm = normalise(cells[i]);
            for (var entry : ALIASES.entrySet()) {
                if (entry.getValue().contains(norm)) {
                    if (entry.getKey().equals("code") && norm.equals("code")) {
                        explicitCode = i;
                    } else {
                        found.putIfAbsent(entry.getKey(), i);
                    }
                }
            }
        }
        if (explicitCode != null) {
            found.put("code", explicitCode);
        }
        for (String req : REQUIRED) {
            if (!found.containsKey(req)) {
                throw new IllegalArgumentException(
                        "Missing required column '" + req + "'. Header was: " + headerLine);
            }
        }
        return found;
    }

    private boolean isHeaderlessNjengu(String firstLine) {
        String[] cells = split(firstLine);
        if (cells.length != 5) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            try {
                double value = Double.parseDouble(cells[i].trim());
                if (!Double.isFinite(value)) {
                    return false;
                }
            } catch (NumberFormatException ex) {
                return false;
            }
        }
        return true;
    }

    private RowResult parseRow(int lineNo, String line, Map<String, Integer> col) {
        try {
            String[] cells = split(line);
            String id = cell(cells, col, "id");
            String code = cell(cells, col, "code");
            double e = number(cells, col, "easting");
            double n = number(cells, col, "northing");
            double z = number(cells, col, "elevation");
            FixQuality fix = FixQuality.parse(cell(cells, col, "fix"));
            String rawHrms = cell(cells, col, "hrms");
            double hrms = rawHrms.isEmpty() ? Double.NaN : Double.parseDouble(rawHrms);
            return new RowResult.Ok(lineNo, new SurveyPoint(id, code, e, n, z, fix, hrms));
        } catch (NumberFormatException ex) {
            return new RowResult.Rejected(lineNo, "Not a number: " + ex.getMessage());
        } catch (IllegalArgumentException ex) {
            return new RowResult.Rejected(lineNo, ex.getMessage());
        }
    }

    /**
     * RFC 4180 style split of one line: a field may be wrapped in double quotes to
     * contain the delimiter, and "" inside quotes is a literal quote.
     */
    private String[] split(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    sb.append(c);
                }
            } else if (c == '"' && sb.isEmpty()) {
                inQuotes = true;
            } else if (c == delimiter) {
                fields.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("Unterminated quoted field");
        }
        fields.add(sb.toString());
        return fields.toArray(new String[0]);
    }

    private static String normalise(String header) {
        return header.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String cell(String[] cells, Map<String, Integer> col, String key) {
        Integer idx = col.get(key);
        if (idx == null) {
            return "";
        }
        if (idx >= cells.length) {
            if (Set.of("id", "easting", "northing", "elevation").contains(key)) {
                throw new IllegalArgumentException("Row has too few columns (missing '" + key + "')");
            }
            return "";
        }
        return cells[idx].trim();
    }

    private static double number(String[] cells, Map<String, Integer> col, String key) {
        String raw = cell(cells, col, key);
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Empty value for '" + key + "'");
        }
        double v = Double.parseDouble(raw);
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            throw new IllegalArgumentException("Invalid value for '" + key + "': " + raw);
        }
        return v;
    }
}

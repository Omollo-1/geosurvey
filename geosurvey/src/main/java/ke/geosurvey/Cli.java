package ke.geosurvey;

import ke.geosurvey.domain.SurveyPoint;
import ke.geosurvey.geometry.Geometry2D;
import ke.geosurvey.ingest.ParseResult;
import ke.geosurvey.ingest.SurveyCsvParser;
import ke.geosurvey.validation.SurveyValidator;
import ke.geosurvey.validation.ValidationIssue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Command line tool: parse, validate and measure a survey CSV without running the server.
 *
 * Usage: java -jar geosurvey.jar ke.geosurvey.Cli survey.csv [POLYGON_CODE] [LINE_CODE]
 */
public final class Cli {

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.err.println("Usage: geosurvey <survey.csv> [polygonCode] [lineCode]");
            System.exit(2);
        }

        ParseResult parsed = new SurveyCsvParser().parse(Path.of(args[0]));
        System.out.printf("Rows: %d  parsed: %d  rejected: %d%n",
                parsed.totalRows(), parsed.points().size(), parsed.rejected().size());
        parsed.rejected().forEach(r -> System.out.println("  line " + r.line() + ": " + r.reason()));

        SurveyValidator validator = new SurveyValidator();
        List<ValidationIssue> issues = validator.validate(parsed.points());
        System.out.println("Validation issues: " + issues.size());
        issues.forEach(i -> System.out.println("  " + i));

        Map<String, Long> byCode = parsed.points().stream()
                .collect(Collectors.groupingBy(SurveyPoint::code, TreeMap::new, Collectors.counting()));
        System.out.println("Points by code: " + byCode);

        var z = parsed.points().stream().mapToDouble(SurveyPoint::elevation).summaryStatistics();
        System.out.printf(Locale.ROOT, "Elevation: min %.3f  max %.3f  mean %.3f%n",
                z.getMin(), z.getMax(), z.getAverage());

        List<SurveyPoint> usable = validator.usablePoints(parsed.points());
        if (args.length > 1) {
            List<SurveyPoint> ring = usable.stream().filter(p -> p.code().equals(args[1].toUpperCase())).toList();
            if (ring.size() >= 3) {
                System.out.printf(Locale.ROOT, "Polygon '%s': area %.2f m2 (%.4f ha), perimeter %.2f m%n",
                        args[1], Geometry2D.area(ring), Geometry2D.area(ring) / 10_000.0,
                        Geometry2D.perimeter(ring));
            } else {
                System.out.println("Polygon '" + args[1] + "': fewer than 3 usable points");
            }
        }
        if (args.length > 2) {
            List<SurveyPoint> line = usable.stream().filter(p -> p.code().equals(args[2].toUpperCase())).toList();
            if (line.size() >= 2) {
                System.out.printf(Locale.ROOT, "Line '%s': horizontal %.2f m, slope %.2f m%n",
                        args[2], Geometry2D.length2D(line), Geometry2D.length3D(line));
            } else {
                System.out.println("Line '" + args[2] + "': fewer than 2 usable points");
            }
        }
    }
}

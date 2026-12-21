package ke.geosurvey.export;

import ke.geosurvey.compute.FeatureMetrics;
import ke.geosurvey.domain.Survey;
import ke.geosurvey.validation.Severity;
import ke.geosurvey.validation.ValidationIssue;

import java.util.List;
import java.util.Locale;

/**
 * A printable, self-contained survey report (no scripts, no external resources).
 * Use the browser's "Print to PDF" for a PDF. Every value that came from a user is
 * HTML-escaped: survey names, point ids and codes are attacker-controlled text.
 */
public final class HtmlReport {

    private static final int MAX_ISSUES_SHOWN = 200;

    private HtmlReport() { }

    public static String render(Survey s, List<FeatureMetrics> metrics, List<ValidationIssue> issues) {
        StringBuilder h = new StringBuilder(8_192);
        h.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">")
         .append("<title>").append(esc(s.name())).append(" - survey report</title>")
         .append("<style>")
         .append("body{font:16px/1.5 system-ui,sans-serif;color:#111;max-width:60rem;margin:2rem auto;padding:0 1rem}")
         .append("h1{font-size:1.6rem}h2{margin-top:2rem;border-bottom:2px solid #111}")
         .append("table{border-collapse:collapse;width:100%}th,td{border:1px solid #555;padding:.35rem .6rem;text-align:left}")
         .append("th{background:#eee}td.n{text-align:right;font-variant-numeric:tabular-nums}")
         .append(".err{font-weight:700}@media print{body{margin:0}}")
         .append("</style></head><body>");

        h.append("<h1>").append(esc(s.name())).append("</h1><table>")
         .append(row("Project", esc(s.project())))
         .append(row("Coordinate system", esc(s.crs().label()) + " (EPSG:" + s.crsEpsg() + ")"))
         .append(row("Status", esc(s.status().name())))
         .append(row("Uploaded by", esc(s.createdBy())))
         .append(row("Uploaded at", esc(s.createdAt().toString())))
         .append(row("Points", String.valueOf(s.pointCount())))
         .append(row("Rejected rows", String.valueOf(s.rejectedCount())))
         .append("</table>");

        h.append("<h2>Measured features</h2>");
        if (metrics.isEmpty()) {
            h.append("<p>No features.</p>");
        } else {
            h.append("<table><tr><th>Code</th><th>Type</th><th>Points</th><th>Length (m)</th>")
             .append("<th>Slope length (m)</th><th>Area (m&sup2;)</th><th>Area (ha)</th><th>Perimeter (m)</th></tr>");
            for (FeatureMetrics m : metrics) {
                h.append("<tr><td>").append(esc(m.code().isEmpty() ? "(none)" : m.code())).append("</td>")
                 .append("<td>").append(esc(m.type().name())).append("</td>")
                 .append("<td class=\"n\">").append(m.pointCount()).append("</td>")
                 .append(cell(m.lengthM(), 2)).append(cell(m.length3dM(), 2))
                 .append(cell(m.areaM2(), 2))
                 .append(cell(m.areaM2() == null ? null : m.areaM2() / 10_000.0, 4))
                 .append(cell(m.perimeterM(), 2))
                 .append("</tr>");
            }
            h.append("</table>");
        }

        long errors = issues.stream().filter(i -> i.severity() == Severity.ERROR).count();
        long warnings = issues.size() - errors;
        h.append("<h2>Data quality</h2><p>").append(errors).append(" errors, ").append(warnings)
         .append(" warnings. Points with errors are excluded from all measurements above.</p>");
        if (!issues.isEmpty()) {
            h.append("<table><tr><th>Severity</th><th>Point</th><th>Rule</th><th>Detail</th></tr>");
            issues.stream().limit(MAX_ISSUES_SHOWN).forEach(i -> h
                    .append(i.severity() == Severity.ERROR ? "<tr class=\"err\">" : "<tr>")
                    .append("<td>").append(esc(i.severity().name())).append("</td>")
                    .append("<td>").append(esc(i.pointId())).append("</td>")
                    .append("<td>").append(esc(i.rule())).append("</td>")
                    .append("<td>").append(esc(i.message())).append("</td></tr>"));
            h.append("</table>");
            if (issues.size() > MAX_ISSUES_SHOWN) {
                h.append("<p>Showing the first ").append(MAX_ISSUES_SHOWN).append(" of ")
                 .append(issues.size()).append(" issues.</p>");
            }
        }
        h.append("</body></html>");
        return h.toString();
    }

    public static String esc(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String row(String label, String valueHtml) {
        return "<tr><th>" + label + "</th><td>" + valueHtml + "</td></tr>";
    }

    private static String cell(Double v, int decimals) {
        return v == null ? "<td class=\"n\">-</td>"
                : "<td class=\"n\">" + String.format(Locale.ROOT, "%,." + decimals + "f", v) + "</td>";
    }
}

package ke.geosurvey.export;

import ke.geosurvey.domain.SurveyPoint;

import java.util.List;
import java.util.Locale;

/**
 * Writes points back to CSV (RFC 4180 quoting). Point ids and codes are user-supplied text:
 * if one starts with a character a spreadsheet treats as a formula ({@code = + - @}), it is
 * prefixed with a single quote so opening the export in Excel cannot run attacker-chosen
 * formulas ("CSV injection").
 */
public final class CsvExporter {

    private CsvExporter() { }

    public static String points(List<SurveyPoint> points) {
        StringBuilder sb = new StringBuilder("Point,Code,Easting,Northing,Elevation,Fix,HRMS\r\n");
        for (SurveyPoint p : points) {
            sb.append(text(p.id())).append(',')
              .append(text(p.code())).append(',')
              .append(num(p.easting(), 3)).append(',')
              .append(num(p.northing(), 3)).append(',')
              .append(num(p.elevation(), 3)).append(',')
              .append(p.fix().name()).append(',')
              .append(Double.isNaN(p.hrms()) ? "" : num(p.hrms(), 3))
              .append("\r\n");
        }
        return sb.toString();
    }

    static String text(String s) {
        String v = s;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            v = "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    private static String num(double v, int decimals) {
        return String.format(Locale.ROOT, "%." + decimals + "f", v);
    }
}

package ke.geosurvey.logging;

import ke.geosurvey.json.Json;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

/**
 * One JSON object per line on stdout: easy for Docker, Loki, CloudWatch or {@code jq}.
 * Because every message goes through the JSON writer, an attacker cannot forge extra
 * log lines by putting newlines in a URL or a filename (log injection).
 */
public final class LogSetup {

    private LogSetup() { }

    public static void configure() {
        Logger root = Logger.getLogger("");
        for (Handler h : root.getHandlers()) {
            root.removeHandler(h);
        }
        root.addHandler(new FlushingHandler());
        root.setLevel(Level.INFO);
    }

    private static final class FlushingHandler extends StreamHandler {
        FlushingHandler() {
            super(System.out, new JsonFormatter());
        }

        @Override
        public synchronized void publish(LogRecord record) {
            super.publish(record);
            flush();
        }
    }

    static final class JsonFormatter extends Formatter {
        @Override
        public String format(LogRecord r) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("ts", Instant.ofEpochMilli(r.getMillis()).toString());
            line.put("level", r.getLevel().getName());
            line.put("logger", r.getLoggerName());
            line.put("msg", formatMessage(r));
            if (r.getThrown() != null) {
                StringWriter sw = new StringWriter();
                r.getThrown().printStackTrace(new PrintWriter(sw));
                String trace = sw.toString();
                line.put("error", trace.length() > 4_000 ? trace.substring(0, 4_000) : trace);
            }
            return Json.write(line) + System.lineSeparator();
        }
    }
}

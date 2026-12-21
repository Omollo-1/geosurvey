package ke.geosurvey.tools;

import ke.geosurvey.compute.VolumeCalculator;
import ke.geosurvey.service.Job;
import ke.geosurvey.service.JobRegistry;
import ke.geosurvey.service.SurveyService;
import ke.geosurvey.store.InMemorySurveyRepository;
import ke.geosurvey.validation.SurveyValidator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * Ingestion benchmark: {@code java -cp target/classes ke.geosurvey.tools.Benchmark [points]}.
 * Generates a synthetic survey, then times the full pipeline (stream-parse, store, validate)
 * and the downstream computations. Numbers depend on your machine; run it on yours and
 * report those, with the hardware, in your write-up.
 */
public final class Benchmark {

    private Benchmark() { }

    public static void main(String[] args) throws Exception {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 100_000;
        Path csv = Files.createTempFile("geosurvey-bench-", ".csv");
        long t0 = System.nanoTime();
        generate(csv, n);
        System.out.printf(Locale.ROOT, "generated %,d points (%.1f MB) in %d ms%n",
                n, Files.size(csv) / 1e6, ms(t0));

        var repo = new InMemorySurveyRepository();
        var clock = Clock.systemUTC();
        try (SurveyService service = new SurveyService(repo, new SurveyValidator(), new JobRegistry(clock), clock,
                Executors.newVirtualThreadPerTaskExecutor())) {

            long t1 = System.nanoTime();
            var sub = service.submit(csv, "Benchmark", "bench", 32737, "", "bench");
            Job job = sub.job();
            while (!job.isFinished()) {
                Thread.sleep(5);
            }
            long ingest = ms(t1);
            if (job.state() != Job.State.DONE) {
                throw new IllegalStateException("benchmark job failed: " + job.message());
            }
            UUID id = sub.survey().id();
            System.out.printf(Locale.ROOT, "ingest (parse + store + validate): %,d ms  =>  %,.0f points/s  [%s]%n",
                    ingest, n / (ingest / 1000.0), job.message());

            long t2 = System.nanoTime();
            int features = service.features(id).size();
            System.out.printf(Locale.ROOT, "build %d features from usable points: %d ms%n", features, ms(t2));

            long t3 = System.nanoTime();
            var metrics = service.metrics(id);
            System.out.printf(Locale.ROOT, "metrics for %d feature groups: %d ms%n", metrics.size(), ms(t3));

            long t4 = System.nanoTime();
            VolumeCalculator.VolumeResult v = service.volume(id, "POND", 1650.0, 5.0);
            System.out.printf(Locale.ROOT, "volume over 1 km x 1 km pond, 5 m cells (%,d cells): %d ms  cut=%,.0f fill=%,.0f m3%n",
                    v.cells(), ms(t4), v.cutM3(), v.fillM3());
        }
        System.out.printf(Locale.ROOT, "JVM: %s, %d cores, max heap %d MB%n",
                System.getProperty("java.version"), Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / (1024 * 1024));
    }

    private static void generate(Path file, int n) throws IOException {
        Random rnd = new Random(42);
        try (BufferedWriter w = Files.newBufferedWriter(file)) {
            w.write("Point,Code,Easting,Northing,Elevation,Fix,HRMS\n");
            // a 1 km square pond boundary
            w.write("B1,POND,250000.000,9900000.000,1650.0,FIXED,0.010\n");
            w.write("B2,POND,251000.000,9900000.000,1650.0,FIXED,0.010\n");
            w.write("B3,POND,251000.000,9901000.000,1650.0,FIXED,0.010\n");
            w.write("B4,POND,250000.000,9901000.000,1650.0,FIXED,0.010\n");
            for (int i = 0; i < n - 4; i++) {
                double e = 250000 + rnd.nextDouble() * 1000;
                double nn = 9900000 + rnd.nextDouble() * 1000;
                double z = 1650 + Math.sin(e / 90) * 0.8 + rnd.nextGaussian() * 0.02;
                String fix = rnd.nextInt(50) == 0 ? "FLOAT" : "FIXED";
                w.write(String.format(Locale.ROOT, "P%d,%s,%.3f,%.3f,%.3f,%s,%.3f%n",
                        i, i % 10 == 0 ? "EMB" : "TREE", e, nn, z, fix, 0.008 + rnd.nextDouble() * 0.02));
            }
        }
    }

    private static long ms(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000;
    }
}

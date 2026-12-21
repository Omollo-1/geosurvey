package ke.geosurvey;

import ke.geosurvey.config.AppConfig;
import ke.geosurvey.logging.LogSetup;

import java.util.logging.Logger;

/** Entry point: {@code java -jar geosurvey.jar} (configuration comes from environment variables). */
public final class Main {

    private Main() { }

    public static void main(String[] args) throws Exception {
        LogSetup.configure();
        Logger log = Logger.getLogger(Main.class.getName());
        Application app;
        try {
            app = Application.start(AppConfig.fromEnv(System.getenv()));
        } catch (IllegalArgumentException ex) {
            log.severe("Invalid configuration: " + ex.getMessage());
            System.exit(2);
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutting down");
            app.close();
        }, "shutdown"));
        Thread.currentThread().join(); // the server runs on its own threads
    }
}

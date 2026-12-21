package ke.geosurvey;

import ke.geosurvey.api.ApiServer;
import ke.geosurvey.config.AppConfig;
import ke.geosurvey.security.AuthService;
import ke.geosurvey.security.JwtService;
import ke.geosurvey.security.PasswordHasher;
import ke.geosurvey.service.JobRegistry;
import ke.geosurvey.service.LoggingJobListener;
import ke.geosurvey.service.SurveyService;
import ke.geosurvey.store.Db;
import ke.geosurvey.store.InMemorySurveyRepository;
import ke.geosurvey.store.InMemoryUserRepository;
import ke.geosurvey.store.JdbcSurveyRepository;
import ke.geosurvey.store.JdbcUserRepository;
import ke.geosurvey.store.Migrator;
import ke.geosurvey.store.SurveyRepository;
import ke.geosurvey.store.UserRepository;
import ke.geosurvey.validation.SurveyValidator;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.logging.Logger;

/** Composition root: the only place that knows which concrete classes are wired together. */
public final class Application implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(Application.class.getName());
    private static final String PASSWORD_ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final ApiServer server;
    private final SurveyService surveys;

    private Application(ApiServer server, SurveyService surveys) {
        this.server = server;
        this.surveys = surveys;
    }

    public static Application start(AppConfig config) throws IOException {
        return start(config, Clock.systemUTC());
    }

    public static Application start(AppConfig config, Clock clock) throws IOException {
        SurveyRepository surveyRepo;
        UserRepository userRepo;
        if (config.dbUrl() != null) {
            Db db = Db.of(config.dbUrl(), config.dbUser(), config.dbPassword());
            Migrator.migrate(db);
            surveyRepo = new JdbcSurveyRepository(db);
            userRepo = new JdbcUserRepository(db);
            LOG.info("Using PostgreSQL storage");
        } else {
            surveyRepo = new InMemorySurveyRepository();
            userRepo = new InMemoryUserRepository();
            LOG.warning("GEOSURVEY_DB_URL not set: using in-memory storage, all data is lost on restart");
        }
        if (config.jwtSecretGenerated()) {
            LOG.warning("GEOSURVEY_JWT_SECRET not set: generated a random one, logins will not survive a restart");
        }

        JwtService jwt = new JwtService(config.jwtSecret(), config.tokenTtl(), clock);
        AuthService auth = new AuthService(userRepo, new PasswordHasher(config.pbkdf2Iterations()), jwt, clock);
        seedAdmin(auth, config);

        JobRegistry jobs = new JobRegistry(clock);
        jobs.addListener(new LoggingJobListener());
        SurveyService surveys = new SurveyService(surveyRepo, new SurveyValidator(), jobs, clock,
                Executors.newVirtualThreadPerTaskExecutor());

        ApiServer server = new ApiServer(config, surveys, auth, userRepo, jwt);
        server.start();
        LOG.info("GeoSurvey listening on port " + server.port());
        return new Application(server, surveys);
    }

    public int port() {
        return server.port();
    }

    @Override
    public void close() {
        server.close();
        surveys.close();
    }

    private static void seedAdmin(AuthService auth, AppConfig config) {
        String password = config.adminPassword();
        boolean generated = password == null;
        if (generated) {
            password = randomPassword();
        }
        if (auth.seedAdmin(config.adminUser(), password) && generated) {
            // Shown exactly once, because nothing else stores it in clear text.
            LOG.warning("Created admin user '" + config.adminUser() + "' with generated password: " + password
                    + "   (set GEOSURVEY_ADMIN_PASSWORD to choose your own)");
        }
    }

    private static String randomPassword() {
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder(20);
        for (int i = 0; i < 20; i++) {
            sb.append(PASSWORD_ALPHABET.charAt(r.nextInt(PASSWORD_ALPHABET.length())));
        }
        return sb.toString();
    }
}

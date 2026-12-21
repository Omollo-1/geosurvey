# Validation report

**Run date:** 2026-12-21

## Completed checks

| Check | Result |
|---|---|
| `mvn test` | Passed: 145 tests, 0 failures, 0 errors, 0 skipped. |
| `mvn -B clean verify` | Passed: 145 tests, 0 failures, 0 errors, 0 skipped. This covers the CI workflow's Maven verification job. |
| Application package | `clean verify` produced the runnable jar; its runtime bundle contains only the PostgreSQL driver and not the provided Spring Boot dependencies. |
| Local browser smoke test | Passed against the packaged app using in-memory storage: health endpoint returned `{"status":"ok"}`, admin login succeeded, and the dashboard rendered. OpenStreetMap tiles loaded successfully. |

Maven was not installed on the machine, so Apache Maven 3.9.9 was bootstrapped in a temporary directory. Maven Central resolved the project dependencies; no dependency versions needed changing. The installed Java runtime was 27.0.1, while the Maven compiler targets Java 21.

Spring Boot Web starter 4.2.1 is declared in `pom.xml` with `provided` scope, so it is available during compilation and tests but is not copied into the runtime bundle. The project still starts and serves requests with the JDK HTTP server; no Spring Boot application or plugin configuration was added.

The browser check exposed a Content Security Policy omission: the map uses `https://tile.openstreetmap.org`, but the policy only allowed its subdomains. The policy now permits the tile host, and the API test asserts that permission.

## Checks still requiring PostgreSQL credentials, Docker, or GitHub Actions

| Check | Result |
|---|---|
| `JdbcSurveyRepositoryIT` against PostgreSQL | **Not verified against a database.** Running the isolated test without `GEOSURVEY_TEST_DB_URL` produced 7 skipped tests, as designed. The local PostgreSQL service requires credentials that are not configured in the project `.env`. |
| `docker compose up --build` | **Not run successfully.** The command was attempted, but Docker is not installed/available. |
| Full GitHub Actions workflow | **Not run.** The local Maven verification job passed, but the workflow's PostgreSQL-service and Docker-image jobs require Docker. No remote Actions runs were listed for the repository during this check. |

The integration test truncates GeoSurvey tables; use a scratch database only.

## Local database and dataset follow-up

The PostgreSQL 18 Windows service is running and accepting connections, but its `postgres` role requires a password and the ignored project `.env` is not present. No database or GeoSurvey connection has been created yet. Fresh installations now use standard PostgreSQL numeric coordinate columns and do not require PostGIS. A migration converts coordinates from the earlier PostGIS schema when upgrading an existing database.

The CSV parser accepted all 591 MARIKI rows with no rejected rows (28 validation issues). NJENGU has no header, so a temporary import copy was given the header `Point,Northing,Easting,Elevation,Code`; all 887 rows parsed with no rejections (1,008 validation issues). The original NJENGU file remains unchanged. The user confirmed both surveys use WGS 84 / UTM zone 37S (EPSG:32737). `sample_survey.csv` has been removed as requested. Database import is pending local PostgreSQL credentials in `.env`.

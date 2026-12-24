# Validation report

**Run date:** 2026-12-21

## Completed checks

| Check | Result |
|---|---|
| `mvn test` | Passed: 145 tests, 0 failures, 0 errors, 0 skipped. |
| `mvn -B clean verify` | Passed: 145 tests, 0 failures, 0 errors, 0 skipped. This covers the CI workflow's Maven verification job. |
| Application package | `mvn -B -DskipTests package` produced the runnable jar; its runtime bundle contains only the PostgreSQL driver and not the provided Spring Boot dependencies. |
| PostgreSQL integration test | Passed against the isolated `geosurvey_test` database on PostgreSQL 18: 7 tests, 0 failures, 0 errors, 0 skipped. |
| PostgreSQL-backed application | The packaged app started, applied migrations V1 and V2, and returned `{"status":"ok"}` from `/api/health` on `127.0.0.1:18080`. |
| Local browser smoke test | Previously passed against the packaged app: admin login and dashboard rendered, and OpenStreetMap tiles loaded successfully. |

Maven was not installed on the machine, so Apache Maven 3.9.9 was bootstrapped in a temporary directory. Maven Central resolved the project dependencies; no dependency versions needed changing. The installed Java runtime was 27.0.1, while the Maven compiler targets Java 21.

Spring Boot Web starter 4.2.1 is declared in `pom.xml` with `provided` scope, so it is available during compilation and tests but is not copied into the runtime bundle. The project still starts and serves requests with the JDK HTTP server; no Spring Boot application or plugin configuration was added.

The browser check exposed a Content Security Policy omission: the map uses `https://tile.openstreetmap.org`, but the policy only allowed its subdomains. The policy now permits the tile host, and the API test asserts that permission.

## Checks still requiring PostgreSQL credentials, Docker, or GitHub Actions

| Check | Result |
|---|---|
| `JdbcSurveyRepositoryIT` against PostgreSQL | **Passed.** Ran with `GEOSURVEY_TEST_DB_URL` pointed at the isolated `geosurvey_test` database; it truncates GeoSurvey tables, so it was not run against the imported-data database. |
| `docker compose up --build` | **Not run successfully.** The command was attempted, but Docker is not installed/available. |
| Full GitHub Actions workflow | **Not run.** The local Maven verification job passed, but the workflow's PostgreSQL-service and Docker-image jobs require Docker. No remote Actions runs were listed for the repository during this check. |

The integration test truncates GeoSurvey tables; use a scratch database only.

## Local database and dataset follow-up

The PostgreSQL 18 Windows service is running on `127.0.0.1:5432`. The `geosurvey` role and `geosurvey` database were created, and the ignored project `.env` now holds the local connection settings and generated application secrets. The packaged app connected to that database and applied both schema migrations. Fresh installations use standard PostgreSQL numeric coordinate columns and do not require PostGIS. A migration converts coordinates from the earlier PostGIS schema when upgrading an existing database.

Both surveys were imported through the production ingestion service using the user-confirmed WGS 84 / UTM zone 37S (EPSG:32737). MARIKI is `READY` with 591 stored points, 0 rejected rows, and 28 validation issues. NJENGU is `READY` with 887 stored points, 0 rejected rows, and 1,008 validation issues. The original headerless NJENGU CSV was preserved; its working import copy used `Point,Northing,Easting,Elevation,Code`. The import assigned line geometry to clearly linear feature codes and polygon geometry to `FISH POND`; all other unrecognized codes remain points. `sample_survey.csv` has been removed as requested.

An independent reverse-geocode check of a representative NJENGU coordinate (`-0.370398, 36.921073`) returned Mweiga Ward, Kieni West, Nyeri, Kenya in OpenStreetMap's Nominatim service. This supports UTM zone 37S and the existing EPSG:32737 assignment; it does not independently establish the source datum, so the CRS was not changed. The exact place name “Njengu” was not independently confirmed. All 887 imported NJENGU records share the same northing, so the feature extent is nearly one-dimensional. The map now pads narrow extents to at least 500 m, fits the selected survey, labels line and polygon features, and shows point labels on hover. Source: [Nominatim reverse lookup](https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=-0.3703983772&lon=36.9210732281).

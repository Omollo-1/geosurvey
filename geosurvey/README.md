# GeoSurvey Platform

> **North star (target):** A surveyor uploads a raw RTK file and gets a checked DXF plan and QA report in under five minutes. *(DXF export is not implemented yet; see [Known limits](#known-limits).)*

A Java 21 backend and web app for field survey data. Upload an RTK GNSS CSV, and GeoSurvey
parses it, flags bad points, builds features (polygons, lines, points), measures them,
computes cut/fill volumes, shows everything on a map, and exports CSV and a printable report.

Built as a Java capstone with a framework-free HTTP server: the current application uses
the JDK's built-in HTTP server, JDBC and `javax.crypto`. Spring Boot's Web starter is declared
in provided scope for future integration but is not used to start or serve the application.

## Run it

```bash
mvn test                                   # 140+ unit and end-to-end tests
mvn package
GEOSURVEY_ADMIN_PASSWORD='choose-one' java -jar target/geosurvey.jar
# open http://localhost:8080 and sign in as "admin"
```

With no database configured it uses in-memory storage (data is lost on restart).
For PostgreSQL:

```bash
cp .env.example .env        # set DB_PASSWORD, GEOSURVEY_JWT_SECRET, GEOSURVEY_ADMIN_PASSWORD
docker compose up --build   # app on :8080, database not exposed
```

Command line only (no server): `java -cp target/classes ke.geosurvey.Cli sample-data/MARIKI_labelled.csv`

### Configuration (environment variables)

| Variable | Default | Meaning |
|---|---|---|
| `GEOSURVEY_PORT` / `GEOSURVEY_HOST` | 8080 / 0.0.0.0 | where to listen |
| `GEOSURVEY_JWT_SECRET` | random per start | 32+ chars; set it or every restart logs everyone out |
| `GEOSURVEY_ADMIN_USER` / `_PASSWORD` | admin / generated and logged once | first admin account |
| `GEOSURVEY_DB_URL`, `_DB_USER`, `_DB_PASSWORD` | unset = memory | `jdbc:postgresql://host:5432/db` (set for local PostgreSQL outside Docker) |
| `PGHOST`, `PGPORT`, `PGUSER`, `PGPASSWORD` | local PostgreSQL admin settings | used only during local database setup outside Docker; keep real values only in ignored `.env` |
| `GEOSURVEY_MAX_UPLOAD_MB` | 100 | CSV upload limit |
| `GEOSURVEY_TOKEN_HOURS` | 8 | login lifetime |
| `GEOSURVEY_PBKDF2_ITERATIONS` | 210000 | password hashing cost |

## Your data

Survey CSV can include a header row. Column names are matched flexibly (`E/Easting/X`, `N/Northing/Y`,
`Z/Elevation/Height`, `Point/ID/Name`, `Code/Desc`, `Fix/Quality`, `HRMS/Precision`).
When both `Code` and `Description` columns are present, `Code` takes precedence;
id, easting, northing and elevation are required. Quoted fields and Excel's UTF-8 BOM work.

The bundled datasets are `sample-data/MARIKI_labelled.csv` and `sample-data/NJENGU.csv`.
NJENGU's headerless format is detected directly (`Point,Northing,Easting,Elevation,Code`
column order). Both files are confirmed as WGS 84 / UTM zone 37S (EPSG:32737). The earlier
`sample_survey.csv` demo has been removed. **Known data caveat:** all 887 rows in the bundled
`NJENGU.csv` currently share the same northing (`9959032.699`, 885 unique eastings), so the
imported survey renders as a nearly 1D east–west line until corrected source coordinates are supplied.

**Coordinates must be WGS 84 UTM** (EPSG 32636, 32637, 32736, 32737 for Kenya). Arc 1960
data (EPSG 21035-21037...) is rejected rather than guessed at: it needs a datum
transformation first, otherwise it plots about 200 m off.

Feature codes decide geometry: `POND, FISH POND, RESERVOIR, BOUNDARY, PLOT, BUILDING` are polygons;
`PIPE, PIPELINE, PROPOSED PIPELINE, ROAD, EMB, EMBANKMENT, EMBANKMENT ROAD, SPILL,
FENCE, WATERLINE, WATER LINE, WATER LINE/PAPYRUS` are lines; anything else is points.
Override per survey with `rules=POND:POLYGON,TANK:POINT`. Vertex order is survey order.

A point with an ERROR (duplicate id, hrms above 5 cm, impossible elevation, or an elevation
blunder more than 5 m from its feature's median) is excluded from all measurements.
Warnings (float solution, small elevation bump, near-duplicate position) are kept and shown.

## API

All JSON, `Authorization: Bearer <token>` except where marked public.

| | | role |
|---|---|---|
| `GET /api/health` | liveness | public |
| `POST /api/auth/register`, `/login` | create viewer account, get token | public |
| `GET /api/auth/me` | who am I | viewer |
| `GET /api/users`, `PUT /api/users/{name}/role` | manage roles | admin |
| `POST /api/surveys?name=&project=&epsg=&rules=` | body = CSV; returns 202 + job id | surveyor |
| `GET /api/jobs/{id}` | ingestion progress | viewer |
| `GET /api/surveys`, `/{id}`, `/{id}/issues`, `/{id}/metrics` | read | viewer |
| `GET /api/surveys/{id}/geojson?points=false` | RFC 7946 FeatureCollection (lon/lat) | viewer |
| `POST /api/surveys/{id}/volume` | `{boundaryCode, designElevation, cellSize}` | viewer |
| `GET /api/surveys/{id}/export.csv`, `/report` | download, printable HTML report | viewer |
| `DELETE /api/surveys/{id}` | delete | admin |

Roles are re-read on every request, so a demotion takes effect immediately, not when the
token expires.

## Architecture

```
ke.geosurvey
 |- domain      SurveyPoint, Crs, Feature (sealed), Survey, User, Role ...  (records, enums)
 |- ingest      SurveyCsvParser (streaming, RFC 4180), RowResult (sealed)
 |- validation  SurveyValidator: 6 rules, robust median/MAD outlier test per feature code
 |- geometry    Geometry2D (area, length, point-in-polygon), UtmProjection (Krüger series)
 |- compute     CodeRules (strategy), FeatureBuilder (factory), MetricsCalculator, VolumeCalculator
 |- export      GeoJsonWriter, CsvExporter, HtmlReport
 |- service     SurveyService, JobRegistry + JobListener (observer), virtual-thread ingestion
 |- store       SurveyRepository / UserRepository ports; in-memory and PostgreSQL (plain JDBC) adapters; Migrator
 |- security    PasswordHasher (PBKDF2), JwtService (HS256), AuthService (lockout)
 |- api         ApiServer (routing, auth, headers), AuthHandlers, SurveyHandlers, Request/Response
 |- config, logging, tools (Benchmark), Application (composition root), Main, Cli
```

Dependencies point inward: `api` and `store` know the domain; the domain knows neither.
Coordinates are stored as ordinary numeric columns; geospatial calculations are performed in Java.
Swapping in-memory for PostgreSQL is one line in `Application`.

## Java concepts exercised, and where

records and compact constructors (`SurveyPoint`), enums with behaviour (`FixQuality`, `Role`),
sealed interfaces with exhaustive pattern `switch` (`Feature`, `RowResult`), generics and
collections, streams and collectors, NIO file streaming, try-with-resources, functional
interfaces, text blocks, `ConcurrentHashMap`/atomics/`parallel` streams (`VolumeCalculator`),
virtual threads (`ApiServer`, ingestion), JDBC with transactions and batching, `javax.crypto`,
custom exceptions mapped to HTTP statuses, `java.util.logging` with a JSON formatter, JUnit 5.

## Security decisions worth knowing

PBKDF2 with per-password salt and a stored work factor; constant-time comparisons; JWT header
pinned (no `alg: none`); unknown-user and wrong-password are indistinguishable and equally
slow; 5 failures lock a username for 60 s; self-registration is VIEWER only; every SQL
statement is parameterised; HTML report and UI escape all user text (the UI never uses
`innerHTML`); CSV export neutralises spreadsheet formulas; upload size is enforced while
streaming; error responses never contain stack traces; logs are JSON so URLs cannot forge
log lines; CSP, `nosniff`, `X-Frame-Options`, `no-store` on responses.

## Testing and verification

The Maven unit and end-to-end suite contains 145+ tests. The latest `mvn test` and
`mvn -B clean verify` runs passed, and the PostgreSQL integration test
(`JdbcSurveyRepositoryIT`, 7 tests) passed against PostgreSQL 18. The packaged application
was also smoke-tested in a real browser. The Docker Compose stack and full GitHub Actions
workflow still require a machine with Docker available. See the
[validation report](docs/VALIDATION_REPORT.md) for exact results and remaining checks.

## Known limits

- Volume is an IDW grid: cost grows with cells x nearby points (40,000 cells x 100,000 points
  took 2.7 s on 2 cores). A k-d tree is the next step. Boundary cells are all-in/all-out.
- UTM/WGS 84 only; no Arc 1960 datum shift. No shapefile/DXF/PDF export (they need GeoTools or
  similar; print the HTML report to PDF).
- `DriverManager` opens a connection per call. Use HikariCP under real load (`Db` is a one-method interface for this).
- One role check per request reads the user store; add a cache if that becomes hot.
- Project is a label on a survey, not a separate entity.
- Spring Boot's Web starter is a provided dependency only; the app still runs on the JDK HTTP server.
  Porting is straightforward because `service`, `compute` and `store` do not depend on the
  HTTP layer: replace `api` and `Application` with controllers and beans.

Benchmark: `java -cp target/classes ke.geosurvey.tools.Benchmark 100000`.
On the authoring sandbox (2 cores, in-memory storage): 100,000 points parsed, stored and
validated in about 0.4 s. Measure and report your own hardware.

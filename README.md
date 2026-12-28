# GeoSurvey

Upload RTK GNSS survey data as CSV, check it for errors, measure it, view it on a map and export it.
Java 21 backend and web app, with in-memory or PostgreSQL storage.

| Path | Contents |
|---|---|
| [geosurvey/](geosurvey/README.md) | The application: how to run it, configuration, API, architecture |
| [.github/bot/](.github/bot/README.md) | Repository bot: issue triage, pull request checks, reports, email alerts |
| [.github/workflows/](.github/workflows) | CI, survey data check, release and bot workflows |

## Quick start

Needs JDK 21 or later and Maven.

```bash
cd geosurvey
mvn package
GEOSURVEY_ADMIN_PASSWORD='choose-one' java -jar target/geosurvey.jar
# open http://localhost:8080 and sign in as "admin"
```

## Tests

```bash
mvn -f geosurvey/pom.xml verify                  # application
python3 -m unittest discover -s .github/bot      # bot (standard library only)
```

# Capstone guide: turning this into a grade

## Make it yours before you submit
1. Run `mvn test`, then the app, then upload **your own MARIKI or NJENGU CSV**. If the header
   is rejected, add your column names to the alias table in `SurveyCsvParser`.
2. Check your CRS. If your receiver output is Arc 1960 UTM, you must transform to WGS 84 first
   (QGIS: Reproject layer) or the web map will be roughly 200 m off. Say this in your report.
3. Run `JdbcSurveyRepositoryIT` against PostgreSQL and `docker compose up`. Fix whatever breaks;
   those two pieces are the only ones never executed against real infrastructure.
4. Run the benchmark on your laptop and report **your** numbers with your hardware.
5. Open the UI in a browser, upload, click every button, and fix what looks wrong.

## Report outline (about 25 pages)
1. Problem: manual survey QA is slow and error-prone (use a real example from your internship data).
2. Requirements: functional list, plus non-functional (security, performance, reliability).
3. Architecture: the package diagram from the README, and *why* ports and adapters.
4. Key design decisions (below), each with the alternative you rejected.
5. Algorithms: UTM projection (Krüger series), shoelace area, ray casting, IDW cut/fill, median/MAD outliers.
6. Concurrency: virtual threads, job registry, parallel rows in volume, thread-safe repository.
7. Security: threat list and the control for each.
8. Testing: pyramid (unit, service, end-to-end), the bugs the tests caught, coverage you can honestly claim.
9. Evaluation: benchmark, accuracy check of volumes against a hand calculation or QGIS result.
10. Limitations and future work (copy from README, add what you learn).

## Design decisions you should be able to defend
- **No framework.** Chosen so every layer is explainable. Cost: hand-written routing and JSON.
  Be ready to say how you would port it to Spring Boot and what you would gain.
- **Median/MAD instead of mean/std-dev for outliers.** A blunder inflates the mean and standard
  deviation, hiding itself. The median does not move. Tested per feature code, because a sloping
  pipeline is not an outlier against a flat pond.
- **Two severities.** ERROR points are excluded from measurements; WARNING points are kept.
  Found during testing: an 85 m elevation typo inflated an embankment's slope length from 90 m to 175 m
  while it was only a warning. The gross-blunder rule fixed that.
- **Re-reading the user on every request.** Costs one lookup; makes role changes and deletions
  immediate instead of waiting for token expiry.
- **Streaming ingestion.** The upload goes to a temp file with a size cap enforced while reading,
  then is parsed line by line. A 500 MB file never sits in memory as a string.
- **Rejecting Arc 1960 instead of guessing.** A silently wrong map is worse than an error.

## Questions an examiner will ask
- *Why is area computed by shifting coordinates to the first vertex?* UTM northings near 9.9 million
  m lose precision in `double` when squared and subtracted. There is a test for this.
- *Why is `login` slow even for unknown users?* To avoid revealing which usernames exist by timing.
- *What happens when two uploads run at once?* Each is its own job on its own virtual thread;
  the repository is thread-safe (tested with 16,000 concurrent writes).
- *Where could this fail at scale?* The IDW volume step (cells x points), `DriverManager`
  connections, and keeping all points of a survey in memory during validation.
- *How do you know the projection is right?* Equator/meridian anchors, a 1-degree arc check
  against the known meridian length, and round trips across Kenya to 1e-9 degrees.
- *What did you not test?* Be honest: the PostgreSQL repository against a live database, the
  browser UI, and Docker unless you ran them.

## Extensions if you have time (pick one, do it well)
1. NDVI time series per parcel polygon (links to your crop-monitoring idea).
2. Arc 1960 to WGS 84 transformation (Molodensky or a grid shift).
3. k-d tree for IDW, and show the benchmark before and after.
4. Port the `api` package to Spring Boot and compare the two honestly.

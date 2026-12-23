# ---- build ---------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B org.apache.maven.plugins:maven-dependency-plugin:3.8.1:go-offline
COPY src src
# Tests run in CI (see .github/workflows/ci.yml); skip them here to keep image builds fast.
RUN mvn -q -B package -DskipTests

# ---- run -----------------------------------------------------------------
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --no-create-home geosurvey
WORKDIR /app
COPY --from=build /src/target/geosurvey.jar app.jar
COPY --from=build /src/target/lib lib
USER geosurvey
EXPOSE 8080

# Plain bash TCP check, so the image needs no curl/wget.
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /api/health HTTP/1.0\r\n\r\n" >&3 && head -1 <&3 | grep -q " 200"'

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

# SMD — Spring Boot back office. Built by compose.yml (dev) and deploy/qa/compose.yml (QA).
#
# - Two stages: Gradle (wrapper) on JDK 21 builds the boot jar; only the jar goes into a JRE 21 image.
#   Tests are not run here (contextLoads needs the database): run ./gradlew test before deploying.
# - No settings in the image. The app reads the file in SMD_CONFIG (CLAUDE.md §10); compose mounts
#   ~/.safemate/smd.config read-only at /config/smd.config and overrides the in-network values
#   (DB_URL, SML_BASE_URL, SMD_STORAGE_ROOT) with environment variables.
# - Runs as UID:GID 1000:1000 (= the server user `deploy`), so the chmod 600 config file is readable.
# - Uploads go to /data/uploads (volume smd-uploads, owned by 1000).
# - Heap: 75 % of the container memory limit unless JAVA_TOOL_OPTIONS sets -Xmx (QA does).

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src

# Wrapper + build scripts first, so code changes don't download Gradle and the dependencies again.
COPY gradlew settings.gradle build.gradle ./
COPY gradle/ ./gradle/
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && ./gradlew --no-daemon -q dependencies > /dev/null

COPY src/ ./src/
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon -q bootJar \
 && cp build/libs/smd-*.jar /src/app.jar


FROM eclipse-temurin:21-jre

# The Ubuntu base image already has a user with UID 1000 (ubuntu): replace it with `app`.
RUN userdel --remove ubuntu 2>/dev/null || true \
 && groupadd --gid 1000 app \
 && useradd --uid 1000 --gid 1000 --no-create-home --shell /usr/sbin/nologin app \
 && mkdir -p /data/uploads \
 && chown 1000:1000 /data/uploads

WORKDIR /app
COPY --from=build /src/app.jar /app/app.jar

USER 1000:1000

ENV SMD_CONFIG=/config/smd.config \
    SMD_STORAGE_ROOT=/data/uploads \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

EXPOSE 8080

# A TCP check, not HTTP: every page except /login needs a login, and GET /login creates a session row
# (CSRF token) — a healthcheck every 30 s would fill spring_session.
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080"]

ENTRYPOINT ["java", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]

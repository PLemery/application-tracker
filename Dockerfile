# syntax=docker/dockerfile:1

# ---- Build stage ----
FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace

# Gradle wrapper and build scripts first, so dependency resolution is cached in its own layer
# and only re-runs when these files change.
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon > /dev/null

COPY src src
RUN ./gradlew bootJar -x test --no-daemon

# ---- Run stage ----
FROM eclipse-temurin:25-jre
WORKDIR /app
RUN groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build --chown=app:app /workspace/build/libs/app.jar app.jar
USER app

EXPOSE 8080

# The prod profile is set on its own, so overriding JAVA_OPTS can't silently drop it.
ENV SPRING_PROFILES_ACTIVE=prod
# Tuned for Render's free instance (512 MB). See docs/deploy.md for the measured footprint.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=64m -XX:MaxMetaspaceSize=160m -XX:TieredStopAtLevel=1 -Dspring.profiles.active=prod"

# Shell form so $JAVA_OPTS expands; exec so java is PID 1 and receives SIGTERM.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]

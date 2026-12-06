FROM eclipse-temurin:17-jdk-jammy AS build

WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
COPY domain ./domain
COPY worker-app/build.gradle ./worker-app/build.gradle
COPY api-app ./api-app

RUN chmod +x gradlew

RUN ./gradlew :api-app:bootJar --no-daemon \
    && JAR_FILE="$(find api-app/build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' -print -quit)" \
    && test -n "$JAR_FILE" \
    && cp "$JAR_FILE" /workspace/app.jar

FROM eclipse-temurin:17-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 paceon \
    && useradd --system --uid 10001 --gid paceon --home-dir /app paceon

WORKDIR /app
COPY --from=build --chown=paceon:paceon /workspace/app.jar /app/app.jar

USER paceon
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --retries=10 --start-period=45s \
  CMD curl -fsS http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

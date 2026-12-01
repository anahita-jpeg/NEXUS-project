# syntax=docker/dockerfile:1
#
# Nexus backend (Spring Boot) container image. Built and pushed by .github/workflows/publish.yml; see docs/CI_CD.md.
#
#   docker build -t nexus-backend backend
#
# Tests are NOT run here: CI runs `mvn verify` (unit + integration tests) before any image is built.
# No secret is baked in: NEXUS_JWT_SECRET, NEXUS_DB_* and NEXUS_AI_SERVICE_TOKEN are supplied at run time.

FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /src
# Dependencies first, so editing source code does not invalidate the dependency layer.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline
COPY src ./src
# Build the jar, then split it into layers (dependencies change rarely, application classes often): unchanged
# layers are not pushed or pulled again.
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -DskipTests package \
 && cp target/nexus-backend-*.jar /tmp/app.jar \
 && java -Djarmode=tools -jar /tmp/app.jar extract --layers --launcher --destination /tmp/extracted

FROM eclipse-temurin:21-jre-noble AS runtime
RUN groupadd --system --gid 10001 nexus && useradd --system --uid 10001 --gid nexus --no-create-home nexus
WORKDIR /app
COPY --from=build /tmp/extracted/dependencies/ ./
COPY --from=build /tmp/extracted/spring-boot-loader/ ./
COPY --from=build /tmp/extracted/snapshot-dependencies/ ./
COPY --from=build /tmp/extracted/application/ ./
# Inside a container the process must listen on all interfaces to be reachable at all; the network boundary is the
# container runtime's (only publish 8080; 8081 is for Prometheus on the internal network, never the internet).
ENV NEXUS_BACKEND_BIND=0.0.0.0 \
    NEXUS_MANAGEMENT_BIND=0.0.0.0 \
    NEXUS_STORAGE_ROOT=/data/documents \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
RUN mkdir -p /data/documents && chown -R nexus:nexus /data
VOLUME /data
USER nexus
# 8080 = API (+ /livez, /readyz probes); 8081 = Actuator (health, info, prometheus)
EXPOSE 8080 8081
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

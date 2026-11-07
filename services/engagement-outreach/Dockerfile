# syntax=docker/dockerfile:1

# Engagement & Outreach service image.
#
# Built independently of the other CRM services: releasing it never requires rebuilding or
# redeploying User, Client or Account Management. Same shape as meeting-copilot's image.

# ---- build ----
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build

# Dependencies resolve in their own layer, so a source-only change does not re-download them.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
# Tests run in CI, not here: Testcontainers needs a Docker daemon this stage lacks.
RUN mvn -B -q clean package -DskipTests

# Split the fat jar so dependencies and application code land in separate layers.
# --launcher keeps Spring Boot's loader classes and BOOT-INF layout, which the JarLauncher
# entrypoint below needs. Without it, Boot 4 extracts a plain jar plus lib/ and the image
# fails at start with "Could not find or load main class ...JarLauncher".
RUN java -Djarmode=tools -jar target/engagement-outreach.jar extract --layers --launcher --destination extracted

# ---- runtime ----
FROM eclipse-temurin:25.0.4_7-jre-alpine-3.24 AS runtime

# Upgrade the vulnerable libexpat, brotli-libs, zlib (CVE-2026-85091) and musl (CVE-2026-107891) versions bundled
# in the pinned base image.
RUN apk add --no-cache 'libexpat>=2.8.5-r0' 'brotli-libs>=1.2.1-r0' 'zlib>=1.3.2-r1' \
    'musl>=1.2.6-r3' 'musl-utils>=1.2.6-r3'

# Amazon RDS root certificates for ap-southeast-1, pinned by checksum, so database connections can
# verify the server they reach (sslmode=verify-full).
ADD --checksum=sha256:3c696020a3b7c6721085d182211c28024ab01873ade35dcc7eeebb89c20ee979 --chmod=0644 \
    https://truststore.pki.rds.amazonaws.com/ap-southeast-1/ap-southeast-1-bundle.pem /etc/ssl/certs/rds-ap-southeast-1-bundle.pem

# Unprivileged: nothing in this service needs root.
RUN addgroup -S app && adduser -S -G app app

WORKDIR /app

COPY --from=build --chown=app:app /build/extracted/dependencies/ ./
COPY --from=build --chown=app:app /build/extracted/spring-boot-loader/ ./
COPY --from=build --chown=app:app /build/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /build/extracted/application/ ./

# Makes the load balancer's HTTPS certificate when the task asks for one (CRM_ALB_TLS_PORT), then runs
# the command below. Root-owned and read-only, so the application user cannot change it.
COPY --chmod=0555 docker/alb-tls.sh /usr/local/bin/alb-tls.sh

USER app

# 8443 is the load balancer's HTTPS port, open only when CRM_ALB_TLS_PORT is set.
EXPOSE 8080 8443

# Container-aware heap sizing: the task's memory limit is the real limit.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0"

# No HEALTHCHECK: the platform's load balancer and container health checks own liveness and
# readiness (/actuator/health/liveness, /actuator/health/readiness).

ENTRYPOINT ["/usr/local/bin/alb-tls.sh", "sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]

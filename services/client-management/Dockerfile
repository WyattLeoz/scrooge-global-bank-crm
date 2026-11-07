# syntax=docker/dockerfile:1

# ==============================================================================
# Stage 1: Build the application and extract the Spring Boot layers
# ==============================================================================
FROM maven:3.9-eclipse-temurin-25 AS builder
WORKDIR /workspace

# Resolve dependencies in a separate layer so source-only changes can reuse them.
COPY pom.xml .
RUN mvn --batch-mode --quiet dependency:go-offline

COPY src ./src
# CI compiles and runs tests from the full repository, including the shared account-contract
# sources outside this service-only build context. Image packaging skips test compilation too.
RUN mvn --batch-mode --quiet clean package -Dmaven.test.skip=true

# Extract Spring Boot 4 modular layers for optimal Docker layer caching
RUN java -Djarmode=tools -jar target/client-management-*.jar extract --layers --launcher --destination /workspace/extracted

# ==============================================================================
# Stage 2: Minimal, secure production runtime for AWS ECS Fargate
# ==============================================================================
FROM eclipse-temurin:25.0.4_7-jre-alpine-3.24 AS runtime
WORKDIR /app

# Upgrade the vulnerable libexpat, brotli-libs, zlib (CVE-2026-85091) and musl (CVE-2026-107891) versions bundled
# in the pinned base image.
RUN apk add --no-cache 'libexpat>=2.8.5-r0' 'brotli-libs>=1.2.1-r0' 'zlib>=1.3.2-r1' \
    'musl>=1.2.6-r3' 'musl-utils>=1.2.6-r3'

# Amazon RDS root certificates for ap-southeast-1, pinned by checksum, so database connections can
# verify the server they reach (sslmode=verify-full).
ADD --checksum=sha256:3c696020a3b7c6721085d182211c28024ab01873ade35dcc7eeebb89c20ee979 --chmod=0644 \
    https://truststore.pki.rds.amazonaws.com/ap-southeast-1/ap-southeast-1-bundle.pem /etc/ssl/certs/rds-ap-southeast-1-bundle.pem

# Create unprivileged system group and user (UID/GID 10001)
RUN addgroup -g 10001 -S appgroup && \
    adduser -u 10001 -S -G appgroup -h /app appuser

# Configure sane JVM ergonomics for containerized workloads in ECS Fargate
ENV JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError -XX:+UseG1GC -Djava.security.egd=file:/dev/./urandom -Dfile.encoding=UTF-8" \
    SERVER_PORT=8080

# Copy extracted layers in order of change frequency (dependencies least frequent, application code most frequent)
COPY --from=builder --chown=appuser:appgroup /workspace/extracted/dependencies/ ./
COPY --from=builder --chown=appuser:appgroup /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder --chown=appuser:appgroup /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder --chown=appuser:appgroup /workspace/extracted/application/ ./

# Makes the load balancer's HTTPS certificate when the task asks for one (CRM_ALB_TLS_PORT), then runs
# the command below. Root-owned and read-only, so the application user cannot change it.
COPY --chmod=0555 docker/alb-tls.sh /usr/local/bin/alb-tls.sh

# Enforce non-root execution
USER 10001:10001

# 8443 is the load balancer's HTTPS port, open only when CRM_ALB_TLS_PORT is set.
EXPOSE 8080 8443

# Forward SIGTERM directly to JVM process for graceful shutdown
STOPSIGNAL SIGTERM

# Execute Spring Boot launcher as PID 1
ENTRYPOINT ["/usr/local/bin/alb-tls.sh", "java", "org.springframework.boot.loader.launch.JarLauncher"]

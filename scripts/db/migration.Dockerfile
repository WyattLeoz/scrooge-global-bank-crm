# syntax=docker/dockerfile:1
FROM redgate/flyway:11.20.0
ARG SERVICE
# Amazon RDS root certificates for ap-southeast-1, pinned by checksum, so database connections can
# verify the server they reach (sslmode=verify-full).
ADD --checksum=sha256:3c696020a3b7c6721085d182211c28024ab01873ade35dcc7eeebb89c20ee979 --chmod=0644 \
    https://truststore.pki.rds.amazonaws.com/ap-southeast-1/ap-southeast-1-bundle.pem /etc/ssl/certs/rds-ap-southeast-1-bundle.pem
COPY services/${SERVICE}/src/main/resources/db/migration/ /flyway/sql/
COPY scripts/db/afterMigrate.sql /flyway/sql/afterMigrate.sql
ENV FLYWAY_CLEAN_DISABLED=true
# Flyway's default lock holds a transaction open for the whole run, and CREATE INDEX CONCURRENTLY waits for every open
# transaction to finish, so it would wait forever. A session lock still keeps two migration runs apart.
ENV FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false

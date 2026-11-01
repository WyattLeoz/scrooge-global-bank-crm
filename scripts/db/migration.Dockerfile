FROM redgate/flyway:11.20.0
ARG SERVICE
COPY services/${SERVICE}/src/main/resources/db/migration/ /flyway/sql/
COPY scripts/db/afterMigrate.sql /flyway/sql/afterMigrate.sql
ENV FLYWAY_CLEAN_DISABLED=true
# Flyway's default lock holds a transaction open for the whole run, and CREATE INDEX CONCURRENTLY waits for every open
# transaction to finish, so it would wait forever. A session lock still keeps two migration runs apart.
ENV FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false

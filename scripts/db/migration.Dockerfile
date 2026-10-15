FROM redgate/flyway:11.20.0
ARG SERVICE
COPY services/${SERVICE}/src/main/resources/db/migration/ /flyway/sql/
COPY scripts/db/afterMigrate.sql /flyway/sql/afterMigrate.sql
ENV FLYWAY_CLEAN_DISABLED=true

FROM postgres:16.4-alpine

COPY --chmod=0555 bootstrap.sh /usr/local/bin/bootstrap-db
COPY --chmod=0444 bootstrap.sql /opt/bootstrap/bootstrap.sql

ENTRYPOINT ["/usr/local/bin/bootstrap-db"]

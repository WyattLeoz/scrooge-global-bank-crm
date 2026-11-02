# syntax=docker/dockerfile:1
FROM python:3.13-slim
# Amazon RDS root certificates for ap-southeast-1, pinned by checksum, so database connections can
# verify the server they reach (sslmode=verify-full).
ADD --checksum=sha256:3c696020a3b7c6721085d182211c28024ab01873ade35dcc7eeebb89c20ee979 --chmod=0644 \
    https://truststore.pki.rds.amazonaws.com/ap-southeast-1/ap-southeast-1-bundle.pem /etc/ssl/certs/rds-ap-southeast-1-bundle.pem
ENV PGSSLROOTCERT=/etc/ssl/certs/rds-ap-southeast-1-bundle.pem
WORKDIR /opt/database
COPY scripts/db/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY scripts/db/provision.py scripts/db/runtime_keys.py scripts/db/seed_demo.py scripts/db/notetaker_key.py ./
USER 65534:65534
ENTRYPOINT ["python", "provision.py"]

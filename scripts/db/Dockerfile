FROM python:3.13-slim
WORKDIR /opt/database
COPY scripts/db/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY scripts/db/provision.py scripts/db/seed_demo.py scripts/db/notetaker_key.py ./
USER 65534:65534
ENTRYPOINT ["python", "provision.py"]

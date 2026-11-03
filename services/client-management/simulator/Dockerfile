FROM python:3.13-slim
WORKDIR /opt/simulator
RUN pip install --no-cache-dir boto3==1.42.30
COPY live.py files.py ./
USER 65534:65534
ENTRYPOINT ["python", "-u", "files.py", "--once"]

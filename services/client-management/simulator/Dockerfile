FROM python:3.13-slim
WORKDIR /opt/simulator
RUN pip install --no-cache-dir boto3==1.42.30
COPY server.py live.py files.py pages.json ./
ENV DEMO_CORE_BANKING_MODE=live \
    DEMO_CORE_BANKING_HOST=0.0.0.0 \
    DEMO_CORE_BANKING_PORT=8080
USER 65534:65534
EXPOSE 8080
ENTRYPOINT ["python", "-u", "server.py"]

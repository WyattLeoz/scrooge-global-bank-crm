FROM python:3.13-slim
# Debian's security fixes released since the base image was built.
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY requirements.txt .
# pip is only needed to install; its bundled libraries (and ensurepip's setuptools) carry known
# vulnerabilities, so it leaves the image once the service's packages are in.
RUN pip install --no-cache-dir -r requirements.txt \
    && pip uninstall -y pip setuptools \
    && rm -rf /usr/local/lib/python3.13/ensurepip
COPY lake_exporter/ lake_exporter/
RUN useradd --uid 10001 --no-create-home exporter
USER exporter
ENTRYPOINT ["python", "-m", "lake_exporter"]
CMD ["export"]

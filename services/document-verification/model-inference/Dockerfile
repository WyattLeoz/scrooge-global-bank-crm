# Build from services/document-verification to include third-party notices.
FROM python:3.11-slim-trixie
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 MODEL_DIR=/opt/ml/model
WORKDIR /opt/program
COPY model-inference/requirements.txt model-inference/packaging-tools.txt ./
# The tester endpoint uses CPU. A GPU image can use the official cu126 index.
ARG PYTORCH_INDEX_URL=https://download.pytorch.org/whl/cpu
RUN python -m pip install --no-cache-dir -r packaging-tools.txt \
    && python -m pip install --no-cache-dir torch==2.13.0 torchvision==0.28.0 --index-url "$PYTORCH_INDEX_URL" \
    && python -m pip install --no-cache-dir -r requirements.txt \
    && python -m pip check \
    && python -m pip uninstall --yes wheel \
    && python -m pip uninstall --yes pip
COPY model-inference/*.py ./
COPY model-inference/LICENSES ./LICENSES
COPY THIRD_PARTY_NOTICES.md /opt/THIRD_PARTY_NOTICES.md
EXPOSE 8080
# SageMaker supplies "serve" and mounts the model artifact read-only.
ENTRYPOINT ["python", "inference.py"]
CMD ["serve"]

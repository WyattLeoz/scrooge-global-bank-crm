# Model serving

The server implements SageMaker's custom-container interface: port 8080, `/ping`, `/invocations`, the `serve` argument, and read-only `/opt/ml/model` artifacts. Reference: https://docs.aws.amazon.com/sagemaker/latest/dg/your-algorithms-inference-code.html.

## Prepare once, run inference many times

Use Python 3.11 on a trusted preparation machine with enough CPU RAM. No training is required. Install requirements.txt into an isolated environment. Obtain the localization checkpoint from the authors and verify its checksum from a trusted source. This repo does not include weights, grant permission to use them, or automatically download them.

```sh
git clone https://github.com/ZeqinYu/ICCV-DeepID2025-Sunlight.git upstream-cuenet
git -C upstream-cuenet checkout 81e025ab7a17f392f612f9d6ae4ae1dfafad7c6c
python model-inference/prepare_artifact.py \
  --upstream ./upstream-cuenet \
  --checkpoint /trusted/path/localization.pt \
  --checkpoint-sha256 AUTHOR_VERIFIED_SHA256 \
  --model-version cuenet-localization-v1 \
  --output ./artifacts/cuenet-v1 \
  --acknowledge-source-and-weight-rights
```

If the trusted original contains legacy Python/NumPy metadata, preparation may require `--trust-legacy-checkpoint`. That flag permits pickle code execution on the preparation machine; do not use it on an untrusted checkpoint. Runtime always uses `weights_only=True`. Preparation exports only tensors and verifies strict architecture compatibility. A complete localization checkpoint includes backbone parameters, so loading it strictly does not require the original hardcoded `backbone.pt` bootstrap path. Incomplete checkpoint files are rejected.

Package the contents, not the enclosing directory:

```sh
tar -czf model.tar.gz -C artifacts/cuenet-v1 .
docker build -f model-inference/Dockerfile -t document-verification-model:local .
docker run --rm -e DEVICE=cpu -p 127.0.0.1:8081:8080 \
  -v "$PWD/artifacts/cuenet-v1:/opt/ml/model:ro" document-verification-model:local serve
curl --fail http://localhost:8081/ping
curl --fail -H 'Content-Type: image/png' --data-binary @sample.png http://localhost:8081/invocations
```

The default image uses CPU wheels. For GPU use, build with `--build-arg PYTORCH_INDEX_URL=https://download.pytorch.org/whl/cu126`, then run with `--gpus all -e DEVICE=cuda`. CPU latency and GPU memory limits need benchmarking with actual weights. The server accepts one inference at a time and returns 429 when busy; health checks remain responsive. The application has a durable queue, so users do not wait on the endpoint HTTP request. Runtime limit: 5 MiB, 4 million pixels, dimension 64..4096. Reducing limits is safer than silently resizing forensic inputs.

Output: `contractVersion`, `modelVersion`, `sourceRevision`, `checkpointSha256`, dimensions, `threshold=0.5`, `maxTamperingScore`, `flaggedFraction`, and `maskPngBase64`. Binary mask is white=flagged, black=unflagged. Max score is a heuristic derived from localization, not the separate detection-head score and not an authenticity probability.

Deploy the same immutable image and model.tar.gz to a SageMaker real-time endpoint later. Require measured inference below its request timeout, startup readiness, artifact integrity, input/output parity, a vulnerability scan, an SBOM and resolved rights. Keep all notices in image and artifact. No provisioning or billable endpoint creation is performed by these commands.

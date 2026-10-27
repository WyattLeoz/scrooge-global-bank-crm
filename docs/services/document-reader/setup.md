# Document reader setup

Source paths below are relative to `services/document-reader/`.

The Lambda needs nothing beyond the Python runtime and the boto3 it ships with. Terraform zips `reader/` for
deployment; settings come from the environment: `MODEL_ID` and `READINGS_QUEUE_URL`.

There is no standalone HTTP server. The deployed Lambda consumes document-read requests and publishes readings asynchronously. For local extraction work use the component tests with synthetic documents; do not upload real customer files as fixtures.

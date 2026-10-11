# Test the AWS document verification API after redeployment

Account: `123456789012`; region: `ap-southeast-1`. **The tester stack is currently torn down, so its old API URL and secret are unavailable.** These commands apply only after the stack has been redeployed, the model artifact and images have been published, and the tester secret has been populated. After redeployment, get the API URL with `./tf.sh output -raw api_url` from this Terraform directory.

Verified on 10 October 2026: the same 836×514 PNG that timed out on CPU completed through the GPU endpoint with no failures and a mask available.

## 1. Get the tester password after redeployment

Username: **document-tester**. After redeployment and secret population, in AWS Secrets Manager select `scrooge-document-tester/tester-password` and retrieve its value. Alternatively, run this in your own terminal:

```sh
aws secretsmanager get-secret-value \
  --profile doc-verification --region ap-southeast-1 \
  --secret-id scrooge-document-tester/tester-password \
  --query SecretString --output text
```

The following curl commands prompt for that password. You do not need a local database or local inference server.

## 2. Upload a small PNG

Try the image that previously failed, or another PNG/JPEG up to 5 MiB, 4 million pixels and dimensions 64..4096. The GPU endpoint has been verified with the 836×514 test image; larger inputs have not yet been benchmarked.

```sh
export DOCUMENT_API_URL='PASTE_URL_FROM_TERRAFORM_OUTPUT_HERE'
curl --fail-with-body -i --user document-tester \
  -H "Idempotency-Key: tester-$(uuidgen)" \
  -F "file=@$HOME/Downloads/test-image-small.png;type=image/png" \
  "$DOCUMENT_API_URL/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses"
```

Replace the Downloads filename with your actual PNG filename. For JPEG, use `type=image/jpeg`. Copy the returned `analysisId`.

## 3. Read the analysis

Replace the value below with the returned ID:

```sh
export ANALYSIS_ID='PASTE-ANALYSIS-ID-HERE'
curl --fail-with-body --user document-tester \
  "$DOCUMENT_API_URL/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses/$ANALYSIS_ID"
```

Repeat until it leaves `QUEUED` / `RUNNING`. A successful combined result is `COMPLETED`, with `simulated:false`, Textract OCR and tampering evidence. `PARTIAL` / `FAILED` means one or more dependencies failed; check `result.failures`. Scores support manual review and are not an authenticity probability.

## 4. Download the mask and original

```sh
curl --fail-with-body --user document-tester \
  "$DOCUMENT_API_URL/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses/$ANALYSIS_ID/mask" \
  --output "$HOME/Downloads/document-mask.png"
```

The original keeps its uploaded bytes in private S3 even though its object key has no `.png` extension. To save a PNG original locally:

```sh
aws s3 cp \
  "s3://scrooge-document-tester-123456789012-documents/document-analyses/00000000-0000-0000-0000-000000000002/$ANALYSIS_ID/original" \
  "$HOME/Downloads/document-original.png" \
  --profile doc-verification --region ap-southeast-1
```

Use `.jpg` if the uploaded original was JPEG.

## Logs and teardown

API logs: `/ecs/scrooge-document-tester`. Model logs: `/aws/sagemaker/Endpoints/scrooge-document-tester`. Both are in CloudWatch in Singapore.

Running resources keep billing until removed. Follow [TEARDOWN.md](TEARDOWN.md) after testing, or ask the assistant to prepare the deletion plan.

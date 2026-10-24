# Document reader

A Lambda that reads documents clients send (bills, statements, ID cards, certificates) into fixed fields, with a
Bedrock model (Amazon Nova Pro). It only reads: whether a document is good enough is decided by the service that asked,
from these fields. Client requests uses it for email attachments; client onboarding will use it for uploads.

## How it works

```
 service puts a file ──► documents bucket (S3, KMS) ──► read-requests queue ──► this Lambda ──► Bedrock
                                                              ▲                     │
 service asks to read again ─────────────────────────────────┘                     ▼
                                                                          readings queue ──► service
```

- **In:** an SQS message naming one file in the documents bucket. Either S3's "object created" event, or
  `{"bucket": "...", "key": "..."}` when a service asks for a file to be read again.
- **Out:** one message on the readings queue per file, keyed by its S3 key:
  - `status`: `READ`, `UNSUPPORTED` (not a PDF or image, or too large) or `FAILED`.
  - `extraction` when read: `kind`, `issuer`, `names`, `address`, `issueDate`, `expiryDate`, `periodFrom`,
    `periodTo`, `transactions` (`date`, `description`, `amount` as a decimal string) and `foundAt`.
  - `detail` saying why, when not read; `model` and `readAt`.
- **Retries:** a Bedrock outage, throttling, timeout or lost connection leaves the message on the queue to be tried
  again; after 5 tries it goes to the dead-letter queue. Each model call waits at most 60 s and is tried twice, within
  the Lambda's 270 s timeout. Any other problem still sends a result, so the asking service is never left waiting,
  including a file no longer stored ("Read it again to copy it in").

## Safety

- The file goes to the model as data, never as instructions, and without its file name.
- The answer is checked, not trusted: a wrong shape is asked for once more, then the read fails.
- Identity card and passport numbers the model writes anyway are masked before the result leaves the Lambda.
- Only failure types are logged, never document content.

## Run the tests

```bash
cd services/document-reader && python3 -m unittest discover -s tests -v
```

The Lambda needs nothing beyond the Python runtime and the boto3 it ships with. Terraform zips `reader/` for
deployment; settings come from the environment: `MODEL_ID` and `READINGS_QUEUE_URL`.

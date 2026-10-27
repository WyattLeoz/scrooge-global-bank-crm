# Document Reader: api

Working directory for component commands and source paths: `services/document-reader/`, unless stated otherwise.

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

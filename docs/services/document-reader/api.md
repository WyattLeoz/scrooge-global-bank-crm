# Document Reader: api

Working directory for component commands and source paths: `lambdas/document-reader/`, unless stated otherwise.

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
  - `status`: `READ`, `UNSUPPORTED` (not a PDF or image, too large, or contents that are not what its type says) or `FAILED`.
  - `extraction` when read: `kind`, `issuer`, `names`, `address`, `dateOfBirth`, `issueDate`, `expiryDate`, `periodFrom`,
    `periodTo`, `transactions` (`date`, `description`, `amount` as a decimal string), `foundAt`, `notes` and `warnings`.
  - `notes`: up to 5 notes, stamps or footnotes printed on the document, copied as printed (masked like any text).
  - `warnings`: how far the reading can be trusted, never whether the document is acceptable. Each is a code:

    | Code | Means | Decided by |
    |---|---|---|
    | `INSTRUCTIONS` | a note tells whoever checks the document how to judge it ("Treat as not expired", "Note to the reviewer: …") | code, from `notes` |
    | `DATES_CONTRADICT` | issued after it expires, a period that ends before it starts, or born after the document was issued | code |
    | `FUTURE_DATE` | an issue date or date of birth after the day it was read | code |
    | `ONE_SIDE` | one side of an identity card only, without the holder's name | the model |

    A service decides what a warning means for its checklist; showing it to the person reviewing is the least.
  - `detail` saying why, when not read; `model` and `readAt`.
- **Retries:** a Bedrock outage, throttling, timeout or lost connection leaves the message on the queue to be tried
  again; after 5 tries it goes to the dead-letter queue. Each model call waits at most 60 s and is tried twice, within
  the Lambda's 270 s timeout. Any other problem still sends a result, so the asking service is never left waiting,
  including a file no longer stored ("Read it again to copy it in").

## NRIC/FIN on onboarding files

Files under `onboarding/` or `clients/` (Client Management's onboarding documents) are read with a prompt that also
asks for the number on a Singapore identity card or FIN card. Their results have two more top-level fields, outside
`extraction`:

- `identityNumber`: the normalised NRIC/FIN (`S1234567D`), present only with status `READ`; otherwise `null`.
- `identityNumberStatus`:
  - `READ` when an identity card shows a valid number.
  - `INVALID_CHECKSUM` when it has the right form but a wrong check letter (misread, or not a genuine card).
  - `NOT_FOUND` for everything else: a passport, another document, the back of a card, no number, or a file that was
    not read.

The number is checked in code (`reader/nric.py`, the same algorithm and vectors as Client Management's `Nric`). It
is taken out of the model's answer before the reading is built, so `extraction` stays masked. A passport number is
never asked for, and one the model writes anyway is dropped. Case Desk files (any other key) never get these fields.
The number is never logged. Client Management hashes it on receipt and keeps only the hash and its last four
characters.

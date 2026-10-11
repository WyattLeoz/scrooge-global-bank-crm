# Reusable tester profile

The `tester` Spring profile runs the whole Document Verification API with real S3 storage, Textract OCR, SageMaker model inference and PostgreSQL jobs. It needs neither User Management, Client Management nor Cognito. It authenticates one HTTP Basic user, `document-tester`, and permits requests only for `DOCUMENT_TESTER_CLIENT_ID`.

Tester mode does not provision AWS resources or include model weights. Activate it after configuring a real bucket, model endpoint and database. A failed AWS component produces PARTIAL or FAILED results; fixture analysis is not used. Results report `simulated=false`.

## Save your settings once

From the service folder:

```zsh
cd /Users/dev/Projects/crm-document-verification/services/document-verification
cp tester.env.example .env.tester
chmod 600 .env.tester
nano .env.tester
```

Run the copy command only for the initial setup; it would overwrite existing settings. Fill every blank value in `.env.tester`. This file is ignored by Git. Shell values are single-quoted in the template: if a secret contains a single quote, use proper shell quoting or supply it through your secret manager instead. Store deployed passwords using Secrets Manager.

The tester password must have at least 20 characters and at most 72 UTF-8 bytes. It is bcrypt-hashed in memory at startup. Client and actor UUIDs are identifiers for this service's test records and do not require records in any management service. Keep the same values when restarting if you want to access the same analysis jobs.

## Copy and paste this each time you start

```zsh
cd /Users/dev/Projects/crm-document-verification/services/document-verification
source .env.tester
java -jar target/document-verification.jar
```

Build the updated application once after code changes using `./mvnw -DskipTests package`. The environment template is the repeatable profile setup; it can be used across deployments of this code. On ECS, supply those environment variables and inject passwords from Secrets Manager; the task IAM role provides AWS permissions.

`DOCUMENT_JWT_*`, `USER_MANAGEMENT_*` and `CLIENT_MANAGEMENT_*` are not required. The AWS SDK still needs valid credentials or a task role with S3, Textract and SageMaker invocation permissions. CLI browser login alone may require a credential-process profile for SDKs that do not support the login cache; follow the AWS CLI console-login documentation for that SDK setup.

Do not combine `tester` with `dev`; the application rejects that combination. Deploy behind HTTPS so Basic credentials are encrypted in transit. Restrict an ECS task's incoming traffic to its HTTPS load balancer. This is a single shared tester profile that bypasses CRM account, session, role and client-ownership checks; use non-sensitive test data. Normal production authentication is restored when `tester` is not active.

## Copy and paste to upload an image

In a second terminal, load the same settings. Curl prompts for the tester password without including it in shell history:

```zsh
cd /Users/dev/Projects/crm-document-verification/services/document-verification
source .env.tester
curl --fail-with-body -i --user document-tester \
  -H "Idempotency-Key: tester-$(uuidgen)" \
  -F "file=@$HOME/Downloads/test-image-small.png;type=image/png" \
  "$DOCUMENT_API_URL/api/v1/clients/$DOCUMENT_TESTER_CLIENT_ID/document-analyses"
```

Each new upload uses a fresh idempotency key. To replay an existing request, reuse its original key with the same bytes. JPEG inputs need their actual filename and `type=image/jpeg`. Existing limits apply: 5 MiB, no more than 4 million pixels, each dimension 64..4096.

## Poll and view the mask

Copy the returned analysis ID into the first command below:

```zsh
export DOCUMENT_ANALYSIS_ID='PASTE_ANALYSIS_ID_HERE'
curl --fail-with-body --user document-tester \
  "$DOCUMENT_API_URL/api/v1/clients/$DOCUMENT_TESTER_CLIENT_ID/document-analyses/$DOCUMENT_ANALYSIS_ID"
```

When the response has tampering evidence, download the mask:

```zsh
curl --fail-with-body --user document-tester \
  "$DOCUMENT_API_URL/api/v1/clients/$DOCUMENT_TESTER_CLIENT_ID/document-analyses/$DOCUMENT_ANALYSIS_ID/mask" \
  --output "$HOME/Downloads/document-mask.png"
open "$HOME/Downloads/document-mask.png"
```

The uploaded original is private in S3; the API currently exposes the generated mask, not an original-image download route. White mask pixels mean flagged areas. Scores are tampering evidence for review, not proof of authenticity.

Invalid credentials return 401 with a Basic challenge; another client UUID returns 403. Missing tester settings fail startup. AWS dependency problems remain errors and do not switch to simulated output.

## Files that implement the profile

- `tester.env.example`: reusable settings template.
- `config/TesterConfiguration.java`: tester-only authentication and client access.
- `config/SecurityConfig.java` and `application/LiveAccess.java`: normal authorization is excluded when tester is active.

The Java files above are under `src/main/java/com/scrooge/crm/documentverification/`. An `application-tester.yml` file alone cannot bypass the Java authorization beans; the environment template activates the implemented profile.

# Using the dev environment

Dev is a full copy of the CRM in AWS (Singapore): sign-in, User Management, Client Management, the client-request service and the website.

| State | Accounts and data | Website address | Cost |
|---|---|---|---|
| **Running** | kept | same | about US$10–20 per day |
| **Paused** (normal way to stop) | **kept** | **same** | about US$1 per day |
| **Destroyed** (long breaks) | **lost**; everyone sets up again | changes | about $0 |

Everything below is done from GitHub; nobody needs AWS access to start, use or stop dev.

## 1. Start dev

**If dev is paused**, resume it instead (about 10–15 minutes; everyone just signs in as before): GitHub → **Actions** → **Dev Environment** → **Run workflow**, target `dev`, operation `resume`.

**If dev was destroyed or never created:**

1. GitHub → **Actions** → **Dev Environment** → **Run workflow** (branch `main`).
2. Choose:
   - target: `dev`
   - operation: `apply`
   - **enable_gmail: ticked** (needed for Gmail fetch in Client requests)
3. Wait about 30 minutes. When it finishes, the run's **Summary** shows *Dev is ready* with the website address.

Before starting, say so in the team chat: only one Dev Environment or CD run can work at a time, and two people starting/destroying at once will interfere.

## 2. Sign in

Everyone on the account lists (section 5) gets an email from **no-reply@verificationemail.com**, subject *Your Scrooge CRM sign-in*. SMU mail often puts it in **Junk** or **Quarantine**.

1. Open the website link in that email.
2. Sign in with **your email address** and the **temporary password** from the email.
3. Choose a new password. The screen lists the rules (12+ characters, upper and lower case, a number, a symbol).
4. Scan the **QR code** with an authenticator app on your phone (Google Authenticator, Microsoft Authenticator or Authy) and enter the six-digit code.

Next sign-ins: email, password, then the current code from the app.

The temporary password is valid for **7 days**. If it expires, any root admin can resend the invitation from **Team**.

## 3. Roles: which account to use

| Role | Can do |
|---|---|
| **Root Admin** | Manage all staff (invite, disable, edit), audit log |
| **Admin** | Manage Agents |
| **Agent** | Use the CRM: clients, accounts, **Client requests**, Gmail fetch, meetings |

Root and Admin accounts **cannot** use the CRM pages. To test client features, sign in with an **Agent** account. One email = one account, so use a plus-address for extra accounts: `yourname+agent@gmail.com` is a separate account whose emails still arrive in `yourname@gmail.com`.

## 4. Testing Client requests with Gmail (Agents)

Anyone can run this test with their own addresses. Three roles are involved:

| Role | Rule | Example |
|---|---|---|
| Agent login | Any email that has an **Agent** account | `yourname+agent@gmail.com` |
| Connected Gmail | A **Gmail / Google** account you can sign in to, listed as a test user (below) | `yourname@gmail.com` |
| Client email | Any mailbox **other than** the connected Gmail; set on the client record | your SMU email, or a teammate's |

One person can do the whole test alone with two mailboxes, one connected and one acting as the client. They cannot be the same mailbox: the fetch ignores mail you sent yourself. A non-Google mailbox (e.g. Outlook) can be the login or the client, but not the connected inbox.

One-time per dev rebuild, in Google Cloud Console (owner of the Google OAuth client):
- Add `https://<dev website>/api/v1/mailbox/callback` under **Authorized redirect URIs**.
- Make sure the Gmail you will connect is listed under **Audience → Test users**.

Then, signed in as an Agent:
1. **Clients → New client** with the client email.
2. From that client mailbox, email the connected Gmail (e.g. "I moved house, please update my address", with a PDF).
3. **Client requests → Connect Gmail** (allow reading and sending), then **Fetch from Gmail**.
4. Open the new case: category, checklist, attachments, and **Reply to client**.
5. The **Client** card shows the client's accounts, recent transactions and earlier cases. Problems are highlighted, such as a duplicate charge or a payment pending for days. Demo clients (section 5) have these planted.
6. **Draft reply** fills the reply box with a suggested answer (AI when Bedrock is on, otherwise a template), with the facts it used and anything to check. Edit it before sending; nothing is sent until you press **Send reply**.
7. Under **Attachments**, each image or one-page PDF shows what was read from it (document type, masked NRIC, address, dates, amounts). Click **Use for …** to tick the matching checklist item, or the search icon to read a file again. Multi-page PDFs and Word files are not read.

### Document checks: current plan (on hold)

| Part | State in dev |
|---|---|
| Reading attachments with Textract (above) | **On**: this is what we use |
| Document Verification service (CueNet tampering model on a SageMaker GPU) | **Off, on purpose** (`enable_document_service` and `enable_model_endpoint` stay `false`) |
| Rule-based checks for Singapore documents | **Planned, not started** |

The CueNet model is shelved because it does not work on Singapore NRICs. It was trained on general photo edits, so the card's background pattern, hologram and phone-camera glare look like tampering to it. Making it work would also need a Client Management access-check endpoint and the model weights, and a GPU endpoint costs about US$1+ per hour.

The plan instead, when someone picks it up, is plain checks on what Textract already reads, shown per attachment as passed / needs a look (the agent still decides):

- **NRIC check letter**: the last letter must match the 7 digits (the rule already in Client Management `Nric.mismatchWith` and `frontend/src/lib/nric.ts`).
- **Birth year vs NRIC prefix**: S/T and the first two digits must fit the client's date of birth.
- **Matches the client record**: name and date of birth on the card vs the client in Client Management.
- **Bill is recent**: dated within 3 months.
- **Bill address**: matches the new address the client asked for.
- **Editing traces**: the file's metadata names an editor such as Photoshop or Canva.

## 5. Who gets an account automatically

Two operator secrets in AWS Secrets Manager (`ap-southeast-1`) decide who is created on every fresh dev:

| Secret | Format | Creates |
|---|---|---|
| `scrooge-crm/operator/root-email` | emails separated by commas | Root Admins |
| `scrooge-crm/operator/staff` | one per line: `email, AGENT` or `email, ADMIN` (optional `, First Last`); `#` starts a comment | Agents and Admins |

To add someone: AWS console → Secrets Manager → the secret → **Retrieve secret value → Edit** (plaintext), add them, save. It takes effect on the **next** `apply`; existing accounts are never changed. Anyone else can be invited by hand from **Team → Invite** at any time.

### Demo clients and transactions

Every **Agent** account gets its own five fake Singapore clients, made by `scripts/db/seed_demo.py` on `apply`, `resume` and every deploy, so Client requests always has data to work with:

| Client | Accounts | Planted for testing |
|---|---|---|
| 1 | Savings, Checking, ~3 months of history | The same S$89.90 charged twice, a minute apart (duplicate charge) |
| 2 | same | An S$2,450.00 withdrawal at 2:13 am (unrecognised transaction) |
| 3 | same | S$156.40 marked failed, then charged anyway |
| 4 | same | S$320.00 still pending after 8 days |
| 5 | Savings (pending) | A new, unverified client with no transactions |

- Every Agent also gets six open cases in **Client requests** (one per planted problem, an address change and a general question), entered as if typed in by hand. They appear after that Agent's **first sign-in** plus the next deploy or resume, because cases belong to the sign-in identity. On these cases **Draft reply** works and **Copy reply** copies the text, since there is no Gmail thread to send in.
- Every Agent's clients are independent; Agents invited by hand get theirs on the next deploy or resume.
- Demo transactions have source `DEMO` and demo clients use `@example.com` emails, which never deliver. To test Gmail with a demo client, change its email to a mailbox you control.
- An Agent that already has its demo clients is never seeded again, and nothing is overwritten.
- Transactions have no merchant name; the bank model stores only type, amount, date and status.
- If seeding fails, the run shows a warning and dev still starts. The next deploy or resume tries again.

## 6. Stop dev

Tell the team first ("pausing dev in 10 minutes").

**Normally: pause.** GitHub → Actions → **Dev Environment** → Run workflow: target `dev`, operation `pause`. It stops the servers, NAT gateways and cache and lets the database sleep, but keeps every account, all data and the website address. `resume` brings it back.

**For long breaks: destroy.** Same workflow, operation `destroy`, confirmation `destroy-dev`. Everything below is lost.

While dev is paused, merges to `main` are built but not deployed; `resume` starts the release that was running, and the next merge after resuming deploys the latest code.

## What survives a destroy

| Kept | Lost |
|---|---|
| The root and staff lists, Google OAuth client, email sender verification | Every account's password and authenticator (everyone repeats section 2) |
| Container images, Terraform state, CI/CD | All data: clients, cases, Gmail connections, accounts invited by hand |
| | The website address (it changes; update the Google redirect URI) |
| Demo clients and transactions are created again on the next `apply` | |

Pausing and resuming, or re-running `apply` **without** destroying, keeps everything: accounts, data and the address. Resume also invites anyone added to the root or staff lists while dev was paused.

## Troubleshooting

| Problem | What to do |
|---|---|
| No invitation email | Check Junk/Quarantine. Make sure your email is in a list (section 5) and dev was applied after you were added. Any root can resend from Team. |
| "The new password does not meet the password policy" | Follow the checklist on the screen; the message now names the missing rule. |
| "Not permitted" right after the authenticator step | Sign in again. If it persists, ask whoever has AWS access to check the account's MFA in Cognito. |
| Gmail: "redirect_uri_mismatch" | The Google redirect URI still has an old dev address (section 4). |
| Gmail fetch finds nothing | The client's email must match the sender exactly, and must not be the connected Gmail itself. |
| CD shows "Environment setup is incomplete" | Normal while dev is being created; CD only deploys to a running dev. While paused, CD skips the deploy without an error. |
| `pause`/`resume` says dev is in the wrong state | Pause needs a running dev and resume a paused one. Check the last Dev Environment run. |

Infrastructure details for maintainers: [terraform/architecture-dev.md](../terraform/architecture-dev.md).

## Optional transaction import

The Client Management HTTP service owns client, account and transaction routes. Transaction ingestion runs separately in an optional Lambda; it is disabled by default. CD publishes its ARM64 image alongside Client Management under the same revision with an `-importer` tag.

To enable it, set repository variables `CORE_BANKING_BASE_URL`, `CORE_BANKING_TOKEN_URI` (both HTTPS) and optionally `CORE_BANKING_SOURCE_SYSTEM`. `LEGAL_ENTITY_ID` defaults to `sg` and must match the bank's legal entity. Select `enable_transaction_import` in Dev Environment. The first run creates importer secret metadata and stops with the schedule disabled until its OAuth secret has a current value. Populate the `oauth_secret_arn` shown in Terraform's `deployment.transaction_import` output using Secrets Manager as JSON with `client_id` and `client_secret` fields, then rerun operation `apply`. Never put credentials into repository variables or Terraform inputs.

Start provisions the dedicated importer database login and runs service migrations. The hourly schedule activates only after credential metadata checks and service health checks succeed. Pause and deployment disable new scheduled invocations first; an invocation already running can finish. Resume restores the schedule after checks. Changing the legal entity on an existing environment requires a separate data and identity migration review.

## Optional data lake and Ask the lake

The data lake is a de-identified copy of the CRM's data, exported every 15 minutes, and **Ask the lake** is the Admin page that answers questions over it. Both are off by default.

1. Once only: **Dev Environment**, target `foundation`, operation `apply`, so the `lake-exporter` image repository exists. Then merge to main so CD publishes the image.
2. **Dev Environment**, target `dev`, operation `apply`, with **enable_lake** ticked.
3. Sign in as an Admin and open **Ask the lake**. The first export runs within 15 minutes.

The export and the agent stop while dev is paused and come back on resume. What it creates, how its privacy works, and how to run it on your laptop: [services/lake-exporter/README.md](../services/lake-exporter/README.md).

# Scrooge CRM

A CRM for a retail bank's relationship managers, on AWS (ECS Fargate, Aurora PostgreSQL, Cognito, Bedrock) with a React frontend. Three roles sign in: **Agents** look after their own clients, **Admins** manage staff and see across clients read-only, and the **Root Admin** sets up the admins.

## 1. Testing the current setup

### Where

**Application:** <https://crm.example.com>

The CloudFront address <https://d111111abcdef8.cloudfront.net> serves the same site.

This is the shared dev environment in AWS Singapore (`ap-southeast-1`). If the page doesn't load, dev may be paused to save cost; ask the team to resume it.

### Accounts

For evaluation only.

| Username | Role |
| --- | --- |
| `rootadmin@crm.com` | Root Admin |
| `admin@crm.com` | Admin |
| `agent1@crm.com` | Agent |

**Password:** `REDACTED-PASSWORD` (the same for all three)

**Authenticator-app (TOTP) setup:** disabled for these three accounts. Every other account must set up an authenticator app.

**Synthetic bank upload page:** <https://abc123exampleexampleexample0000.lambda-url.ap-southeast-1.on.aws/>, with no sign-in (the dev output `bank_upload_url`; the address changes only if dev is destroyed and rebuilt). It is the demo bank's page, not the CRM's: send one of the ready-made import scenarios, or your own CSV, and an Admin sees it under **Import runs** within 5 minutes ([how](docs/services/client-management/transaction-simulator.md#upload-page)).

### Test data

Every Agent has synthetic demo data:

- **25 clients**, with `example.com` emails and synthetic, checksum-valid NRICs, for example Wei Ming Tan, Mei Ling Lim and Arjun Pillai.
- **Five of the clients have planted problems**, for testing disputes: a duplicate charge, an unrecognised withdrawal, a failed-then-charged payment, a stuck pending payment, and a new client.
- **The other 20 have six months of everyday banking**, with birthdays and bank anniversaries spread through the year, pinned facts, and notes with remind-me dates, so Client Memory always has follow-ups that are overdue, due today and due this week.
- **Transactions** come in as a bank file per Agent and are imported every 5 minutes. Their IDs start with `DEMO-`, and each import is listed on **Import runs** (Admin).

### What to try

**As the Agent (`agent1@crm.com`)**

- **Clients:** open a client, view their accounts and transactions, add a note, pin a fact, create and edit a client.
- **Smart Case Desk:** open a dispute case, or create one by hand for a client with a planted problem. Check the checklist, client context, findings and **Draft reply**, and move the case through its statuses.
- **Priority rules:** write a rule in plain words, let the AI draft it, then save it and see the Inbox reorder.
- **Client Memory:** open **Follow-ups** and **Calendar**, record a contact, and use **Debrief** to type or paste a few lines about a client and keep the suggestions.
- **Gmail (optional):** connect your own Gmail in **Profile → Connected apps**, then send an email to it from an address matching a client's email to see it become a case.

**As the Admin (`admin@crm.com`)**

- **Team:** invite staff, disable and enable an account, reset a password, promote an Agent.
- **Clients:** see all clients read-only, and hand an Agent's clients to another agent.
- **Audit log:** search every change, including field-by-field history for clients.
- **Ask the Lake:** ask a question such as "disputes per week" and see the SQL it ran.
- **Import runs:** send a scenario (successful, partly successful, truncated, wrong format, duplicate and more) on the synthetic bank's upload page, then watch it import, with each rejected row and its reason.

**As the Root Admin (`rootadmin@crm.com`)**

- **Team:** invite and manage Admins.

## 2. New setup

All infrastructure is Terraform under [terraform/](terraform), deployed by GitHub Actions in `ap-southeast-1`. The full guide is [cloud setup](docs/cloud/setup.md); the steps are:

1. **Prerequisites:** an AWS account, this repository's Actions, and the repository variable `AWS_TERRAFORM_ROLE` (an IAM role trusted through GitHub OIDC). For local work: Terraform 1.14+, the AWS CLI, Java 25, Maven 3.9+, Docker and Node.js.
2. **State backend:** `terraform/bootstrap/` creates the S3 state bucket, once per account ([state backend](docs/cloud/setup.md#state-backend)).
3. **Persistent resources:** run **Infrastructure Operations** on `main`: target `foundation`, then `security`, each `plan` then `apply` ([persistent resources](docs/cloud/setup.md#persistent-resources)).
4. **Operator configuration:** fill the secrets under `scrooge-crm/operator/` in Secrets Manager: `root-email` (Root Admin emails), `sender-address` (an SES-verified sender), and optionally `staff` (`email, ROLE, First Last` per line) and `gmail` (Google OAuth client).
5. **Build:** merge to `main`. **Build & Deploy** publishes the service images and the frontend.
6. **Start dev:** run **Infrastructure Operations**, target `dev`, `plan` then `apply` ([first application startup](docs/cloud/setup.md#first-application-startup)). The run provisions the databases, runs migrations, invites the Root Admin and staff, seeds demo data, and prints **Ready:** with the website URL.
7. **Sign in:** use the invitation email, choose a password and set up an authenticator app. For accounts without an authenticator, see [evaluation accounts](docs/cloud/setup.md#evaluation-accounts).

Optional features (Gmail, Ask the Lake, the synthetic bank, the AI notetaker) are switched on in the dev Apply ([optional integrations](docs/cloud/setup.md#optional-integrations)). Pause, resume, deploy and teardown are in [cloud operations](docs/cloud/operations.md).

To run the services on your own machine instead, follow [local start](docs/local-start.md).

## Documentation

The [documentation hub](docs/README.md) covers architecture, each component, operations and [conventions](docs/conventions/README.md).

# Scrooge Global Bank CRM

An AI-assisted CRM for a retail bank's relationship managers, built as a team project for SMU **CS301 IT Solution Architecture** (AY2026/27 Term 1).

> **Portfolio copy.** This is a cleaned, read-only snapshot of the team's private course repository, shared to show the code and architecture. Live environment details, credentials and account identifiers have been removed, so it will not deploy as-is.

## What it does

Three roles sign in. **Agents** look after their own clients, **Admins** manage staff and see across clients read-only, and the **Root Admin** sets up the admins.

- **User management:** Cognito sign-in with MFA, role-based access, staff invitations and a central audit log.
- **Client profiles and transactions:** clients, accounts and bank-file transaction imports.
- **Smart Case Desk:** Gmail and manual case intake, AI classification, document checklists, client context and AI-drafted replies.
- **Client Memory:** follow-ups, meeting notes from Google Calendar, Zoom and Fireflies, and debriefs.
- **Ask the Lake:** plain-English questions over a de-identified data lake, with the SQL shown.

## Architecture

![Solution view](docs/architecture/diagrams/d0-solution-view.png)

- **Frontend:** React and TypeScript, served from S3 through CloudFront.
- **Services:** Java and Spring Boot microservices on ECS Fargate, plus Python services and AWS Lambda functions.
- **Data:** Aurora PostgreSQL, DynamoDB (audit), S3 and a de-identified data lake.
- **Messaging:** EventBridge and SQS, with a transactional outbox for audit events.
- **AI:** Amazon Bedrock through a private VPC endpoint, and Amazon Transcribe.
- **Infrastructure and delivery:** Terraform, with GitHub Actions CI/CD using AWS OIDC.

More detail: [architecture overview](docs/architecture/overview.md), [solution view](docs/architecture/solution-view.md) and the [diagrams](docs/architecture/diagrams).

## Repository layout

| Folder | Contents |
| --- | --- |
| `frontend/` | React web app |
| `services/` | Spring Boot and Python microservices |
| `lambdas/` | AWS Lambda functions (audit ingestion, document reader, bank upload, sign-in events) |
| `terraform/` | Infrastructure as code |
| `docs/` | Architecture, service guides and conventions |

## My contribution

I (Loh Kai Zhe, [@WyattLeoz](https://github.com/WyattLeoz)) built the **Meeting Copilot**, an AI meeting preparation service. It was developed as its own microservice and later folded into the case service, so its code is preserved here in [`services/meeting-copilot`](services/meeting-copilot) with its [feature spec](docs/features/feature-05-meeting-context-copilot.md).

- Combines CRM data with Gmail, Google Calendar and Zoom context to prepare client meetings, with source traceability.
- Connectors for Gmail, Google Calendar and Zoom, plus meeting notes from Fireflies and Google Calendar in the case service.
- Context processing to filter, deduplicate and select client information before AI generation.
- A human-in-the-loop review flow where agents edit, regenerate and approve AI-generated content.
- Agent-to-client access control, workflow event logging and ArchUnit layering tests.

## Team

Built by a team of students at Singapore Management University. All client data in this repository is synthetic.

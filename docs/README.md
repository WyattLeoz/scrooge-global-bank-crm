# Documentation

## Run the application

- [Local start](local-start.md): prerequisites and service startup order.
- [Frontend setup](frontend/setup.md): local modes, cloud build and test commands.
- [Cloud setup](cloud/setup.md): prepare AWS/GitHub and start the shared environment.
- [Cloud operations](cloud/operations.md): deploy, pause, resume, troubleshoot and tear down.
- [Disaster recovery](cloud/disaster-recovery.md): RTO/RPO per failure, backups and restore steps.
- [End-to-end test](https://github.com/cs301-itsa/project-2026-27T1-G1-T6/issues/161): a manual pass through every feature on dev, as a GitHub issue. For a new round, copy its body into a new issue; its pictures are Excalidraw files in [architecture/diagrams/e2e-issue/](architecture/diagrams/e2e-issue/).

## Components

- [User Management](services/user-management/README.md)
- [Centralized audit trail](services/user-management/audit.md)
- [Client Management](services/client-management/README.md)
- [Client Request & Case Management](services/client-request-case-management/README.md)
- [Document reader](services/document-reader/README.md)
- [Lake exporter](services/lake-exporter/README.md)
- [Notetaker transcription](services/notetaker-transcription/README.md) (preview; deployed in dev by default)
- [Engagement & Outreach](services/engagement-outreach/README.md)
- [Frontend design rules](frontend/design-rule.md)
- [Usability test kit](frontend/usability-test-kit.md): five tasks, SUS and a findings template

## Development reference

- [System architecture](architecture/overview.md)
- [Solution view](architecture/solution-view.md): AWS diagrams of the whole system, resilience, security and delivery, the shared request and audit flows, each element's Terraform, and [how to edit the diagrams](architecture/solution-view.md#keeping-the-diagrams-true) (the AWS drawings and the Excalidraw sequence diagrams)
- Feature pages, each with its AWS view and sequence diagrams: [1 User Management](architecture/features/feature-1-user-management.md), [2 Client Profile](architecture/features/feature-2-client-profile.md), [3 Transactions](architecture/features/feature-3-transactions.md), [4 Smart Case Desk](architecture/features/feature-4-smart-case-desk.md), [5 Client Memory](architecture/features/feature-5-client-memory.md), [6 Ask the Lake](architecture/features/feature-6-ask-the-lake.md)
- [How the CRM meets the brief](architecture/brief-coverage.md): Features 1–6, design choices and known limits
- [AI evaluation approach](architecture/ai-evaluation.md)
- [Development conventions](conventions/README.md)

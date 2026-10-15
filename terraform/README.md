# Terraform

All AWS infrastructure belongs under this directory. Bootstrap and the independent document tester are unchanged.

| Root | Lifetime | Purpose |
| --- | --- | --- |
| `bootstrap/` | Persistent | Remote state foundation; independently administered |
| `foundation/` | Persistent | ECR repositories, frontend artifacts, operator configuration |
| `security/` | Persistent | GuardDuty and CloudTrail |
| `environments/dev/` | Disposable | Shared application environment |
| `environments/dev/document-tester/` | Independent | Existing document testing deployment |
| `modules/` | Child modules | Reusable Terraform components |

See [architecture and operations](architecture-dev.md) for startup, deployment, destruction, prerequisites, and current application gaps. No Terraform apply or destroy is part of local validation.

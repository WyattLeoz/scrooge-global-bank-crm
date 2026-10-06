# Dev AWS architecture

## Current decisions

- `main` represents the only environment. There is no production root module.
- Resources are created in `ap-southeast-1` using Terraform only.
- The existing bootstrap state bucket remains an independently managed foundation.
- The VPC spans two Availability Zones but initially uses one NAT gateway to control cost.
- The first deployed vertical slice is User Management.
- Aurora PostgreSQL Serverless v2 starts with one writer and a `0.5` ACU minimum. Terraform selects the latest available regional engine during planning. Newer engines can support zero ACUs, but the selected regional platform must be verified before enabling it.
- Cognito uses its default email delivery and TOTP MFA. A custom domain and Route 53 zone are not required.
- Container images use immutable Git commit tags. Persistent ECR repositories are owned by `terraform/foundation`; this disposable root only consumes published images.

## Repository gaps

The architecture diagram describes six services, while the repository currently contains four service directories and does not yet agree with the intended service boundaries. Infrastructure must only deploy services that exist. Service names are supplied to reusable modules rather than embedded in the Docker build workflow so later corrections do not require a new CI design.

The existing Terraform below individual service folders is not part of this deployment root. In particular, User Management currently depends on CloudFormation exports and an absent shared module. The dev root replaces those deployment dependencies without changing application source code.

## Start and stop semantics

Starting applies the dev root, publishes an immutable image when needed, and raises the requested ECS desired count. Stopping sets the ECS desired count to zero. Aurora remains allocated at its configured minimum; storage, one NAT gateway, and other persistent resources continue to incur charges.

The manual workflow also provides a `destroy` operation for this disposable environment. It requires the exact confirmation `destroy-dev` and deletes the dev resources and their application data without taking a final Aurora snapshot. The independently managed bootstrap state bucket is outside the dev root and is retained.

## Planned growth

After the User Management slice works, Account and Client Management can be attached to the shared ECS, Cognito, and Aurora foundations. An Aurora reader, a NAT gateway per Availability Zone, CloudFront VPC origins, WAF, Valkey, Bedrock, Textract, and the event platform should be introduced only when the corresponding workloads are ready.

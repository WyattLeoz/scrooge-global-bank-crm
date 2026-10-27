# Terraform

AWS infrastructure is managed exclusively here with Terraform. Bootstrap, foundation, security and environment roots own separate lifecycles; reusable modules live under `modules/`.

See [cloud setup](../docs/cloud/setup.md) for roots and initial provisioning, and [cloud operations](../docs/cloud/operations.md) for deployment and lifecycle commands. Apply/destroy requires explicit approval.

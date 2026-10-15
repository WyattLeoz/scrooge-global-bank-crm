# Delivery foundation

This independently applied root owns persistent delivery artifacts: ECR repositories for the six canonical services, database tools and the optional document model; the private frontend build bucket; and persistent operator metadata. It does not own runtime infrastructure and is not destroyed with the dev environment.

Its remote state is stored at `foundation/terraform.tfstate` in the bootstrap state bucket.

## Normal management

Use **Dev Environment** with target **foundation** and operation **plan**. Review the log, then select **apply** on main. The workflow uses the selected main commit and generates a fresh saved plan; no SHA input is required. Normal Apply rejects deletions and replacements. Foundation survives dev destruction.

## One-time setup locally

Authenticate to the project AWS account, then run:

```powershell
cd terraform/foundation
terraform init
terraform fmt -check
terraform validate
terraform plan -out=foundation.tfplan
terraform apply foundation.tfplan
```

Do not run `terraform destroy` during normal development. CD and Dev Environment require these resources to remain available while the runtime environment is absent.

If an existing resource belongs to another state, review a state migration before managing it here. Never import the same resource into two states.

End-of-project teardown requires reviewing Destroy Plan and providing `destroy-foundation` confirmation. Images, artifact versions and retained operator configuration need explicit handling; the workflow never automatically purges them. See [operations and recovery](../architecture-dev.md).

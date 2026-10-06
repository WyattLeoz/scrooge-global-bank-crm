# Delivery foundation

This independently applied root owns persistent delivery artifacts: one ECR repository for each of the six canonical services and the private frontend build bucket. It does not own runtime infrastructure and is not destroyed with the dev environment. Migration images share their service repository and use `migration-<commit-sha>` tags.

Its remote state is stored at `foundation/terraform.tfstate` in the bootstrap state bucket.

## Apply locally

Authenticate to the project AWS account, then run:

```powershell
cd terraform/foundation
terraform init
terraform fmt -check
terraform validate
terraform plan -out=foundation.tfplan
terraform apply foundation.tfplan
```

Do not run `terraform destroy` during normal development. The service and frontend workflows require these resources to remain available while the runtime environment is absent.

If an ECR repository already exists in the disposable dev state, destroy that disposable environment before applying this root. Do not import the same AWS resource into two Terraform states.

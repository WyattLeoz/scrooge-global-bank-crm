# Terraform

All AWS infrastructure for this project belongs here and is managed with Terraform only.

```text
terraform/
├── bootstrap/          # Independently applied remote-state foundation
├── foundation/         # Persistent ECR and frontend artifacts
├── environments/
│   └── dev/            # The single deployable environment
└── modules/            # Reusable child modules
```

`main` is the source branch for the dev environment. Pull requests plan changes; merges build immutable container images. Applying and stopping the environment remain manual operations.

See [dev architecture](architecture-dev.md) for the current decisions and known gaps.

## GitHub configuration

Set `AWS_TERRAFORM_ROLE` as a repository variable. Its GitHub OIDC trust policy must allow both the `main` branch subject used by manual start/stop runs and the repository `pull_request` subject used by Terraform plans. The role also needs permissions for the resources declared by the dev root; the bootstrap workflow does not change that role.


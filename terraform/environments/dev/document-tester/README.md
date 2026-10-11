# Document Verification AWS tester

Account `123456789012`, region `ap-southeast-1`. Independent state: `environments/dev/document-tester/terraform.tfstate` in the existing state bucket. Bootstrap, foundation and shared dev configurations are unchanged. The API ECR repository remains owned by foundation state.

## Previously deployed and checked — 10 October 2026

The tester stack was torn down after verification. Its previous API address is no longer active, and its Terraform state is empty. The initial deployment created 68 prerequisite and 5 runtime resources. The GPU update replaced the CPU model and endpoint configuration with an `ml.g5.xlarge` endpoint using a CUDA image. The 836×514 PNG that had timed out on CPU then completed through the API with no failures and a mask. These are historical checks; no AWS resources are currently running for this tester.

Use [TESTING.md](TESTING.md) for copy-and-paste commands and the verified GPU test result, and [TEARDOWN.md](TEARDOWN.md) to remove the deployment after testing.

## Public address and processing

API Gateway provides an AWS-generated HTTPS URL. Its VPC link reaches an internal ALB; the ALB reaches private ECS tasks on port 8080. Public API routes expose uploads, results and masks. Health checks stay internal. HTTPS terminates at API Gateway; traffic inside the private VPC uses HTTP. No custom domain or ACM certificate is used.

One ECS task runs the API and its scheduled job worker. The task uses PostgreSQL, private S3, Textract and SageMaker. `SPRING_PROFILES_ACTIVE=tester` selects the tester authentication implemented in the feature branch; no external CRM management services or Cognito are needed.

Tester username: `document-tester`. Allowed client: `00000000-0000-0000-0000-000000000002`.

## Deployment phases

1. Review the infrastructure plan and running costs, then explicitly approve Terraform apply. With defaults, Terraform creates storage, database, network, secret metadata, IAM, ECS cluster, private ALB and API Gateway. The API task and SageMaker endpoint are not started yet.
2. Publish the immutable API and model images, upload the verified model artifact, and populate the tester secret. RDS generates and manages its own password in Secrets Manager.
3. Supply the image digests, version-specific model artifact key and converted checkpoint hash in a Git-ignored local tfvars file. Set `enable_model_endpoint=true` and `enable_api=true`. Review the runtime plan before applying it under the user’s approved deployment scope.
4. Confirm healthy endpoint and ECS service, then upload an image over HTTPS and retrieve its analysis and mask.

The first phase provisions billable resources even before runtime starts. API Gateway will return an error until healthy tasks exist. Two phases allow model storage and ECR to exist before their runtime consumers start; no Terraform targeting is required.

## Credentials and secrets

The operator uses AWS CLI profile `doc-verification`; Terraform can use a temporary credential-process profile that exports this CLI login's credentials without printing them. Deployed ECS uses IAM roles, not CLI profiles or embedded keys.

ECS injects passwords using secret ARN references. Do not put passwords in tfvars or Terraform resources. The tester secret value will be generated outside Terraform state; RDS manages the database secret. Replacing either password requires newly launched ECS tasks. Retrieve the tester password through Secrets Manager's console when needed and let curl prompt for it.

Keep `.terraform.lock.hcl` in Git. Never commit credentials, local tfvars, plans, state, `.terraform/` or model weights. Terraform 1.14 or later is required.

## Test commands after deployment

Use `terraform output -raw api_url` to obtain the actual HTTPS address. Replace `API_URL` below:

```sh
curl --fail-with-body -i --user document-tester \
  -H "Idempotency-Key: tester-$(uuidgen)" \
  -F "file=@$HOME/Downloads/test-image-small.png;type=image/png" \
  "API_URL/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses"
```

Curl prompts for the tester password. Copy the returned analysis ID and use:

```sh
curl --fail-with-body --user document-tester \
  "API_URL/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses/ANALYSIS_ID"
curl --fail-with-body --user document-tester \
  "API_URL/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses/ANALYSIS_ID/mask" \
  --output "$HOME/Downloads/document-mask.png"
```

PNG/JPEG only, at most 5 MiB and 4 million pixels, with dimensions 64..4096. Expect `simulated=false`; errors remain errors. Scores are review evidence rather than authenticity probabilities.

## Costs and shutdown

The repeatable removal procedure is saved in [TEARDOWN.md](TEARDOWN.md). Run `./tf.sh` from this root to use the configured AWS CLI login.

See COSTS.md for the estimated GPU tester cost if redeployed: approximately $1,560/month or $52/day before usage and tax. RDS, NAT, ALB and SageMaker can keep charging while provisioned, even when idle. Disabling the API task alone does not stop the other charges. Shutdown needs a reviewed Terraform plan and explicit approval; the database has deletion protection and a final snapshot, and S3/ECR contents prevent silent deletion. Retained snapshots and data can continue to cost money.

# Tear down the document tester after testing

## What this teardown removes

This removes the isolated document tester deployment in AWS account **123456789012**, region **ap-southeast-1**. It deletes the tester API Gateway, ECS service/task and cluster, SageMaker endpoint/model/configuration, PostgreSQL database, tester S3 buckets (including uploaded originals, masks and model artifact), tester model ECR repository, and the tester VPC/networking, IAM roles, logs and secret. The shared API ECR repository and Terraform state foundation are retained.

The database will be deleted without a final snapshot. Database contents and objects in both tester buckets are permanently discarded. The tester endpoint and other provisioned resources continue to incur charges until deletion completes.

The deployment uses on-demand usage billing, not an upfront purchase. The full stack is estimated at about USD 11/day plus usage/tax. Resources charge while provisioned even when your terminal is closed. Deleting them does not cancel charges already incurred. See [COSTS.md](COSTS.md).

## Approval and deletion steps

Inspect the concrete Terraform plan and obtain explicit approval before applying any change that removes resources. Approval of deployment or of the protection-setting update is not approval to delete the stack.

## Do it yourself

These steps permanently delete uploaded documents, masks, tester model weights and the tester database. Save anything you want first. Only use this isolated root, never bootstrap, foundation or the shared dev root.

```sh
cd /Users/dev/Projects/crm-document-verification/terraform/environments/dev/document-tester
aws sts get-caller-identity --profile doc-verification --region ap-southeast-1
./tf.sh init -reconfigure
```

Confirm account **123456789012**. If your CLI session expired, log in again with the same profile. `tf.sh` uses that login; it locates installed Terraform or the temporary executable prepared for this deployment. Terraform >= 1.14 is required.

1. In this directory's `storage.tf`, change these four settings for cleanup:

   ```hcl
   force_destroy       = true   # tester S3 buckets, including object versions
   force_delete        = true   # tester model ECR repository and images
   deletion_protection = false  # tester RDS instance
   skip_final_snapshot = true   # discard the test database without a billed snapshot
   ```

   Keep these as local teardown edits. Do not apply them to other roots. If you need a database backup, keep `skip_final_snapshot = false`; its final snapshot will remain outside this Terraform state and can continue to incur storage charges.

2. Plan the protection change. Inspect it: the plan should change database deletion protection and cleanup settings, not delete running resources yet.

   ```sh
   ./tf.sh plan -out=/private/tmp/document-tester-unprotect.tfplan
   ./tf.sh show -no-color /private/tmp/document-tester-unprotect.tfplan
   ```

   After approving the reviewed change, run:

   ```sh
   ./tf.sh apply /private/tmp/document-tester-unprotect.tfplan
   ```

3. Prepare and inspect the actual deletion plan:

   ```sh
   ./tf.sh plan -destroy -out=/private/tmp/document-tester-destroy.tfplan
   ./tf.sh show -no-color /private/tmp/document-tester-destroy.tfplan
   ```

   It should delete only this tester's resources, including SageMaker endpoint, ECS service, RDS, NAT gateway/EIP, ALB, API Gateway, buckets and model repository. The existing shared API ECR repository and Terraform state foundation must remain.

4. After approving the deletion plan, execute it and wait for completion:

   ```sh
   ./tf.sh apply /private/tmp/document-tester-destroy.tfplan
   ./tf.sh state list
   ```

   The state list should be empty. A failed or interrupted deletion can leave resources charging: fix the reported error and review a fresh destroy plan. Never delete the state file to “remove” infrastructure.

5. The shared API ECR repository is retained. Optionally delete only this deployment's API image tag, `tester-20261010-f894921`, through the ECR console. Do not delete the repository or other images. If a final database snapshot was retained, remove it separately when you no longer need it. Check the AWS Billing console after its usage data updates; billing is not an instant confirmation of deletion.

The tester secret is scheduled for deletion with a seven-day recovery window. Do not remove shared credentials or the state bucket. Restore the four local cleanup edits to their original values before deploying a fresh tester again.

## Check after teardown

In AWS Console account **123456789012**, region **ap-southeast-1**, check:

- [ ] **SageMaker → Inference → Endpoints**: tester endpoint is gone; its endpoint configuration and model are also gone.
- [ ] **ECS → Clusters**: tester cluster and service are gone.
- [ ] **RDS → Databases**: tester database is gone.
- [ ] **S3 → Buckets**: both tester buckets are gone.
- [ ] **EC2 → VPCs** and **NAT Gateways**: tester VPC and NAT gateway are gone.
- [ ] **API Gateway → APIs**: tester API is gone.
- [ ] **ECR → Private repositories**: tester model repository is gone; shared `scrooge-crm/document-verification` API repository remains.
- [ ] **Secrets Manager**: tester secret is scheduled for deletion. It can remain listed during the seven-day recovery window.
- [ ] **CloudWatch → Log groups**: tester log groups are gone.
- [ ] From this directory, run `./tf.sh state list`; it returns no managed resources.
- [ ] After billing data updates, **Billing and Cost Management → Bills** shows no new tester resource charges. Billing data can lag, and deletion does not reverse charges already incurred.

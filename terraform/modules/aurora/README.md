# aurora

Private Aurora PostgreSQL Serverless v2 cluster with one writer and one reader in separate AZs. The root supplies the encryption key, stable AZ order, application security group and data subnets. Backup retention, deletion protection and the final snapshot are inputs, so a disposable root can stay destroyable; `snapshot_identifier` creates the cluster from a snapshot for a restore. Outputs provide the endpoint, cluster ARN and administrator secret ARN metadata for private provisioning; no secret value is returned.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout) and [disaster recovery](../../../docs/cloud/disaster-recovery.md).

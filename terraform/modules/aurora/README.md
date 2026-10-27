# aurora

Private Aurora PostgreSQL Serverless v2 cluster with one writer and one reader in separate AZs. The root supplies the encryption key, stable AZ order, application security group and data subnets. Outputs provide the endpoint and administrator secret ARN metadata for private provisioning; no secret value is returned.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

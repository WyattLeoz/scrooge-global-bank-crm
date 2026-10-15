# aurora

Private Aurora PostgreSQL Serverless v2 cluster with one writer and one reader in separate AZs. The root supplies the encryption key, stable AZ order, application security group and data subnets. Outputs provide the endpoint and administrator secret ARN metadata for private provisioning; no secret value is returned.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.

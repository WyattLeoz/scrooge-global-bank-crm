# valkey

Private two-node Valkey replication group with automatic failover and Multi-AZ enabled. The root supplies its encryption key, stable AZ order, application security group and data subnets.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.

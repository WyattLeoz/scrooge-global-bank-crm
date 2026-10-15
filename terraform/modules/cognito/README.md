# cognito

User pool, hosted domain, machine resource servers, machine clients and public frontend client. Machine scopes come from the root service catalogue. Outputs expose identifiers and public authentication configuration; client secrets remain in encrypted Terraform state.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.

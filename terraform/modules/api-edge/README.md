# api-edge

CloudFront distribution and VPC origin, frontend origin access control and bucket policy, SPA routing function and CloudFront WAF. The root passes frontend bucket metadata, a listener-ready ALB origin and providers aws and aws.edge. Bucket creation and lifecycle stay at the root.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.

# internal-alb

Private application load balancer, CloudFront ingress rules, HTTP listener, service target groups and routing. Target groups exist before ECS tasks and the target output waits for listener rules. The separate origin output waits only for the listener and ingress rule, so CloudFront does not depend on ECS.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.

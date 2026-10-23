# internal-alb

Private application load balancer, CloudFront ingress rules, HTTP listener, service target groups and routing. Target groups exist before ECS tasks and the target output waits for listener rules. The separate origin output waits only for the listener and ingress rule, so CloudFront does not depend on ECS.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.

`routes` defines each enabled service's primary rule. Optional `additional_routes` entries define stable rule keys with `service`, `priority`, and `paths`, forwarding to that service's existing target group. Entries for disabled services are omitted. Priorities must be unique across the listener, including the current-user rule at 21 and external rules such as lake at 45. Dev uses Client Management priorities 30 (clients), 31 (accounts), and 32 (transactions).

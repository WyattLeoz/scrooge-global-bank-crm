# internal-alb

Private application load balancer, CloudFront ingress rules, HTTP listener, service target groups and routing. Target groups exist before ECS tasks and the target output waits for listener rules. The separate origin output waits only for the listener and ingress rule, so CloudFront does not depend on ECS.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

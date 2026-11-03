# internal-alb

Private application load balancer, CloudFront ingress rules, HTTP listener, service target groups and routing. Target groups exist before ECS tasks and the target output waits for listener rules. The separate origin output waits only for the listener and ingress rule, so CloudFront does not depend on ECS.

Each service has an HTTPS:8443 target group (`crmt-`, HTTPS health checks on the readiness path), and every listener rule forwards to it alone. Every target group checks every 10 s with a 5 s timeout; 2 passes make a target healthy and 3 failures unhealthy, so a new task takes traffic about 20 s after it is ready. The ALB does not validate target certificates, so each task's self-signed certificate is enough. The rules keep a one-group `forward` block rather than `target_group_arn`, because from the previous two-group block the provider then only drops a set element. CloudFront still reaches the listener over HTTP:80.

The HTTP:8080 groups (`crm-`) and the ALB's egress rule to 8080 are retired: no rule or service uses them, and the next release deletes them. They could not go in the same apply that moved the rules and services off them, because Terraform destroys a removed resource before it updates the resources that referenced it, and the ALB refuses to delete a target group a rule still forwards to.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

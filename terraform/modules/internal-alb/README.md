# internal-alb

Private application load balancer, CloudFront ingress rules, HTTP listener, service target groups and routing. Target groups exist before ECS tasks and the target output waits for listener rules. The separate origin output waits only for the listener and ingress rule, so CloudFront does not depend on ECS.

Each service has two target groups: HTTP:8080 (`crm-`) and HTTPS:8443 (`crmt-`, HTTPS health checks on the readiness path). Both check every 10 s with a 5 s timeout; 2 passes make a target healthy and 3 failures unhealthy, so a new task takes traffic about 20 s after it is ready. The ALB does not validate target certificates, so each task's self-signed certificate is enough. Every listener rule forwards to both by weight, so both stay associated with the load balancer, as ECS requires; `target_protocol` picks the one with weight 1: `http` and `attach` keep traffic on HTTP, `https` moves it to HTTPS. The ALB security group may reach the application group on 8080 and 8443. CloudFront still reaches the listener over HTTP:80.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

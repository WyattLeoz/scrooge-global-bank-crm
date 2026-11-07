# ECS service

One Fargate service (0.5 vCPU and 1 GiB unless `cpu` and `memory` say otherwise), discovery registration, task role and autoscaling on CPU, memory and ALB requests per target. The root owns shared execution permissions and retained log groups. Listener-ready target groups are inputs; this module does not depend on CloudFront.

The container maps 8080 (plain HTTP, for Cloud Map callers) and 8443 (HTTPS for the load balancer, with `CRM_ALB_TLS_PORT=8443` in its environment). The service registers its tasks with the HTTPS target group (`target_group_arn`) on 8443 only.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

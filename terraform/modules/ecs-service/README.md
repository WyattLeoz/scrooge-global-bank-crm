# ECS service

One Fargate service, discovery registration, task role and autoscaling on CPU, memory and ALB requests per target. The root owns shared execution permissions and retained log groups. Listener-ready target groups are inputs; this module does not depend on CloudFront.

The container maps 8080 (plain HTTP, for Cloud Map callers) and 8443 (HTTPS for the load balancer, with `CRM_ALB_TLS_PORT=8443` in its environment). The service always registers with the HTTP target group, and also with the HTTPS one unless `target_protocol` is `http`. The delivery runner chooses that mode, because ECS refuses a load balancer whose container port the running task definition lacks.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

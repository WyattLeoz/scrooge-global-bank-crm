moved {
  from = aws_security_group.database
  to   = module.aurora.aws_security_group.database
}

moved {
  from = aws_vpc_security_group_ingress_rule.database
  to   = module.aurora.aws_vpc_security_group_ingress_rule.database
}

moved {
  from = aws_db_subnet_group.main
  to   = module.aurora.aws_db_subnet_group.main
}

moved {
  from = aws_rds_cluster.main
  to   = module.aurora.aws_rds_cluster.main
}

moved {
  from = aws_rds_cluster_instance.writer
  to   = module.aurora.aws_rds_cluster_instance.writer
}

moved {
  from = aws_rds_cluster_instance.reader
  to   = module.aurora.aws_rds_cluster_instance.reader
}

moved {
  from = aws_elasticache_subnet_group.main
  to   = module.valkey[0].aws_elasticache_subnet_group.main
}

moved {
  from = aws_security_group.cache
  to   = module.valkey[0].aws_security_group.cache
}

moved {
  from = aws_vpc_security_group_ingress_rule.cache
  to   = module.valkey[0].aws_vpc_security_group_ingress_rule.cache
}

moved {
  from = aws_elasticache_replication_group.main
  to   = module.valkey[0].aws_elasticache_replication_group.main
}

moved {
  from = aws_cognito_user_pool.main
  to   = module.cognito.aws_cognito_user_pool.main
}

moved {
  from = aws_cognito_user_pool_domain.main
  to   = module.cognito.aws_cognito_user_pool_domain.main
}

moved {
  from = aws_cognito_resource_server.user
  to   = module.cognito.aws_cognito_resource_server.user
}

moved {
  from = aws_cognito_resource_server.client
  to   = module.cognito.aws_cognito_resource_server.client
}

moved {
  from = aws_cognito_user_pool_client.human
  to   = module.cognito.aws_cognito_user_pool_client.human
}

moved {
  from = aws_cognito_user_pool_client.machine
  to   = module.cognito.aws_cognito_user_pool_client.machine
}

moved {
  from = aws_sqs_queue.dead_letter["notifications"]
  to   = module.queue["notifications"].aws_sqs_queue.dead_letter
}

moved {
  from = aws_sqs_queue.main["notifications"]
  to   = module.queue["notifications"].aws_sqs_queue.main
}

moved {
  from = aws_sqs_queue_redrive_allow_policy.main["notifications"]
  to   = module.queue["notifications"].aws_sqs_queue_redrive_allow_policy.main
}

moved {
  from = aws_sqs_queue.dead_letter["audit"]
  to   = module.queue["audit"].aws_sqs_queue.dead_letter
}

moved {
  from = aws_sqs_queue.main["audit"]
  to   = module.queue["audit"].aws_sqs_queue.main
}

moved {
  from = aws_sqs_queue_redrive_allow_policy.main["audit"]
  to   = module.queue["audit"].aws_sqs_queue_redrive_allow_policy.main
}

moved {
  from = aws_sqs_queue.dead_letter["document-jobs"]
  to   = module.queue["document-jobs"].aws_sqs_queue.dead_letter
}

moved {
  from = aws_sqs_queue.main["document-jobs"]
  to   = module.queue["document-jobs"].aws_sqs_queue.main
}

moved {
  from = aws_sqs_queue_redrive_allow_policy.main["document-jobs"]
  to   = module.queue["document-jobs"].aws_sqs_queue_redrive_allow_policy.main
}

moved {
  from = aws_security_group.ingress
  to   = module.internal_alb.aws_security_group.ingress
}

moved {
  from = aws_vpc_security_group_ingress_rule.cloudfront
  to   = module.internal_alb.aws_vpc_security_group_ingress_rule.cloudfront
}

moved {
  from = aws_vpc_security_group_egress_rule.ingress
  to   = module.internal_alb.aws_vpc_security_group_egress_rule.ingress
}

moved {
  from = aws_lb.main
  to   = module.internal_alb.aws_lb.main
}

moved {
  from = aws_lb_listener.main
  to   = module.internal_alb.aws_lb_listener.main
}

moved {
  from = aws_lb_target_group.service
  to   = module.internal_alb.aws_lb_target_group.service
}

moved {
  from = aws_lb_listener_rule.service
  to   = module.internal_alb.aws_lb_listener_rule.service
}

moved {
  from = aws_lb_listener_rule.current_user
  to   = module.internal_alb.aws_lb_listener_rule.current_user
}

moved {
  from = aws_lb_listener_rule.document_unavailable
  to   = module.internal_alb.aws_lb_listener_rule.document_unavailable
}

moved {
  from = aws_cloudfront_vpc_origin.main
  to   = module.api_edge.aws_cloudfront_vpc_origin.main
}

moved {
  from = aws_cloudfront_origin_access_control.frontend
  to   = module.api_edge.aws_cloudfront_origin_access_control.frontend
}

moved {
  from = aws_cloudfront_function.spa
  to   = module.api_edge.aws_cloudfront_function.spa
}

moved {
  from = aws_cloudfront_distribution.main
  to   = module.api_edge.aws_cloudfront_distribution.main
}

moved {
  from = aws_s3_bucket_policy.frontend
  to   = module.api_edge.aws_s3_bucket_policy.frontend
}

moved {
  from = aws_wafv2_web_acl.main
  to   = module.api_edge.aws_wafv2_web_acl.main
}

moved {
  from = aws_iam_role.service["user-management"]
  to   = module.service["user-management"].aws_iam_role.service
}

moved {
  from = aws_iam_role.service["client-management"]
  to   = module.service["client-management"].aws_iam_role.service
}

moved {
  from = aws_iam_role.service["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_iam_role.service
}

moved {
  from = aws_iam_role.service["document-verification"]
  to   = module.service["document-verification"].aws_iam_role.service
}

moved {
  from = aws_iam_role_policy.service["user-management"]
  to   = module.service["user-management"].aws_iam_role_policy.service
}

moved {
  from = aws_iam_role_policy.service["client-management"]
  to   = module.service["client-management"].aws_iam_role_policy.service
}

moved {
  from = aws_iam_role_policy.service["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_iam_role_policy.service
}

moved {
  from = aws_iam_role_policy.service["document-verification"]
  to   = module.service["document-verification"].aws_iam_role_policy.service
}

moved {
  from = aws_service_discovery_service.main["user-management"]
  to   = module.service["user-management"].aws_service_discovery_service.main
}

moved {
  from = aws_service_discovery_service.main["client-management"]
  to   = module.service["client-management"].aws_service_discovery_service.main
}

moved {
  from = aws_service_discovery_service.main["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_service_discovery_service.main
}

moved {
  from = aws_service_discovery_service.main["document-verification"]
  to   = module.service["document-verification"].aws_service_discovery_service.main
}

moved {
  from = aws_ecs_task_definition.service["user-management"]
  to   = module.service["user-management"].aws_ecs_task_definition.service
}

moved {
  from = aws_ecs_task_definition.service["client-management"]
  to   = module.service["client-management"].aws_ecs_task_definition.service
}

moved {
  from = aws_ecs_task_definition.service["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_ecs_task_definition.service
}

moved {
  from = aws_ecs_task_definition.service["document-verification"]
  to   = module.service["document-verification"].aws_ecs_task_definition.service
}

moved {
  from = aws_ecs_service.main["user-management"]
  to   = module.service["user-management"].aws_ecs_service.main
}

moved {
  from = aws_ecs_service.main["client-management"]
  to   = module.service["client-management"].aws_ecs_service.main
}

moved {
  from = aws_ecs_service.main["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_ecs_service.main
}

moved {
  from = aws_ecs_service.main["document-verification"]
  to   = module.service["document-verification"].aws_ecs_service.main
}

moved {
  from = aws_appautoscaling_target.service["user-management"]
  to   = module.service["user-management"].aws_appautoscaling_target.service
}

moved {
  from = aws_appautoscaling_target.service["client-management"]
  to   = module.service["client-management"].aws_appautoscaling_target.service
}

moved {
  from = aws_appautoscaling_target.service["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_appautoscaling_target.service
}

moved {
  from = aws_appautoscaling_target.service["document-verification"]
  to   = module.service["document-verification"].aws_appautoscaling_target.service
}

moved {
  from = aws_appautoscaling_policy.cpu["user-management"]
  to   = module.service["user-management"].aws_appautoscaling_policy.cpu
}

moved {
  from = aws_appautoscaling_policy.cpu["client-management"]
  to   = module.service["client-management"].aws_appautoscaling_policy.cpu
}

moved {
  from = aws_appautoscaling_policy.cpu["meeting-copilot"]
  to   = module.service["meeting-copilot"].aws_appautoscaling_policy.cpu
}

moved {
  from = aws_appautoscaling_policy.cpu["document-verification"]
  to   = module.service["document-verification"].aws_appautoscaling_policy.cpu
}

moved {
  from = module.valkey
  to   = module.valkey[0]
}

# One CloudWatch dashboard for dev: traffic, the services, Aurora, the audit pipeline, and the import and
# lake runs. Every widget reads metrics or logs that already exist; nothing new is collected.

locals {
  dashboard_services = sort(keys(local.active))
  dashboard_region   = var.aws_region
  dashboard_alb      = module.internal_alb.arn_suffix
  dashboard_cluster  = aws_ecs_cluster.main.name
  dashboard_aurora   = module.aurora.cluster_id

  dashboard_widgets = concat([
    {
      type = "metric", x = 0, y = 0, width = 8, height = 6
      properties = {
        title = "Load balancer requests and server errors", region = local.dashboard_region, stat = "Sum", period = 60
        metrics = [
          ["AWS/ApplicationELB", "RequestCount", "LoadBalancer", local.dashboard_alb],
          [".", "HTTPCode_Target_5XX_Count", ".", "."],
          [".", "HTTPCode_ELB_5XX_Count", ".", "."],
        ]
      }
    },
    {
      type = "metric", x = 8, y = 0, width = 8, height = 6
      properties = {
        title = "Response time (p50, p95)", region = local.dashboard_region, period = 60
        metrics = [
          ["AWS/ApplicationELB", "TargetResponseTime", "LoadBalancer", local.dashboard_alb, { stat = "p50" }],
          ["...", { stat = "p95" }],
        ]
      }
    },
    {
      type = "metric", x = 16, y = 0, width = 8, height = 6
      properties = {
        title   = "Running tasks", region = local.dashboard_region, stat = "Average", period = 60
        metrics = [for service in local.dashboard_services : ["ECS/ContainerInsights", "RunningTaskCount", "ClusterName", local.dashboard_cluster, "ServiceName", service]]
      }
    },
    {
      type = "metric", x = 0, y = 6, width = 12, height = 6
      properties = {
        title   = "Service CPU (%)", region = local.dashboard_region, stat = "Average", period = 60
        metrics = [for service in local.dashboard_services : ["AWS/ECS", "CPUUtilization", "ClusterName", local.dashboard_cluster, "ServiceName", service]]
      }
    },
    {
      type = "metric", x = 12, y = 6, width = 12, height = 6
      properties = {
        title   = "Service memory (%)", region = local.dashboard_region, stat = "Average", period = 60
        metrics = [for service in local.dashboard_services : ["AWS/ECS", "MemoryUtilization", "ClusterName", local.dashboard_cluster, "ServiceName", service]]
      }
    },
    {
      type = "metric", x = 0, y = 12, width = 6, height = 6
      properties = {
        title   = "Aurora capacity (ACU)", region = local.dashboard_region, stat = "Average", period = 60
        metrics = [["AWS/RDS", "ServerlessDatabaseCapacity", "DBClusterIdentifier", local.dashboard_aurora]]
      }
    },
    {
      type = "metric", x = 6, y = 12, width = 6, height = 6
      properties = {
        title   = "Aurora CPU (%)", region = local.dashboard_region, stat = "Average", period = 60
        metrics = [["AWS/RDS", "CPUUtilization", "DBClusterIdentifier", local.dashboard_aurora]]
      }
    },
    {
      type = "metric", x = 12, y = 12, width = 6, height = 6
      properties = {
        title   = "Aurora connections", region = local.dashboard_region, stat = "Sum", period = 60
        metrics = [["AWS/RDS", "DatabaseConnections", "DBClusterIdentifier", local.dashboard_aurora]]
      }
    },
    {
      type = "metric", x = 18, y = 12, width = 6, height = 6
      properties = {
        title   = "Reader lag (ms, slowest reader)", region = local.dashboard_region, stat = "Maximum", period = 60
        metrics = [["AWS/RDS", "AuroraReplicaLagMaximum", "DBClusterIdentifier", local.dashboard_aurora]]
      }
    },
    {
      type = "metric", x = 0, y = 18, width = 8, height = 6
      properties = {
        title   = "Audit queue: oldest message (s)", region = local.dashboard_region, stat = "Maximum", period = 60
        metrics = [["AWS/SQS", "ApproximateAgeOfOldestMessage", "QueueName", module.queue["audit"].queue.name]]
      }
    },
    {
      type = "metric", x = 8, y = 18, width = 8, height = 6
      properties = {
        title = "Dead-letter queues", region = local.dashboard_region, stat = "Maximum", period = 60
        metrics = concat(
          [["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", module.queue["audit"].dead_letter.name]],
          [for name, queue in module.document_queue : ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", queue.dead_letter.name]],
          [["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", module.sign_in_queue.dead_letter.name]],
          [["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", aws_sqs_queue.sign_in_events_failed.name]],
          [["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", aws_sqs_queue.schedule_dead_letter.name]],
        )
      }
    },
    {
      type = "metric", x = 16, y = 18, width = 8, height = 6
      properties = {
        title = "Lambda errors", region = local.dashboard_region, stat = "Sum", period = 60
        metrics = [
          ["AWS/Lambda", "Errors", "FunctionName", aws_lambda_function.audit_ingestion.function_name],
          ["...", aws_lambda_function.document_reader.function_name],
          ["...", aws_lambda_function.sign_in_events.function_name],
        ]
      }
    },
    {
      type = "log", x = 0, y = 24, width = 24, height = 6
      properties = {
        title  = "Transaction import runs"
        region = local.dashboard_region
        view   = "table"
        query  = "SOURCE '${aws_cloudwatch_log_group.transaction_import["enabled"].name}' | fields @timestamp, @message | filter @message like /completed .* as|IMPORT ALERT|No bank files/ | sort @timestamp desc | limit 20"
      }
    },
    ], var.enable_lake ? [
    {
      type = "log", x = 0, y = 30, width = 24, height = 6
      properties = {
        title  = "Lake export and agent"
        region = local.dashboard_region
        view   = "table"
        query  = "SOURCE '${aws_cloudwatch_log_group.lake["enabled"].name}' | fields @timestamp, @logStream, @message | filter @message like /(?i)export|error/ | sort @timestamp desc | limit 20"
      }
    },
  ] : [])
}

resource "aws_cloudwatch_dashboard" "main" {
  dashboard_name = local.name
  dashboard_body = jsonencode({ widgets = local.dashboard_widgets })
}

resource "aws_cloudwatch_log_group" "task" {
  for_each          = toset(concat(keys(local.implemented), ["database-tools"]))
  name              = "/ecs/${local.name}/${each.key}"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_cloudwatch_metric_alarm" "dead_letter" {
  for_each            = module.queue
  alarm_name          = "${local.name}-${each.key}-dead-letter"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "ApproximateNumberOfMessagesVisible"
  namespace           = "AWS/SQS"
  period              = 60
  statistic           = "Maximum"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  dimensions = {
    QueueName = each.value.dead_letter.name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "unhealthy" {
  for_each            = local.active
  alarm_name          = "${local.name}-${each.key}-unhealthy"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 3
  metric_name         = "UnHealthyHostCount"
  namespace           = "AWS/ApplicationELB"
  period              = 60
  statistic           = "Maximum"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  dimensions = {
    LoadBalancer = module.internal_alb.arn_suffix, TargetGroup = module.internal_alb.target_groups[each.key].arn_suffix
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

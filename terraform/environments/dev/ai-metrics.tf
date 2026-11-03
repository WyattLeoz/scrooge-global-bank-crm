# AI metrics (DS6). Every Bedrock call in the case service, the document reader and the lake agent writes one
# CloudWatch Embedded Metric Format line to its logs, and CloudWatch Logs turns it into CRM/AI metrics: nothing
# here emits them. Calls by [feature, outcome] and [outcome]; Latency, InputTokens and OutputTokens by
# [feature, model]. Outcomes: ok, timeout, throttled, fallback, blocked. See docs/cloud/operations.md#ai-metrics.

locals {
  ai_metrics_namespace = "CRM/AI"
  ai_outcomes          = ["ok", "timeout", "throttled", "fallback", "blocked"]
  # Calls that got no usable model answer because the call failed, so the feature used its non-AI path (or 503).
  # Blocked answers (the model answered, the code's checks refused it) are a quality signal, not a failure.
  ai_failed_outcomes = ["timeout", "throttled", "fallback"]
}

resource "aws_cloudwatch_dashboard" "ai" {
  dashboard_name = "${local.name}-ai"
  dashboard_body = jsonencode({
    widgets = [
      {
        type   = "metric"
        x      = 0
        y      = 0
        width  = 12
        height = 6
        properties = {
          title   = "Bedrock calls by outcome"
          region  = var.aws_region
          view    = "timeSeries"
          stacked = true
          stat    = "Sum"
          period  = 300
          metrics = [for outcome in local.ai_outcomes : [local.ai_metrics_namespace, "Calls", "outcome", outcome, { label = outcome }]]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 0
        width  = 12
        height = 6
        properties = {
          title  = "Fallback rate (% of calls that failed: timeout, throttled or fallback)"
          region = var.aws_region
          view   = "timeSeries"
          period = 300
          metrics = concat(
            [[{ id = "rate", expression = "100 * (${join(" + ", [for o in local.ai_failed_outcomes : "FILL(${o}, 0)"])}) / (${join(" + ", [for o in local.ai_outcomes : "FILL(${o}, 0)"])})", label = "Fallback rate %" }]],
            [for outcome in local.ai_outcomes : [local.ai_metrics_namespace, "Calls", "outcome", outcome, { id = outcome, stat = "Sum", visible = false }]]
          )
          annotations = { horizontal = [{ label = "Alarm", value = 20 }] }
          yAxis       = { left = { min = 0, max = 100 } }
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 6
        width  = 12
        height = 6
        properties = {
          title  = "Latency p50 and p90 by feature (ms)"
          region = var.aws_region
          view   = "timeSeries"
          period = 300
          metrics = [
            [{ expression = "SEARCH('{${local.ai_metrics_namespace},feature,model} MetricName=\"Latency\"', 'p50', 300)", label = "p50", id = "p50" }],
            [{ expression = "SEARCH('{${local.ai_metrics_namespace},feature,model} MetricName=\"Latency\"', 'p90', 300)", label = "p90", id = "p90" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 12
        y      = 6
        width  = 12
        height = 6
        properties = {
          title  = "Tokens by feature"
          region = var.aws_region
          view   = "timeSeries"
          period = 300
          metrics = [
            [{ expression = "SEARCH('{${local.ai_metrics_namespace},feature,model} MetricName=\"InputTokens\"', 'Sum', 300)", label = "input", id = "input" }],
            [{ expression = "SEARCH('{${local.ai_metrics_namespace},feature,model} MetricName=\"OutputTokens\"', 'Sum', 300)", label = "output", id = "output" }],
          ]
        }
      },
      {
        type   = "metric"
        x      = 0
        y      = 12
        width  = 24
        height = 6
        properties = {
          title   = "Calls by feature and outcome"
          region  = var.aws_region
          view    = "timeSeries"
          stacked = true
          period  = 300
          metrics = [
            [{ expression = "SEARCH('{${local.ai_metrics_namespace},feature,outcome} MetricName=\"Calls\"', 'Sum', 300)", id = "calls" }],
          ]
        }
      },
    ]
  })
}

# Over 20% of Bedrock calls failing for 15 minutes. With no calls there is no data, which is not breaching, so a
# paused environment stays quiet without being switched off.
resource "aws_cloudwatch_metric_alarm" "ai_fallback_rate" {
  alarm_name          = "${local.name}-ai-fallback-rate"
  alarm_description   = "Over 20% of Bedrock calls failed (timeout, throttled or fallback) for 15 minutes, so features are on their non-AI paths. See the ${local.name}-ai dashboard and the services' logs."
  comparison_operator = "GreaterThanThreshold"
  threshold           = 20
  evaluation_periods  = 3
  datapoints_to_alarm = 3
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]

  metric_query {
    id          = "rate"
    label       = "Fallback rate %"
    expression  = "100 * (${join(" + ", [for o in local.ai_failed_outcomes : "FILL(${o}, 0)"])}) / (${join(" + ", [for o in local.ai_outcomes : "FILL(${o}, 0)"])})"
    return_data = true
  }

  dynamic "metric_query" {
    for_each = toset(local.ai_outcomes)
    content {
      id = metric_query.value
      metric {
        namespace   = local.ai_metrics_namespace
        metric_name = "Calls"
        dimensions  = { outcome = metric_query.value }
        period      = 300
        stat        = "Sum"
      }
    }
  }
}

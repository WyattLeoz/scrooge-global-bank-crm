resource "aws_cloudwatch_event_bus" "main" {
  name = "${local.name}-events"
}

resource "aws_sns_topic" "alarms" {
  name = "${local.name}-alarms"
}

output "queue" {
  description = "Queue identifiers."
  value       = { arn = aws_sqs_queue.main.arn, url = aws_sqs_queue.main.url, name = aws_sqs_queue.main.name }
}


output "dead_letter" {
  description = "DLQ identifiers."
  value       = { arn = aws_sqs_queue.dead_letter.arn, url = aws_sqs_queue.dead_letter.url, name = aws_sqs_queue.dead_letter.name }
}

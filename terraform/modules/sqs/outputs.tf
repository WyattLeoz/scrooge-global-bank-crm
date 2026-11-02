output "queue" {
  description = "Queue identifiers."
  value       = { arn = aws_sqs_queue.main.arn, url = aws_sqs_queue.main.url, name = aws_sqs_queue.main.name }
}

output "visibility_timeout_seconds" {
  description = "Configured message visibility timeout."
  value       = aws_sqs_queue.main.visibility_timeout_seconds
}


output "dead_letter" {
  description = "DLQ identifiers."
  value       = { arn = aws_sqs_queue.dead_letter.arn, url = aws_sqs_queue.dead_letter.url, name = aws_sqs_queue.dead_letter.name }
}

output "kms_key_arn" {
  description = "Customer-managed key of the queue and its dead-letter queue, or null for SQS-managed encryption."
  value       = local.queue_encryption.kms_master_key_id
}

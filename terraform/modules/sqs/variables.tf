variable "name" {
  description = "Queue name without the DLQ suffix."
  type        = string
}

variable "manage_main_policy" {
  description = "Whether this module owns the main queue policy; disable when the root supplies a combined policy."
  type        = bool
  default     = true
}

variable "kms_key_arn" {
  description = "Optional customer-managed KMS key ARN for the queue and its dead-letter queue."
  type        = string
  default     = null
}

variable "eventbridge_rule_arns" {
  description = "EventBridge rule ARNs allowed to send messages to the main queue."
  type        = set(string)
  default     = []
}

variable "source_account_id" {
  description = "AWS account ID required when EventBridge rules may send to the queue."
  type        = string
  default     = null

  validation {
    condition     = length(var.eventbridge_rule_arns) == 0 || var.source_account_id != null
    error_message = "source_account_id is required when eventbridge_rule_arns is not empty."
  }
}

variable "visibility_timeout_seconds" {
  description = "Seconds a received message remains hidden while a consumer processes it."
  type        = number
  default     = 300

  validation {
    condition     = var.visibility_timeout_seconds >= 0 && var.visibility_timeout_seconds <= 43200
    error_message = "visibility_timeout_seconds must be between 0 and 43200."
  }
}

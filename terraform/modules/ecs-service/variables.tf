variable "name_prefix" {
  description = "Name prefix."
  type        = string
}

variable "service_name" {
  description = "Service name."
  type        = string
}

variable "task_policy_json" {
  description = "Task policy json."
  type        = string
}

variable "trust_policy_json" {
  description = "Trust policy json."
  type        = string
}

variable "execution_role_arn" {
  description = "Execution role arn."
  type        = string
}

variable "namespace_id" {
  description = "Namespace id."
  type        = string
}

variable "cluster" {
  description = "Cluster."
  type        = object({ id = string, name = string })
}

variable "subnet_ids" {
  description = "Subnet ids."
  type        = list(string)
}

variable "security_group_ids" {
  description = "Security group ids."
  type        = list(string)
}

variable "target_group_arn" {
  description = "HTTP:8080 target group ARN."
  type        = string
}

variable "tls_target_group_arn" {
  description = "HTTPS:8443 target group ARN."
  type        = string
}

variable "target_protocol" {
  description = "http registers tasks with the HTTP group only; attach and https register them with both. Attach only once the running task definition maps 8443."
  type        = string
  validation {
    condition     = contains(["http", "attach", "https"], var.target_protocol)
    error_message = "target_protocol must be http, attach or https."
  }
}

variable "start_services" {
  description = "Start services."
  type        = bool
}

variable "image" {
  description = "Image."
  type        = string
}

variable "environment" {
  description = "Environment."
  type        = map(string)
}

variable "secrets" {
  description = "Secrets."
  type        = list(object({ name = string, valueFrom = string }))
}

variable "log_group_name" {
  description = "Log group name."
  type        = string
}

variable "aws_region" {
  description = "Aws region."
  type        = string
}

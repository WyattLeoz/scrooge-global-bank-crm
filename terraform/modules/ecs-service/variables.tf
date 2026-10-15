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
  description = "Target group arn."
  type        = string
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

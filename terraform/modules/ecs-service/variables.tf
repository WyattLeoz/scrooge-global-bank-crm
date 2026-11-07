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
  description = "HTTPS:8443 target group ARN the service registers its tasks with."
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

variable "request_count_resource_label" {
  description = "ALB metric label <load balancer ARN suffix>/<target group ARN suffix> of the target group that receives this service's traffic, for request-count scaling."
  type        = string
}

variable "requests_per_target" {
  description = "Load balancer requests per task per minute that request-count scaling keeps each task near."
  type        = number
  default     = 600
}

variable "cpu" {
  description = "Fargate task CPU units (512 is half a vCPU)."
  type        = number
  default     = 512
}

variable "memory" {
  description = "Fargate task memory in MiB; must be a size Fargate allows for var.cpu."
  type        = number
  default     = 1024
}

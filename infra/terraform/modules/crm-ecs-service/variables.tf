variable "name" {
  description = "Service name, e.g. account-management. Also names the task family, log group and load balancer."
  type        = string
}

variable "legal_entity" {
  description = "Legal entity this deployment serves; each entity is deployed separately."
  type        = string
}

variable "region" {
  type = string
}

variable "ecs_cluster_name" {
  type = string
}

variable "vpc_id" {
  type = string
}

variable "subnet_ids" {
  description = "Private subnets for the tasks."
  type        = list(string)
}

variable "app_security_group_id" {
  description = "Security group attached to the tasks."
  type        = string
}

variable "task_execution_role_arn" {
  type = string
}

variable "task_role_arn" {
  type = string
}

variable "image" {
  type = string
}

variable "container_name" {
  type = string
}

variable "container_port" {
  type    = number
  default = 8080
}

variable "cpu" {
  type    = number
  default = 512
}

variable "memory" {
  type    = number
  default = 1024
}

variable "environment" {
  description = "Plain environment variables. Never put secrets here."
  type        = map(string)
  default     = {}
}

variable "secrets" {
  description = "Environment variable name to Secrets Manager or SSM ARN (or ARN:json-key::)."
  type        = map(string)
  default     = {}
}

variable "health_check_path" {
  type    = string
  default = "/actuator/health/readiness"
}

variable "desired_count" {
  type    = number
  default = 2
}

variable "autoscaling" {
  description = "CPU target-tracking bounds, or null for a fixed desired_count (e.g. a worker)."
  type = object({
    min_capacity = number
    max_capacity = number
    cpu_target   = number
  })
  default = {
    min_capacity = 2
    max_capacity = 10
    cpu_target   = 60
  }
}

variable "load_balancer" {
  description = <<-EOT
    Internal HTTPS load balancer for this service, or null for a worker that serves no traffic.
    dns_name must be covered by certificate_arn; it is published in private_zone_id so callers'
    TLS hostname checks pass (the load balancer's own AWS DNS name never matches a certificate).
  EOT
  type = object({
    subnet_ids                        = list(string)
    certificate_arn                   = string
    allowed_caller_security_group_ids = list(string)
    private_zone_id                   = string
    dns_name                          = string
  })
  default = null
}

variable "log_retention_days" {
  type    = number
  default = 30
}

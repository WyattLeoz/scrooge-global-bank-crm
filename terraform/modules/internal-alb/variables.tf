variable "name" {
  description = "Resource name prefix."
  type        = string
}

variable "vpc_id" {
  description = "VPC identifier."
  type        = string
}

variable "subnet_ids" {
  description = "Private application subnet identifiers."
  type        = list(string)
}

variable "application_security_group_id" {
  description = "Application security group identifier."
  type        = string
}

variable "services" {
  description = "Enabled service keys."
  type        = set(string)
}

variable "routes" {
  description = "Routing configuration by service."
  type        = map(object({ priority = number, paths = list(string) }))
}

variable "additional_routes" {
  description = "Additional listener rules keyed by stable route name, forwarding to enabled services."
  type        = map(object({ service = string, priority = number, paths = list(string) }))
  default     = {}
}


variable "target_protocol" {
  description = "Where the listener rules send traffic: http (the HTTP:8080 groups), attach (still HTTP, while services also register with the HTTPS groups) or https (the HTTPS:8443 groups)."
  type        = string
  default     = "https"
  validation {
    condition     = contains(["http", "attach", "https"], var.target_protocol)
    error_message = "target_protocol must be http, attach or https."
  }
}

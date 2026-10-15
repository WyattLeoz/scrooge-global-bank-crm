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

variable "enable_document_service" {
  description = "Enable document service routes."
  type        = bool
}

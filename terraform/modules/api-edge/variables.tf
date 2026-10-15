variable "name" {
  description = "Resource name prefix."
  type        = string
}

variable "alb_origin" {
  description = "Listener-ready private origin."
  type        = object({ arn = string, dns_name = string })
}

variable "frontend_bucket" {
  description = "Frontend bucket metadata."
  type        = object({ id = string, arn = string, bucket_regional_domain_name = string })
}

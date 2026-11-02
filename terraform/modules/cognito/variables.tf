variable "name" {
  description = "Resource prefix."
  type        = string
}


variable "account_id" {
  description = "AWS account ID used in the pool domain."
  type        = string
}


variable "machine_scopes" {
  description = "Scopes assigned to each machine identity."
  type        = map(list(string))
}


variable "human_scopes" {
  description = "API scopes added to staff access tokens by the pre token generation trigger."
  type        = list(string)
}


variable "website_url" {
  description = "Where staff sign in; included in invitation emails."
  type        = string
}


variable "kms_key_arn" {
  description = "Customer-managed KMS key for the user-activity log group; its key policy must allow CloudWatch Logs."
  type        = string
}

terraform {
  backend "s3" {
    bucket       = "scrooge-crm-g1-t6-terraform-state"
    key          = "environments/dev/terraform.tfstate"
    region       = "ap-southeast-1"
    encrypt      = true
    use_lockfile = true
  }
}

terraform {

  required_version = ">= 1.14, < 2.0"

  required_providers {

    aws = {

      source  = "hashicorp/aws"
      version = "~> 6.0"
    }

    archive = {

      source  = "hashicorp/archive"
      version = "~> 2.7"
    }

    tls = {

      source  = "hashicorp/tls"
      version = "~> 4.1"
    }

  }

}

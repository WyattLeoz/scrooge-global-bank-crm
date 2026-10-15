mock_provider "aws" {}

run "stable_cidrs_and_zonal_egress" {
  command = plan
  module {
    source = "../../modules/network"
  }
  variables {
    availability_zones = ["ap-southeast-1b", "ap-southeast-1a"]
    name_prefix        = "network-test"
  }
  assert {
    condition     = aws_subnet.public["ap-southeast-1a"].cidr_block == "10.0.0.0/24" && aws_subnet.application["ap-southeast-1b"].cidr_block == "10.0.11.0/24" && aws_subnet.data["ap-southeast-1a"].cidr_block == "10.0.20.0/24"
    error_message = "AZ list order must not change subnet CIDRs."
  }
  assert {
    condition     = length(aws_nat_gateway.main) == 2 && length(aws_route_table.application) == 2 && length(aws_route.nat) == 2
    error_message = "Both AZs require independent NAT gateways and application routes."
  }
}

run "reject_duplicate_zones" {
  command = plan
  module {
    source = "../../modules/network"
  }
  variables {
    availability_zones = ["ap-southeast-1a", "ap-southeast-1a"]
    name_prefix        = "network-test"
  }
  expect_failures = [var.availability_zones]
}

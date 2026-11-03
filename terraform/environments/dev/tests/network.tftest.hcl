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

run "nat_can_be_switched_off" {
  command = plan
  module {
    source = "../../modules/network"
  }
  variables {
    availability_zones = ["ap-southeast-1a", "ap-southeast-1b"]
    name_prefix        = "network-test"
    nat_enabled        = false
  }
  assert {
    condition     = length(aws_nat_gateway.main) == 0 && length(aws_eip.nat) == 0 && length(aws_route.nat) == 0 && length(aws_subnet.application) == 2
    error_message = "Without NAT the subnets stay; only the NAT gateways, addresses and routes go."
  }
}

run "bedrock_through_privatelink_in_both_app_subnets" {
  command = apply
  module {
    source = "../../modules/network"
  }
  variables {
    availability_zones                = ["ap-southeast-1a", "ap-southeast-1b"]
    name_prefix                       = "network-test"
    interface_endpoints               = ["bedrock-runtime"]
    endpoint_client_security_group_id = "sg-application"
  }
  assert {
    condition = (aws_vpc_endpoint.interface["bedrock-runtime"].vpc_endpoint_type == "Interface"
      && aws_vpc_endpoint.interface["bedrock-runtime"].private_dns_enabled
      && endswith(aws_vpc_endpoint.interface["bedrock-runtime"].service_name, ".bedrock-runtime")
      && aws_vpc_endpoint.interface["bedrock-runtime"].subnet_ids == toset([for subnet in aws_subnet.application : subnet.id])
    && aws_vpc_endpoint.interface["bedrock-runtime"].security_group_ids == toset([aws_security_group.endpoints[0].id]))
    error_message = "The Bedrock endpoint sits in both application subnets with private DNS on, behind its own security group."
  }
  assert {
    condition = (length(aws_vpc_security_group_ingress_rule.endpoints) == 1
      && aws_vpc_security_group_ingress_rule.endpoints[0].referenced_security_group_id == "sg-application"
      && aws_vpc_security_group_ingress_rule.endpoints[0].from_port == 443 && aws_vpc_security_group_ingress_rule.endpoints[0].to_port == 443
    && aws_vpc_security_group_ingress_rule.endpoints[0].ip_protocol == "tcp")
    error_message = "Only the application tasks reach the endpoints, on 443 only."
  }
}

run "endpoints_need_a_client_security_group" {
  command = plan
  module {
    source = "../../modules/network"
  }
  variables {
    availability_zones  = ["ap-southeast-1a", "ap-southeast-1b"]
    name_prefix         = "network-test"
    interface_endpoints = ["bedrock-runtime"]
  }
  expect_failures = [var.endpoint_client_security_group_id]
}

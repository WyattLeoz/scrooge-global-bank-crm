mock_provider "aws" {
  mock_resource "aws_lb" {
    defaults = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:loadbalancer/app/test/1234567890123456" }
  }
  mock_resource "aws_lb_listener" {
    defaults = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:listener/app/test/1234567890123456/1234567890123456" }
  }
  mock_resource "aws_lb_target_group" {
    defaults = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/test/1234567890123456" }
  }
}

variables {
  name                          = "crm-routing-test"
  vpc_id                        = "vpc-12345678"
  subnet_ids                    = ["subnet-12345678", "subnet-87654321"]
  application_security_group_id = "sg-12345678"
  services                      = ["user-management", "client-management"]
  routes = {
    user-management   = { priority = 20, paths = ["/api/v1/users", "/api/v1/users/*"] }
    client-management = { priority = 30, paths = ["/api/v1/clients", "/api/v1/clients/*"] }
  }
}

run "client_routes" {
  command = apply
  module {
    source = "../../modules/internal-alb"
  }
  variables {
    additional_routes = { client-accounts = { service = "client-management", priority = 31, paths = ["/api/v1/accounts", "/api/v1/accounts/*"] }, client-transactions = { service = "client-management", priority = 32, paths = ["/api/v1/transactions", "/api/v1/transactions/*"] } }
  }
  assert {
    condition = alltrue([
      for key, expected in {
        client-accounts     = { priority = 31, paths = ["/api/v1/accounts", "/api/v1/accounts/*"] }
        client-transactions = { priority = 32, paths = ["/api/v1/transactions", "/api/v1/transactions/*"] }
      } : aws_lb_listener_rule.additional[key].priority == expected.priority &&
      toset(one(one(aws_lb_listener_rule.additional[key].condition).path_pattern).values) == toset(expected.paths)
    ])
    error_message = "Account and transaction rules must expose exact and nested paths at priorities 31 and 32."
  }
  assert {
    condition = length(aws_lb_listener_rule.additional) == 2 && alltrue([
      for rule in aws_lb_listener_rule.additional : one(rule.action).target_group_arn == aws_lb_target_group.service["client-management"].arn
    ])
    error_message = "Both additional rules must forward to the existing Client Management target group."
  }
  assert {
    condition     = aws_lb_listener_rule.service["client-management"].priority == 30 && toset(one(one(aws_lb_listener_rule.service["client-management"].condition).path_pattern).values) == toset(["/api/v1/clients", "/api/v1/clients/*"]) && aws_lb_listener_rule.current_user.priority == 21
    error_message = "Existing client and current-user routing must remain unchanged."
  }
}

run "disabled_client" {
  command = plan
  module {
    source = "../../modules/internal-alb"
  }
  variables {
    services          = ["user-management"]
    additional_routes = { client-accounts = { service = "client-management", priority = 31, paths = ["/api/v1/accounts", "/api/v1/accounts/*"] }, client-transactions = { service = "client-management", priority = 32, paths = ["/api/v1/transactions", "/api/v1/transactions/*"] } }
  }
  assert {
    condition     = length(aws_lb_listener_rule.additional) == 0
    error_message = "Disabled services must not receive additional listener rules."
  }
}



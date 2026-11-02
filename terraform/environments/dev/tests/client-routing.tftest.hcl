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
  override_resource {
    target = aws_lb_target_group.service_tls
    values = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1234567890123456" }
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
      for rule in aws_lb_listener_rule.additional : {
        for group in one(one(rule.action).forward).target_group : group.arn => group.weight
        } == {
        (aws_lb_target_group.service["client-management"].arn) = 0, (aws_lb_target_group.service_tls["client-management"].arn) = 1
      }
    ])
    error_message = "Both additional rules must forward to the existing Client Management target groups, with traffic on HTTPS."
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



run "tls_target_groups_are_https_on_8443" {
  command = apply
  module {
    source = "../../modules/internal-alb"
  }
  override_resource {
    target = aws_lb_target_group.service_tls
    values = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1234567890123456" }
  }
  assert {
    condition = alltrue([for name in ["user-management", "client-management"] : alltrue([
      aws_lb_target_group.service_tls[name].protocol == "HTTPS", aws_lb_target_group.service_tls[name].port == 8443,
      aws_lb_target_group.service_tls[name].target_type == "ip", aws_lb_target_group.service_tls[name].name_prefix == "crmt-",
      one(aws_lb_target_group.service_tls[name].health_check).protocol == "HTTPS",
      one(aws_lb_target_group.service_tls[name].health_check).path == "/actuator/health/readiness",
      one(aws_lb_target_group.service_tls[name].health_check).matcher == "200",
    ])])
    error_message = "Each service has an HTTPS:8443 IP target group with HTTPS readiness health checks."
  }
  assert {
    condition = alltrue([for name in ["user-management", "client-management"] : alltrue([
      aws_lb_target_group.service[name].protocol == "HTTP", aws_lb_target_group.service[name].port == 8080,
      one(aws_lb_target_group.service[name].health_check).path == "/actuator/health/readiness",
    ])])
    error_message = "The HTTP:8080 target groups stay until a later change retires them."
  }
  assert {
    condition = (aws_vpc_security_group_egress_rule.ingress_tls.from_port == 8443 && aws_vpc_security_group_egress_rule.ingress_tls.to_port == 8443
      && aws_vpc_security_group_egress_rule.ingress_tls.referenced_security_group_id == var.application_security_group_id
      && aws_vpc_security_group_egress_rule.ingress.from_port == 8080
    && aws_vpc_security_group_egress_rule.ingress_tls.security_group_id == aws_security_group.ingress.id)
    error_message = "The ALB may reach the application group on 8443 as well as 8080."
  }
  assert {
    condition = alltrue([for rule in concat(values(aws_lb_listener_rule.service), [aws_lb_listener_rule.current_user]) : {
      for group in one(one(rule.action).forward).target_group : group.weight => group.arn
    }[1] == "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1234567890123456"])
    error_message = "In https mode every rule sends its traffic to the HTTPS group."
  }
  assert {
    condition     = output.target_groups["client-management"].arn == aws_lb_target_group.service_tls["client-management"].arn && output.target_weights == { http = 0, https = 1 }
    error_message = "The active target groups (for alarms) follow the mode."
  }
}

run "health_checks_make_new_tasks_healthy_in_about_20_seconds" {
  command = plan
  module {
    source = "../../modules/internal-alb"
  }
  assert {
    condition = alltrue([for group in concat(values(aws_lb_target_group.service), values(aws_lb_target_group.service_tls)) : alltrue([
      one(group.health_check).interval == 10, one(group.health_check).timeout == 5,
      one(group.health_check).healthy_threshold == 2, one(group.health_check).unhealthy_threshold == 3,
    ])])
    error_message = "Both target groups of every service check every 10 s with a 5 s timeout, healthy after 2 passes and unhealthy after 3 failures."
  }
}

run "http_and_attach_keep_traffic_on_http" {
  command = apply
  module {
    source = "../../modules/internal-alb"
  }
  variables {
    target_protocol = "attach"
  }
  override_resource {
    target = aws_lb_target_group.service_tls
    values = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1234567890123456" }
  }
  assert {
    condition = alltrue([for rule in concat(values(aws_lb_listener_rule.service), [aws_lb_listener_rule.current_user]) : {
      for group in one(one(rule.action).forward).target_group : group.weight => group.arn
      } == {
      1 = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/test/1234567890123456"
      0 = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1234567890123456"
    }])
    error_message = "While services attach, rules keep traffic on HTTP and the HTTPS group stays associated at weight 0."
  }
  assert {
    condition     = output.target_groups["user-management"].arn == aws_lb_target_group.service["user-management"].arn
    error_message = "The active target groups are the HTTP ones until the switch."
  }
}

run "http_mode_keeps_traffic_on_http" {
  command = plan
  module {
    source = "../../modules/internal-alb"
  }
  variables {
    target_protocol = "http"
  }
  assert {
    condition     = output.target_weights == { http = 1, https = 0 }
    error_message = "Before services listen on 8443, rules send everything to HTTP."
  }
}

run "reject_an_unknown_target_protocol" {
  command = plan
  module {
    source = "../../modules/internal-alb"
  }
  variables {
    target_protocol = "tls"
  }
  expect_failures = [var.target_protocol]
}

# api-edge

CloudFront distribution and VPC origin, frontend origin access control and bucket policy, SPA routing function and CloudFront WAF (AWS IP reputation, common, known bad inputs and SQL injection rule groups, with the body-inspecting SQL injection rules only counting so uploads pass, a per-IP rate limit, and, with `enable_waf_logging`, blocked or counted requests logged to `aws-waf-logs-<name>` in us-east-1 with the Authorization and Cookie headers redacted). The root passes frontend bucket metadata, a listener-ready ALB origin and providers aws and aws.edge. Bucket creation and lifecycle stay at the root.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).

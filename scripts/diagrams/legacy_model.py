"""The team's original diagram (source/original.drawio), re-entered in the generator's model.

It exists for two checks only and is never published as a current view:
- rendered by the generator, it shows the generator reproduces the original's look (icons, colours,
  frames, legend, badges) from its own style table;
- run through the Terraform-reference check, it fails, because the original predates today's system
  (Route 53, ACM, Textract, the notifier Lambda, Meeting Copilot, the hourly import Lambda...). The
  test suite asserts that failure, which shows the check catches a diagram that has drifted.

Each reference is what the original implies Terraform would declare; positions are the original's.
"""
from __future__ import annotations

from diagram import Badge, Edge, Group, Model, Node, Text

DEV = "environments/dev"


def _node(id, label, icon, x, y, parent, size=44, at="bottom", tf=(), external=None, font=11):
    return Node(id=id, label=label, icon=icon, x=x, y=y, w=size, h=size, parent=parent, label_at=at,
                tf=tuple(tf), external=external, font_size=font)


def build() -> Model:
    g = Group
    items = [
        Text(id="title", label="<b>Scrooge Global Bank CRM — AWS Architecture</b> (original, for comparison)",
             x=0, y=0, w=1200, h=44, font_size=30),
        g(id="cicd", label="CI/CD", kind="panel", x=900, y=0, w=590, h=116, external="GitHub"),
        _node("repo", "GitHub repo", "github", 930, 62, "cicd", at="top", external="GitHub"),
        _node("actions", "GitHub Actions", "github_actions", 1050, 62, "cicd", at="top", tf=["file:.github/workflows/ci.yml"]),
        Text(id="semgrep", label="Semgrep<br>SAST", x=1162, y=62, w=60, h=30, align="center"),
        _node("trivy", "Trivy<br>image + secret scan", "trivy", 1290, 62, "cicd", at="top", tf=["file:.github/workflows/ci.yml"]),
        _node("tf_cfn", "Terraform +<br>CloudFormation", "terraform", 1410, 62, "cicd", at="top",
              tf=["file:cloudformation/template.yaml"]),
        _node("agents", "Agents", "users", 20, 175, None, font=12, external="people"),
        _node("admins", "Admins", "user", 20, 290, None, font=12, external="people"),
        _node("browser", "CRM web app", "client", 130, 222, None, size=48, at="top", font=12, external="browser"),
        g(id="cloud", label="AWS Cloud", kind="aws_cloud", x=220, y=135, w=1640, h=1190, external="frame"),
        _node("route53", "Route 53", "route_53", 330, 222, "cloud", size=48, tf=[f"{DEV}/aws_route53_zone.main"]),
        _node("cloudfront", "CloudFront", "cloudfront", 470, 222, "cloud", size=48, at="right",
              tf=["modules/api-edge/aws_cloudfront_distribution.main"]),
        _node("waf", "AWS WAF", "waf", 472, 145, "cloud", at="right", tf=["modules/api-edge/aws_wafv2_web_acl.main"]),
        g(id="region", label="Region ap-southeast-1 (Singapore)", kind="region", x=240, y=295, w=1600, h=1015, external="frame"),
        _node("cognito", "Amazon Cognito", "cognito", 330, 340, "region", at="right", tf=["modules/cognito/aws_cognito_user_pool.main"]),
        _node("s3_app", "S3 · React app", "s3", 472, 340, "region", at="right", tf=[f"{DEV}/aws_s3_bucket.private"]),
        _node("ecr", "Amazon ECR", "ecr", 1290, 340, "region", tf=["foundation/aws_ecr_repository.service"]),
        _node("state", "S3 · Terraform state", "s3", 1410, 340, "region", tf=["bootstrap/aws_s3_bucket.terraform_state"]),
        g(id="vpc", label="VPC 10.0.0.0/16", kind="vpc", x=260, y=410, w=1055, h=692, tf=["modules/network/aws_vpc.main"]),
        g(id="az_a", label="Availability Zone A (ap-southeast-1a)", kind="az", parent="vpc", x=275, y=437, w=505, h=653, external="frame"),
        g(id="az_b", label="Availability Zone B (ap-southeast-1b)", kind="az", parent="vpc", x=795, y=437, w=505, h=653, external="frame"),
        g(id="pub_a", label="Public subnet 10.0.0.0/24", kind="public_subnet", parent="az_a", x=285, y=462, w=485, h=70, tf=["modules/network/aws_subnet.public"]),
        g(id="app_a", label="Private app subnet 10.0.10.0/24", kind="private_subnet", parent="az_a", x=285, y=542, w=485, h=363, tf=["modules/network/aws_subnet.application"]),
        g(id="data_a", label="Private data subnet 10.0.20.0/24", kind="private_subnet", parent="az_a", x=285, y=915, w=485, h=165, tf=["modules/network/aws_subnet.data"]),
        g(id="pub_b", label="Public subnet 10.0.1.0/24", kind="public_subnet", parent="az_b", x=805, y=462, w=485, h=70, tf=["modules/network/aws_subnet.public"]),
        g(id="app_b", label="Private app subnet 10.0.11.0/24", kind="private_subnet", parent="az_b", x=805, y=542, w=485, h=363, tf=["modules/network/aws_subnet.application"]),
        g(id="data_b", label="Private data subnet 10.0.21.0/24", kind="private_subnet", parent="az_b", x=805, y=915, w=485, h=165, tf=["modules/network/aws_subnet.data"]),
        _node("nat_a", "NAT Gateway", "nat", 305, 482, "pub_a", at="right", tf=["modules/network/aws_nat_gateway.main"]),
        _node("nat_b", "NAT Gateway", "nat", 1108, 482, "pub_b", at="left", tf=["modules/network/aws_nat_gateway.main"]),
        _node("igw", "Internet<br>Gateway", "igw", 1291, 480, "vpc", size=48, tf=["modules/network/aws_internet_gateway.main"]),
        _node("alb", "<b>Shared internal ALB</b>", "alb", 763, 540, "vpc", size=48, at="left", tf=["modules/internal-alb/aws_lb.main"]),
        g(id="ecs", label="Amazon ECS cluster on AWS Fargate", kind="ecs_cluster", parent="vpc", x=290, y=600, w=995, h=295, tf=[f"{DEV}/aws_ecs_cluster.main"]),
        _node("cloudmap", "AWS Cloud Map", "cloud_map", 600, 604, "ecs", size=28, at="right", tf=[f"{DEV}/aws_service_discovery_private_dns_namespace.main"]),
        _node("endpoint", "VPC endpoint<br>(PrivateLink)", "endpoint", 1291, 856, "vpc", size=48, tf=[f"{DEV}/aws_vpc_endpoint.bedrock"]),
        _node("valkey", "<b>ElastiCache (Valkey)</b><br>primary", "elasticache", 715, 945, "data_a", size=46, at="left", tf=["modules/valkey/aws_elasticache_replication_group.main"]),
        _node("aurora", "<b>Aurora PostgreSQL · writer</b>", "aurora", 712, 1015, "data_a", size=52, at="top", tf=["modules/aurora/aws_rds_cluster_instance.writer"]),
        _node("valkey_r", "<b>ElastiCache (Valkey) · replica</b>", "elasticache", 867, 945, "data_b", size=46, at="right", tf=["modules/valkey/aws_elasticache_replication_group.main"]),
        _node("reader", "<b>Aurora · reader</b>", "aurora", 864, 1015, "data_b", size=52, at="top", tf=["modules/aurora/aws_rds_cluster_instance.reader"]),
        _node("bedrock", "Amazon Bedrock", "bedrock", 1380, 852, "region", size=56, at="right", font=12, external="AWS managed service"),
        g(id="step9", label="Step 9 · Document verification", kind="documents", parent="region", x=1335, y=598, w=500, h=132, external="frame"),
        _node("verify_q", "Verification<br>queue (SQS)", "sqs", 1365, 664, "step9", at="top", tf=[f"{DEV}/module.verification_queue"]),
        _node("sns_t", "Amazon SNS", "sns", 1490, 664, "step9", at="top", tf=[f"{DEV}/aws_sns_topic.textract"]),
        _node("textract", "Amazon Textract", "textract", 1615, 664, "step9", at="top", tf=[f"{DEV}/aws_iam_role_policy.textract"]),
        _node("s3_docs", "Private S3 documents", "s3", 1740, 664, "step9", at="top", tf=[f"{DEV}/aws_s3_bucket.documents"]),
        g(id="sched", label="Scheduled jobs · step 10", kind="scheduled", parent="region", x=275, y=1120, w=890, h=172, external="frame"),
        _node("scheduler", "EventBridge Scheduler<br>cron / rate rules", "scheduler", 870, 1160, "sched", at="right", tf=[f"{DEV}/aws_scheduler_schedule.transaction_import"]),
        _node("l10a", "10a", "lambda", 301, 1165, "sched", size=34, at="right", tf=[f"{DEV}/aws_lambda_function.relationship_review"]),
        _node("l10b", "10b", "lambda", 365, 1165, "sched", size=34, at="right", tf=[f"{DEV}/aws_lambda_function.campaign_scoring"]),
        _node("l10c", "10c", "lambda", 428, 1165, "sched", size=34, at="right", tf=[f"{DEV}/aws_lambda_function.copilot_cleanup"]),
        _node("l10d", "10d", "lambda", 721, 1165, "sched", size=34, at="right", tf=[f"{DEV}/aws_lambda_function.transaction_import"]),
        g(id="events", label="Event-driven: client emails &amp; audit trail", kind="event", parent="region", x=1180, y=1120, w=500, h=172, external="frame"),
        _node("bus", "EventBridge bus<br>crm-events", "eventbridge", 1228, 1181, "events", tf=[f"{DEV}/aws_cloudwatch_event_bus.main"]),
        _node("audit_q", "Audit queue<br>SQS", "sqs", 1335, 1150, "events", size=36, font=10, tf=[f"{DEV}/module.queue"]),
        _node("audit_l", "<b>Audit Lambda</b>", "lambda", 1445, 1150, "events", size=36, font=10, tf=[f"{DEV}/aws_lambda_function.audit_ingestion"]),
        _node("dynamo", "DynamoDB", "dynamodb", 1555, 1150, "events", size=36, font=10, tf=[f"{DEV}/aws_dynamodb_table.audit"]),
        _node("notif_q", "Notification queue<br>SQS", "sqs", 1335, 1220, "events", size=36, font=10, tf=[f"{DEV}/module.queue"]),
        _node("notifier", "<b>Client Notifier</b> (Lambda)", "lambda", 1445, 1220, "events", size=36, font=10, tf=[f"{DEV}/aws_lambda_function.client_notifier"]),
        _node("ses", "Amazon SES", "ses", 1555, 1220, "events", size=36, font=10, at="right", tf=["foundation/aws_sesv2_email_identity.sender"]),
        g(id="google", label="Connected staff accounts", kind="external", x=1880, y=399, w=210, h=210, external="Google"),
        _node("gmail", "Gmail", "gmail", 1900, 439, "google", size=36, at="right", font=12, external="Google"),
        _node("calendar", "Google Calendar", "google_calendar", 1900, 494, "google", size=36, at="right", font=12, external="Google"),
        _node("zoom", "Zoom", "zoom", 1900, 549, "google", size=36, at="right", font=12, external="Zoom"),
        _node("core", "Core Banking Simulator", "corporate", 716, 1345, None, at="right", font=12, external="simulated bank"),
        _node("clients", "Bank clients (email)", "users", 1551, 1345, None, at="right", font=12, external="people"),
        g(id="security", label="Security", kind="panel", x=240, y=1430, w=820, h=170, external="frame"),
        _node("acm", "<b>ACM</b>", "acm", 660, 1480, "security", size=36, at="right", font=10, tf=[f"{DEV}/aws_acm_certificate.main"]),
        _node("guardduty", "<b>GuardDuty</b>", "guardduty", 860, 1480, "security", size=36, at="right", font=10, tf=["security/aws_guardduty_detector.main"]),
        g(id="monitoring", label="Monitoring, logging &amp; alerting", kind="panel", x=1080, y=1430, w=700, h=170, external="frame"),
        _node("cloudwatch", "CloudWatch<br>metrics · logs · alarms", "cloudwatch", 1189, 1485, "monitoring", size=42, tf=[f"{DEV}/aws_cloudwatch_metric_alarm.dead_letter"]),
        _node("cloudtrail", "CloudTrail", "cloudtrail", 1409, 1485, "monitoring", size=42, tf=["security/aws_cloudtrail.main"]),
        _node("sns", "SNS", "sns", 1629, 1485, "monitoring", size=42, tf=[f"{DEV}/aws_sns_topic.alarms"]),
    ]
    services = [("eo", "<b>Engagement &amp; Outreach</b><br>incl. outreach scoring", 346, 662, "top"),
                ("cm", "<b>Client Management</b>", 496, 662, "top"), ("case", "<b>Client Request</b><br><b>&amp; Case Mgmt</b>", 646, 662, "top"),
                ("um", "<b>User Management</b>", 346, 785, "bottom"), ("copilot", "<b>Meeting Copilot</b><br>chatbot + MCP connectors", 496, 785, "bottom"),
                ("docver", "<b>Document</b><br><b>Verification</b>", 646, 785, "bottom")]
    references = {"copilot": f"{DEV}/aws_ecs_service.meeting_copilot", "docver": f"{DEV}/aws_ecs_service.document_verification"}
    for suffix, offset in (("", 0), ("_b", 520)):
        for id, label, x, y, at in services:
            items.append(_node(id + suffix, label, "fargate", x + offset, y, "ecs", size=48, at=at,
                               tf=[references.get(id, "modules/ecs-service/aws_ecs_service.main")]))
    for number, x, y in (("1", 312, 206), ("2", 452, 206), ("3", 300, 324), ("4", 797, 505), ("5", 748, 902),
                         ("6", 538, 1050), ("7", 773, 1058), ("8", 1442, 908), ("9", 1321, 584), ("10", 975, 1110),
                         ("11", 1645, 1186), ("12", 1645, 1148), ("13", 910, 8), ("14", 1090, 1440)):
        items.append(Badge(id=f"badge{number}", label=number, x=x, y=y))
    edges = [
        Edge("e_agents", "agents", "browser"), Edge("e_admins", "admins", "browser"),
        Edge("e_r53", "browser", "route53"), Edge("e_cf", "route53", "cloudfront"),
        Edge("e_waf", "waf", "cloudfront", kind="association"),
        Edge("e_s3", "cloudfront", "s3_app"), Edge("e_api", "cloudfront", "alb", label="/api/* · VPC origin"),
        Edge("e_cog", "browser", "cognito", kind="async", points=((154, 364),)),
        Edge("e_sql", "ecs", "aurora", kind="db", label="6 · SQL"),
        Edge("e_repl", "aurora", "reader", kind="replication"), Edge("e_vrepl", "valkey", "valkey_r", kind="replication"),
        Edge("e_bus", "bus", "audit_q", kind="async"), Edge("e_al", "audit_q", "audit_l", kind="async"),
        Edge("e_dy", "audit_l", "dynamo"), Edge("e_nq", "bus", "notif_q", kind="async"),
        Edge("e_nl", "notif_q", "notifier", kind="async"), Edge("e_ses", "notifier", "ses"),
        Edge("e_clients", "ses", "clients"), Edge("e_igw", "nat_b", "igw"), Edge("e_google", "igw", "google"),
        Edge("e_bedrock", "endpoint", "bedrock", kind="both"), Edge("e_import", "l10d", "aurora", label="10d"),
        Edge("e_core", "l10d", "core"), Edge("e_trig", "scheduler", "l10d", label="triggers"),
        Edge("e_ci1", "repo", "actions"), Edge("e_ci2", "actions", "trivy"), Edge("e_ci3", "trivy", "tf_cfn"),
        Edge("e_ecr", "trivy", "ecr"), Edge("e_state", "tf_cfn", "state"),
    ]
    return Model("Original diagram (legacy content)", items, edges, width=2100, height=1620)

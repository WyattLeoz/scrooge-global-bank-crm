"""D0, the solution view: today's system on main, in the original diagram's style.

Every element names the Terraform resource behind it (terraform_refs.py checks they exist) or says why
it has none. Elements behind a Terraform switch sit in a dashed grey frame named after the switch.

Changes from pull requests that are not merged yet are modelled with ``planned_in_pr`` (added),
``removed_in_pr`` (removed), ``gate_removed_in_pr`` (switch on by default) and ``label_after`` (relabelled).
They are left out of the drawing until their PR's key is added to ``MERGED``; redrawing after a merge is
that one-line change plus a re-run (and fixing any reference the PR named differently).
"""
from __future__ import annotations

from diagram import Badge, Edge, Group, Model, Node, Point, Text

RESILIENCE = "aws-resilience"            # Terraform R1–R13: backup, reader scaling, Bedrock endpoint, alarms, budget
NOTETAKER = "notetaker-live"             # N1: notetaker on by default
CASE_DESK = "case-desk-audit"            # F4 + DS1: case-intake queue
LAKE = "lake-audit-and-entity"           # F6: lake actions in the central audit trail
SECURITY_X = "security-resilience-erasure"  # X: Semgrep and Checkov in CI

# Pull requests whose changes are drawn as built. Keys are the PR branches' short names; all five are merged.
MERGED: set[str] = {RESILIENCE, NOTETAKER, CASE_DESK, LAKE, SECURITY_X}

DEV = "environments/dev"
NET = "modules/network"
CI = "file:.github/workflows/ci.yml"
CD = "file:.github/workflows/cd.yml"


def n(id, label, icon, x, y, parent, size=40, at="bottom", tf=(), external=None, font=10, **extra):
    return Node(id=id, label=label, icon=icon, x=x, y=y, w=size, h=size, parent=parent, label_at=at,
                tf=tuple(tf), external=external, font_size=font, **extra)


def g(id, label, kind, x, y, w, h, parent=None, tf=(), external=None, **extra):
    return Group(id=id, label=label, kind=kind, x=x, y=y, w=w, h=h, parent=parent, tf=tuple(tf),
                 external=external, **extra)


def t(id, label, x, y, w, h, font=10, align="left", parent=None, **extra):
    return Text(id=id, label=label, x=x, y=y, w=w, h=h, font_size=font, align=align, parent=parent, **extra)


def _frame_and_people():
    return [
        t("title", "<b>Scrooge Global Bank CRM — AWS solution view</b>", 0, 0, 820, 44, font=28),
        t("subtitle", "Today's system on <b>main</b>, drawn from Terraform and the code, with the optional parts "
          "(Gmail and Calendar, the lake, the notetaker, the bank simulator) switched on.",
          2, 46, 820, 32, font=12),
        n("agents", "Agents", "users", 20, 182, None, size=44, font=12, external="people"),
        n("admins", "Admins", "user", 20, 296, None, size=44, font=12, external="people"),
        n("browser", "CRM web app<br>(React SPA)", "client", 130, 236, None, size=48, at="top", font=12,
          external="the staff member's browser"),
        n("clients", "Bank clients<br>(email · onboarding page)", "users", 1860, 1446, None, size=40, at="right",
          font=12, external="people"),
        g("cloud", "AWS Cloud", "aws_cloud", 220, 140, 1860, 1290, external="frame"),
        g("region", "Region ap-southeast-1 (Singapore)", "region", 240, 310, 1820, 1100, parent="cloud",
          external="frame"),
    ]


def _cicd():
    p = "cicd"
    return [
        g(p, "CI/CD", "panel", 840, 0, 960, 126, external="GitHub Actions"),
        n("repo", "GitHub repo", "github", 870, 72, p, size=44, at="top", external="GitHub"),
        n("ci", "<b>CI</b> (ci.yml)<br>Maven + Testcontainers · Playwright<br>terraform test + plan · Bedrock evals",
          "github_actions", 1010, 72, p, size=44, at="top", tf=[CI]),
        n("trivy", "Trivy<br>image + secret scan", "trivy", 1190, 72, p, size=44, at="top", tf=[CI]),
        n("oidc", "IAM role via OIDC<br>(AWS_TERRAFORM_ROLE)", "iam", 1330, 72, p, size=44, at="top",
          tf=[CD, "file:docs/cloud/setup.md"]),
        n("cd", "<b>Build &amp; Deploy</b> (cd.yml)<br>images · migrations · rollout · SPA", "github_actions",
          1546, 72, p, size=44, at="top", tf=[CD]),
        n("terraform", "Terraform apply", "terraform", 1700, 72, p, size=44, at="top", tf=[CD]),
        t("cicd_planned", "Semgrep · Checkov", 1170, 108, 120, 16, parent=p, align="center",
          planned_in_pr=SECURITY_X),
        Badge(id="b13", label="13", x=850, y=6, parent=p),
    ]


def _edge_and_identity():
    r = "region"
    return [
        n("waf", "AWS WAF<br>managed rules · rate limit", "waf", 845, 160, "cloud", size=40, at="right",
          tf=["modules/api-edge/aws_wafv2_web_acl.main"]),
        n("cloudfront", "", "cloudfront", 841, 236, "cloud", size=48,
          tf=["modules/api-edge/aws_cloudfront_distribution.main", "modules/api-edge/aws_cloudfront_vpc_origin.main"]),
        t("cloudfront_label", "<b>CloudFront</b><br>default *.cloudfront.net certificate", 640, 268, 195, 30,
          align="right", parent="cloud"),
        n("cognito", "Amazon Cognito<br>TOTP MFA required", "cognito", 290, 352, r,
          tf=["modules/cognito/aws_cognito_user_pool.main"]),
        n("pre_token", "pre-token<br>Lambda", "lambda", 372, 352, r, tf=["modules/cognito/aws_lambda_function.pre_token"]),
        n("sign_in_events", "sign-in-events<br>Lambda", "lambda", 452, 352, r,
          tf=[f"{DEV}/aws_lambda_function.sign_in_events", f"{DEV}/aws_cloudwatch_log_subscription_filter.sign_in_failures"]),
        n("sign_in_queue", "sign-in queue<br>SQS + DLQ", "sqs", 544, 352, r, at="right",
          tf=[f"{DEV}/module.sign_in_queue"]),
        n("s3_frontend", "S3 · React app<br>private, read by CloudFront only", "s3", 982, 352, r, at="right",
          tf=[f"{DEV}/aws_s3_bucket.private", "modules/api-edge/aws_cloudfront_origin_access_control.frontend"]),
        n("engagement_models", "S3 · engagement-models<br>unused since outreach scoring left", "s3", 1220, 352, r,
          at="right", tf=[f"{DEV}/aws_s3_bucket.private"], removed_in_pr=RESILIENCE),
        g("case_intake_switch", "enable_case_gmail", "gate", 1206, 336, 190, 76, parent=r, gate="enable_case_gmail",
          planned_in_pr=CASE_DESK, external="frame"),
        n("case_intake", "case-intake<br>SQS + DLQ", "sqs", 1220, 344, "case_intake_switch", at="right",
          tf=[f"{DEV}/module.case_intake_queue"], planned_in_pr=CASE_DESK),
        n("ecr", "Amazon ECR", "ecr", 1546, 352, r, at="right", tf=["foundation/aws_ecr_repository.service"]),
        n("tf_state", "S3 · Terraform<br>state", "s3", 1700, 352, r, at="right",
          tf=["bootstrap/aws_s3_bucket.terraform_state"]),
        n("backup", "AWS Backup · every 12 h<br>vault in this region only", "backup", 1850, 352, r, at="right",
          tf=[f"{DEV}/aws_backup_plan.main"], planned_in_pr=RESILIENCE),
        Badge(id="b1", label="1", x=196, y=330),
        Badge(id="b2", label="2", x=790, y=224),
        Badge(id="b3", label="3", x=1012, y=294),
    ]


def _vpc():
    return [
        g("vpc", "VPC 10.0.0.0/16", "vpc", 260, 460, 1190, 790, parent="region", tf=[f"{NET}/aws_vpc.main"]),
        g("az_a", "Availability Zone A (ap-southeast-1a)", "az", 272, 488, 588, 752, parent="vpc", external="frame"),
        g("az_b", "Availability Zone B (ap-southeast-1b)", "az", 870, 488, 570, 752, parent="vpc", external="frame"),
        g("pub_a", "Public subnet 10.0.0.0/24", "public_subnet", 282, 512, 568, 66, parent="az_a", tf=[f"{NET}/aws_subnet.public"]),
        g("pub_b", "Public subnet 10.0.1.0/24", "public_subnet", 880, 512, 550, 66, parent="az_b", tf=[f"{NET}/aws_subnet.public"]),
        g("app_a", "Private app subnet 10.0.10.0/24", "private_subnet", 282, 588, 568, 452, parent="az_a", tf=[f"{NET}/aws_subnet.application"]),
        g("app_b", "Private app subnet 10.0.11.0/24", "private_subnet", 880, 588, 550, 452, parent="az_b", tf=[f"{NET}/aws_subnet.application"]),
        g("data_a", "Private data subnet 10.0.20.0/24", "private_subnet_right", 282, 1050, 568, 180, parent="az_a", tf=[f"{NET}/aws_subnet.data"]),
        g("data_b", "Private data subnet 10.0.21.0/24", "private_subnet", 880, 1050, 550, 180, parent="az_b", tf=[f"{NET}/aws_subnet.data"]),
        n("nat_a", "NAT gateway", "nat", 790, 523, "pub_a", size=44, at="left", tf=[f"{NET}/aws_nat_gateway.main"]),
        n("nat_b", "NAT gateway", "nat", 1340, 523, "pub_b", size=44, at="left", tf=[f"{NET}/aws_nat_gateway.main"]),
        n("igw", "Internet<br>gateway", "igw", 1456, 521, "region", size=48, tf=[f"{NET}/aws_internet_gateway.main"]),
        n("s3_endpoint", "S3 gateway<br>endpoint", "endpoint", 1430, 890, "region", size=48,
          tf=[f"{NET}/aws_vpc_endpoint.s3"]),
        n("bedrock_endpoint", "Bedrock interface<br>endpoint", "endpoint", 1430, 616, "region", size=48,
          tf=[f"{NET}/aws_vpc_endpoint.interface"], planned_in_pr=RESILIENCE),
        n("alb", "", "alb", 841, 598, "vpc", size=48, tf=["modules/internal-alb/aws_lb.main"]),
        t("alb_label", "<b>Internal ALB</b><br>HTTPS to the tasks", 700, 602, 136, 30, align="right", parent="app_a"),
        Badge(id="b4", label="4", x=806, y=632, parent="app_a"),
        Badge(id="b5", label="5", x=893, y=628, parent="app_b"),
    ]


def _ecs():
    e = "ecs"
    lake, notes = "ecs_lake", "ecs_notetaker"
    service = "modules/ecs-service/aws_ecs_service.main"
    return [
        g(e, "Amazon ECS on AWS Fargate", "ecs_cluster", 296, 665, 1128, 345, parent="vpc",
          tf=[f"{DEV}/aws_ecs_cluster.main"]),
        n("cloud_map", "Cloud Map (crm.local) · the four CRM services run 2–10 tasks each across both AZs", "cloud_map",
          972, 669, e, size=22, at="right", tf=[f"{DEV}/aws_service_discovery_private_dns_namespace.main"]),
        n("client_management", "<b>Client Management</b><br>clients · accounts<br>transactions", "fargate", 340, 740, e,
          size=48, at="top", tf=[service, f"{DEV}/module.service"]),
        n("user_management", "<b>User Management</b><br>users · roles · audit reads", "fargate", 540, 740, e,
          size=48, tf=[service, f"{DEV}/module.service"]),
        n("case_service", "<b>Case service</b><br>Smart Case Desk<br>+ Client Memory", "fargate", 740, 740, e,
          size=48, at="top", tf=[service, f"{DEV}/module.service"]),
        n("engagement_outreach", "<b>Engagement &amp;<br>Outreach</b><br>follow-ups", "fargate", 920, 740, e,
          size=48, at="top", tf=[service, f"{DEV}/module.service"]),
        n("transaction_import", "transaction import<br>every 5 min", "fargate", 344, 930, e,
          at="top", tf=[f"{DEV}/aws_ecs_task_definition.transaction_import"]),
        n("one_off", "one-off jobs: provision,<br>migrations, seed, keys", "fargate", 540, 930, e, at="top",
          tf=[f"{DEV}/aws_ecs_task_definition.provision", f"{DEV}/aws_ecs_task_definition.migration",
              f"{DEV}/aws_ecs_task_definition.seed_demo", f"{DEV}/aws_ecs_task_definition.runtime_keys"]),
        g(lake, "enable_lake", "gate", 1030, 690, 186, 310, parent=e, gate="enable_lake", external="frame"),
        n("lake_agent", "<b>lake-agent</b><br>Ask the Lake<br>2–4 tasks", "fargate", 1099, 740, lake, size=48, at="top",
          tf=[f"{DEV}/aws_ecs_service.lake_agent"]),
        n("lake_export", "lake export<br>every 15 min", "fargate", 1046, 930, lake, size=36, at="top",
          tf=[f"{DEV}/aws_ecs_task_definition.lake_export", f"{DEV}/aws_scheduler_schedule.lake_export"]),
        n("lake_judge", "lake judge<br>02:00 daily", "fargate", 1146, 930, lake, size=36, at="top",
          tf=[f"{DEV}/aws_ecs_task_definition.lake_judge", f"{DEV}/aws_scheduler_schedule.lake_judge"]),
        g(notes, "enable_notetaker", "gate", 1226, 690, 188, 310, parent=e, gate="enable_notetaker",
          gate_removed_in_pr=NOTETAKER, external="frame",
          label_after={NOTETAKER: "enable_notetaker · on<br>by default · preview"}),
        n("notetaker_transcription", "<b>notetaker-</b><br><b>transcription</b><br>2–6 tasks", "fargate", 1340, 740, notes,
          size=48, at="top", tf=[f"{DEV}/aws_ecs_service.notetaker_transcription"]),
        n("vexa", "Vexa host: 1 EC2<br>instance, either AZ<br>image: Docker Hub", "ec2", 1340, 930, notes,
          at="left", tf=[f"{DEV}/aws_autoscaling_group.vexa_host", f"{DEV}/aws_ecs_service.vexa"]),
    ]


def _data():
    aurora = "modules/aurora"
    valkey = ["modules/valkey/aws_elasticache_replication_group.main"]
    return [
        n("aurora_writer", "<b>Aurora PostgreSQL 17 · writer</b><br>one database per service · TLS verify-full<br>(Vexa's database: TLS, certificate not checked)",
          "aurora", 790, 1080, "data_a", size=48, at="left",
          tf=[f"{aurora}/aws_rds_cluster.main", f"{aurora}/aws_rds_cluster_instance.writer"]),
        n("valkey_primary", "<b>ElastiCache Valkey · primary</b><br>deployed; no service reads it yet",
          "elasticache", 792, 1164, "data_a", size=44, at="left", tf=valkey,
          label_after={RESILIENCE: "<b>ElastiCache Valkey · primary</b><br>caches transaction pages"}),
        n("aurora_reader", "<b>Aurora · reader</b><br>failover target (promotion tier 1)", "aurora", 920, 1080,
          "data_b", size=48, at="right", tf=[f"{aurora}/aws_rds_cluster_instance.reader"],
          label_after={RESILIENCE: "<b>Aurora · readers (1–2, autoscaled)</b><br>failover · lists and search"}),
        n("valkey_replica", "<b>Valkey · replica</b><br>automatic failover", "elasticache", 922, 1164, "data_b",
          size=44, at="right", tf=valkey),
    ]


def _right_side():
    r, docs, lake = "region", "documents_panel", "lake_panel"
    return [
        n("bedrock", "", "bedrock", 1500, 612, r, size=56,
          external="AWS managed service, called with IAM grants in services.tf, documents.tf and lake.tf"),
        t("bedrock_label", "<b>Amazon Bedrock</b> (reached over NAT)<br>Nova Lite: email sorting, drafts<br>"
          "Nova Pro: document reading<br>Kimi K3: Ask the Lake", 1510, 672, 240, 60, parent=r,
          label_after={RESILIENCE: "<b>Amazon Bedrock</b> (services: VPC endpoint)<br>Nova Lite: email sorting, drafts<br>"
                       "Nova Pro: document reading<br>Kimi K3: Ask the Lake"}),
        n("transcribe", "Amazon Transcribe<br>browser speech (presigned)<br>notetaker audio", "transcribe",
          1900, 612, r, size=48, external="AWS managed service, called with IAM grants in services.tf and notetaker.tf"),
        g(docs, "Document reading · 9", "documents", 1480, 850, 570, 170, parent=r, external="frame"),
        n("documents", "S3 documents<br>cases/ · onboarding/", "s3", 1510, 894, docs, tf=[f"{DEV}/aws_s3_bucket.documents"]),
        n("document_reads", "document-reads<br>SQS + DLQ", "sqs", 1640, 894, docs, tf=[f"{DEV}/module.document_queue"]),
        n("document_reader", "document-reader<br>Lambda", "lambda", 1770, 894, docs,
          tf=[f"{DEV}/aws_lambda_function.document_reader"]),
        n("document_readings", "document-readings ·<br>client-onboarding-readings", "sqs", 1900, 894, docs,
          tf=[f"{DEV}/module.document_queue"]),
        g(lake, "enable_lake · Ask the Lake data", "gate", 1480, 1040, 570, 170, parent=r, gate="enable_lake",
          external="frame"),
        n("s3_tables", "S3 Tables bucket<br>Iceberg, de-identified", "s3", 1510, 1080, lake,
          tf=[f"{DEV}/aws_s3tables_table_bucket.lake", f"{DEV}/aws_s3tables_namespace.crm"]),
        n("glue", "Glue catalog", "glue", 1640, 1080, lake, tf=[f"{DEV}/aws_glue_catalog.s3tables"]),
        n("athena", "Athena<br>workgroup", "athena", 1770, 1080, lake, tf=[f"{DEV}/aws_athena_workgroup.lake"]),
        n("lake_table", "lake-agent table<br>answers · feedback", "dynamodb", 1900, 1080, lake,
          tf=[f"{DEV}/aws_dynamodb_table.lake_agent"]),
    ]


def _bottom():
    r, bank, sim, sched, events = "region", "core_banking", "core_banking_switch", "schedules", "audit_panel"
    return [
        g(bank, "Outside the CRM boundary", "boundary", 260, 1268, 420, 134, parent=r,
          external="frame", style_extra="align=right;spacingRight=10;"),
        n("bank_files", "S3 bank-files<br>inbound/ · processing/<br>processed/ · failed/", "s3", 284, 1306, bank,
          tf=[f"{DEV}/aws_s3_bucket.bank_files"]),
        g(sim, "enable_transaction_simulator", "gate", 412, 1288, 264, 110, parent=bank,
          gate="enable_transaction_simulator", external="frame"),
        g("bank_vpc", "Bank VPC 10.200.0.0/16 · not peered", "vpc", 432, 1294, 240, 84, parent=sim,
          tf=[f"{DEV}/aws_vpc.bank"], style_extra="fontSize=10;"),
        n("bank_igw", "IGW", "igw", 418, 1324, sim, size=28,
          tf=[f"{DEV}/aws_internet_gateway.bank", f"{DEV}/aws_route.bank_internet"]),
        n("simulator", "simulator · Fargate<br>every 15 min", "corporate",
          488, 1318, "bank_vpc", size=28,
          tf=[f"{DEV}/aws_ecs_task_definition.bank_file_producer", f"{DEV}/aws_scheduler_schedule.bank_file_producer",
              f"{DEV}/aws_security_group.bank_simulator"]),
        n("bank_upload", "upload page<br>Lambda · URL", "lambda", 608, 1318, "bank_vpc", size=28,
          tf=[f"{DEV}/aws_lambda_function.bank_upload", f"{DEV}/aws_lambda_function_url.bank_upload",
              f"{DEV}/aws_security_group.bank_upload"]),
        g(sched, "Schedules · 10", "scheduled", 700, 1268, 330, 130, parent=r, external="frame",
          style_extra="align=right;"),
        n("scheduler", "transaction import · every 5 min<br>core banking files · every 15 min<br>"
          "lake export · every 15 min<br>lake judge · 02:00 daily",
          "scheduler", 744, 1306, sched, at="right",
          tf=[f"{DEV}/aws_scheduler_schedule.transaction_import"]),
        g(events, "Audit trail · erasure · email", "event", 1046, 1268, 1004, 130, parent=r, external="frame"),
        n("bus", "EventBridge bus<br>scrooge-crm-dev-events", "eventbridge", 1204, 1310, events,
          tf=[f"{DEV}/aws_cloudwatch_event_bus.main", f"{DEV}/aws_cloudwatch_event_rule.audit"]),
        n("audit_queue", "audit SQS<br>+ DLQs", "sqs", 1334, 1310, events,
          tf=[f"{DEV}/module.queue", f"{DEV}/aws_sqs_queue.audit_routing_dead_letter"]),
        n("audit_ingestion", "audit-ingestion<br>Lambda", "lambda", 1454, 1310, events,
          tf=[f"{DEV}/aws_lambda_function.audit_ingestion"]),
        n("audit_table", "DynamoDB audit<br>create-only writes", "dynamodb", 1574, 1310, events,
          tf=[f"{DEV}/aws_dynamodb_table.audit"]),
        n("notifications", "notifications SQS<br>no consumer", "sqs", 1704, 1310, events,
          tf=[f"{DEV}/module.queue"], removed_in_pr=RESILIENCE),
        n("client_erasure", "client-erasure SQS<br>cases · outreach", "sqs", 1704, 1310, events,
          tf=[f"{DEV}/module.client_erasure_queue", f"{DEV}/aws_cloudwatch_event_rule.client_erased"],
          planned_in_pr=SECURITY_X),
        n("ses", "Amazon SES<br>client links · email-change<br>codes", "ses", 1860, 1310, events, at="right",
          tf=["foundation/aws_sesv2_email_identity.sender"]),
        Badge(id="b10", label="10", x=712, y=1278, parent=sched),
        Badge(id="b8", label="8", x=1150, y=1318, parent=events),
    ]


def _outside_right():
    google, gmail, meet = "google", "google_gmail_switch", "google_meet_switch"
    return [
        g(google, "Google (staff accounts)", "external", 2100, 430, 300, 220, external="Google APIs"),
        g(gmail, "enable_case_gmail", "gate", 2110, 462, 280, 106, parent=google, gate="enable_case_gmail",
          external="frame"),
        n("gmail", "Gmail · case intake, replies", "gmail", 2122, 468, gmail, size=36, at="right", font=12,
          external="Google API"),
        n("calendar", "Google Calendar · briefs", "google_calendar", 2122, 512, gmail, size=36, at="right",
          font=12, external="Google API"),
        g(meet, "enable_notetaker", "gate", 2110, 574, 280, 64, parent=google, gate="enable_notetaker",
          gate_removed_in_pr=NOTETAKER, external="frame",
          label_after={NOTETAKER: "enable_notetaker · on by default · preview"}),
        n("meet", "Google Meet · notetaker bot", "google_meet", 2122, 578, meet, size=36, at="right", font=12,
          external="Google service"),
    ]


def _panels():
    sec, mon, flow = "security", "monitoring", "flow"
    icon = dict(size=36, at="right", font=10)
    return [
        g(sec, "Security", "panel", 240, 1500, 700, 170, external="frame"),
        n("sec_waf", "<b>AWS WAF</b><br>4 managed rule groups, rate limit", "waf", 260, 1546, sec,
          tf=["modules/api-edge/aws_wafv2_web_acl.main"], **icon),
        n("sec_shield", "<b>Shield Standard</b><br>automatic on CloudFront", "shield", 260, 1606, sec,
          external="AWS default protection; nothing to configure", **icon),
        n("sec_iam", "<b>IAM</b><br>one role per task; CI uses OIDC", "iam", 490, 1546, sec,
          tf=["modules/ecs-service/aws_iam_role.service", f"{DEV}/aws_iam_role.execution"], **icon),
        n("sec_kms", "<b>KMS</b><br>one key, yearly rotation", "kms", 490, 1606, sec, tf=[f"{DEV}/aws_kms_key.main"], **icon),
        n("sec_secrets", "<b>Secrets Manager</b><br>database logins, keys", "secrets", 720, 1546, sec,
          tf=[f"{DEV}/aws_secretsmanager_secret.runtime", f"{DEV}/aws_secretsmanager_secret.database"], **icon),
        n("sec_guardduty", "<b>GuardDuty</b>", "guardduty", 720, 1606, sec, tf=["security/aws_guardduty_detector.main"], **icon),
        t("sec_note", "No Route 53 or ACM: there is no owned domain.", 270, 1648, 420, 16, parent=sec),
        g(mon, "Monitoring, logging &amp; alerting", "panel", 960, 1500, 520, 170, external="frame"),
        n("cloudwatch", "<b>CloudWatch</b><br>logs · DLQ, audit<br>and health alarms", "cloudwatch", 980, 1546, mon,
          tf=[f"{DEV}/aws_cloudwatch_metric_alarm.dead_letter", f"{DEV}/aws_cloudwatch_log_group.task"], **icon),
        n("cloudtrail", "<b>CloudTrail</b><br>log file validation", "cloudtrail", 1150, 1546, mon,
          tf=["security/aws_cloudtrail.main"], **icon),
        n("sns_alarms", "<b>SNS alarms topic</b><br>no subscriber yet", "sns", 1320, 1546, mon,
          tf=[f"{DEV}/aws_sns_topic.alarms"], **icon,
          label_after={RESILIENCE: "<b>SNS alarms topic</b><br>emails alarm_email, if set"}),
        n("dashboard", "<b>Dashboards</b><br>services · AI calls", "cloudwatch", 980, 1612, mon,
          tf=[f"{DEV}/aws_cloudwatch_dashboard.main", f"{DEV}/aws_cloudwatch_dashboard.ai"],
          planned_in_pr=RESILIENCE, **icon),
        n("budget", "<b>AWS Budgets</b><br>Bedrock spend alert", "budgets", 1150, 1612, mon,
          tf=[f"{DEV}/aws_budgets_budget.bedrock"], planned_in_pr=RESILIENCE, **icon),
        Badge(id="b14", label="14", x=970, y=1506, parent=mon),
        g(flow, "Numbered flow", "panel", 1500, 1500, 900, 200, external="frame"),
        t("flow_left",
          "<b>1</b> Sign in to Cognito: password, then TOTP; the pre-token Lambda adds claims. Failed sign-ins "
          "go to User Management for the audit.<br>"
          "<b>2</b> The browser loads the app through CloudFront and WAF.<br>"
          "<b>3</b> CloudFront serves the React app from a private bucket.<br>"
          "<b>4</b> /api/* goes through the CloudFront VPC origin to the internal ALB.<br>"
          "<b>5</b> The ALB forwards over HTTPS to the service's tasks in both AZs.<br>"
          "<b>6</b> Each service checks the Cognito token, then asks User Management whether the user may act.<br>"
          "<b>7</b> Each service uses its own database on Aurora.",
          1512, 1532, 430, 166, font=11, parent=flow),
        t("flow_right",
          "<b>8</b> A change and its audit record commit together (outbox) → EventBridge → SQS → Lambda → DynamoDB. "
          "A client erasure fans out to a queue per service that keeps a copy.<br>"
          "<b>9</b> A case attachment raises an S3 event, and Client Management queues each onboarding file → SQS → document-reader Lambda (Nova Pro) → readings queues.<br>"
          "<b>10</b> Every 5 min the import task claims bank files and writes transactions to Aurora.<br>"
          "<b>11</b> Services reach Bedrock via its VPC endpoint (the Lambda directly); Google over NAT.<br>"
          "<b>12</b> SES sends client verification links and email-change codes; Cognito sends staff invites.<br>"
          "<b>13</b> CI checks each PR; merging to main runs Build &amp; Deploy (OIDC, ECR, Terraform).<br>"
          "<b>14</b> Logs, alarms and dashboards in CloudWatch; alarms email alarm_email once it is set.",
          1956, 1532, 436, 166, font=11, parent=flow),
    ]


def _legend():
    p = "legend"
    items = [g(p, "Legend", "panel", 2100, 670, 300, 400, external="frame", style_extra="fontSize=14;")]
    rows = [("sync", "API call (sync)"), ("async", "message or event (SQS · EventBridge)"),
            ("db", "database access"), ("replication", "replication")]
    for index, (kind, label) in enumerate(rows):
        y = 712 + index * 32
        items += [Point(id=f"legend_{kind}_a", x=2114, y=y, parent=p), Point(id=f"legend_{kind}_b", x=2178, y=y, parent=p),
                  t(f"legend_{kind}", label, 2188, y - 10, 205, 20, font=11, parent=p)]
    items += [
        g("legend_boundary", "", "boundary", 2112, 840, 70, 30, parent=p, external="legend"),
        t("legend_boundary_text", "outside the CRM boundary", 2188, 846, 205, 20, font=11, parent=p),
        Badge(id="legend_badge", label="", x=2114, y=882, w=22, h=22, parent=p),
        t("legend_badge_text", "step in the numbered flow (9a = sub-step)", 2188, 882, 205, 24, font=11, parent=p),
        t("legend_note", "The notetaker is deployed by default but stays a preview until a real Google Meet "
          "call is tried. Backups stay in this region: the account allows no other.",
          2112, 922, 280, 70, font=10, parent=p),
    ]
    return items


def _edges():
    lake_gate = "enable_lake"
    return [
        Edge("e_agents", "agents", "browser", exit=(1, 0.5), entry=(0, 0.3)),
        Edge("e_admins", "admins", "browser", exit=(1, 0.5), entry=(0, 0.7)),
        Edge("e_browser_cognito", "browser", "cognito", exit=(0.5, 1), entry=(0, 0.5), points=((154, 372),)),
        Edge("e_browser_cloudfront", "browser", "cloudfront", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_waf", "waf", "cloudfront", kind="association", exit=(0.5, 1), entry=(0.5, 0)),
        Edge("e_spa", "cloudfront", "s3_frontend", exit=(1, 0.5), entry=(0.5, 0), points=((1002, 260),)),
        Edge("e_api", "cloudfront", "alb", label="/api/* · VPC origin", exit=(0.5, 1), entry=(0.5, 0), label_pos=-0.55),
        Edge("e_alb_ecs", "alb", "ecs", exit=(0.5, 1), entry=(0.5044, 0)),
        Edge("e_pre_token", "cognito", "pre_token", label="", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_sign_in_log", "cognito", "sign_in_events", kind="async", exit=(0.5, 0), entry=(0.5, 0),
             points=((310, 340), (472, 340))),
        Edge("e_sign_in_queue", "sign_in_events", "sign_in_queue", kind="async", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_sign_in_um", "sign_in_queue", "user_management", kind="async", label="failed sign-ins",
             exit=(0.5, 1), entry=(0.5, 0), label_pos=0.3),
        Edge("e_cm_um", "client_management", "user_management", label="6", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_case_um", "case_service", "user_management", label="6", exit=(0, 0.5), entry=(1, 0.5)),
        Edge("e_case_cm", "case_service", "client_management", label="client context", exit=(0.3, 1),
             entry=(0.3, 1), points=((754, 830), (354, 830)), label_pos=0.2),
        Edge("e_eo_cm", "engagement_outreach", "client_management", exit=(0.5, 1), entry=(0.7, 1),
             points=((944, 850), (374, 850))),
        Edge("e_case_vexa", "case_service", "vexa", exit=(0.7, 1), entry=(0.25, 0),
             points=((774, 870), (1350, 870))),
        Edge("e_vexa_transcription", "vexa", "notetaker_transcription", label="audio", exit=(0.75, 0),
             entry=(0.625, 1)),
        Edge("e_sql", "ecs", "aurora_writer", kind="db", label="7 · SQL", exit=(0.4657, 1), entry=(0.75, 0)),
        Edge("e_aurora_replication", "aurora_writer", "aurora_reader", kind="replication", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_valkey_replication", "valkey_primary", "valkey_replica", kind="replication", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_audit", "ecs", "bus", kind="async", label="8 · audit events", exit=(0.8226, 1), entry=(0.5, 0),
             label_pos=0.45),
        Edge("e_audit_queue", "bus", "audit_queue", kind="async"),
        Edge("e_audit_lambda", "audit_queue", "audit_ingestion", kind="async"),
        Edge("e_audit_table", "audit_ingestion", "audit_table"),
        Edge("e_ses", "ecs", "ses", label="12 · email", exit=(0.9645, 1), entry=(0.5, 0),
             points=((1384, 1259), (1880, 1259)), label_pos=-0.2),
        Edge("e_ses_clients", "ses", "clients", exit=(0.5, 1), entry=(0.5, 0)),
        Edge("e_documents", "ecs", "s3_endpoint", label="9a", exit=(1, 0.7246), entry=(0, 0.5)),
        Edge("e_documents_bucket", "s3_endpoint", "documents", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_document_event", "documents", "document_reads", kind="async", label="9b"),
        Edge("e_document_reader", "document_reads", "document_reader", kind="async"),
        Edge("e_document_readings", "document_reader", "document_readings", kind="async"),
        Edge("e_document_model", "document_reader", "bedrock", label="9c · Nova Pro", exit=(0.5, 0), entry=(1, 0.5),
             points=((1790, 640),), label_pos=0.55),
        Edge("e_bedrock", "ecs", "bedrock", label="11", exit=(1, 0.1362), entry=(0, 0.5),
             points=((1466, 712), (1466, 640)), removed_in_pr=RESILIENCE),
        Edge("e_bedrock_endpoint", "ecs", "bedrock_endpoint", exit=(1, 0.1362), entry=(0, 0.5),
             planned_in_pr=RESILIENCE),
        Edge("e_bedrock_private", "bedrock_endpoint", "bedrock", label="11", exit=(1, 0.5), entry=(0, 0.5),
             planned_in_pr=RESILIENCE),
        Edge("e_transcription", "notetaker_transcription", "transcribe", exit=(1, 0.5), entry=(0, 0.5),
             points=((1860, 764), (1860, 636))),
        Edge("e_nat_igw", "nat_b", "igw", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_google", "igw", "google", label="11 · HTTPS out via NAT", exit=(1, 0.5), entry=(0, 0.5227),
             label_pos=0.1),
        Edge("e_lake", "ecs_lake", "lake_panel", label="lake data", exit=(0.79, 1), entry=(0, 0.35),
             points=((1177, 1100),), gate=lake_gate),
        Edge("e_lake_audit", "ecs_lake", "bus", kind="async", planned_in_pr=LAKE, exit=(0.3, 1), entry=(0.2, 0)),
        Edge("e_erasure", "bus", "client_erasure", kind="async", label="client.erased", exit=(0.8, 0), entry=(0.5, 0),
             points=((1236, 1292), (1724, 1292)), label_pos=0.3, planned_in_pr=SECURITY_X),
        Edge("e_schedule_import", "scheduler", "transaction_import", label="10a", exit=(0.5, 0), entry=(0.75, 1),
             points=((764, 1259), (374, 1259)), label_pos=-0.85),
        Edge("e_bank_files_import", "bank_files", "transaction_import", label="10b · files", exit=(0.5, 0),
             entry=(0.25, 1), label_pos=-0.4),
        Edge("e_import_aurora", "transaction_import", "aurora_writer", kind="db", label="10c", exit=(1, 0.5),
             entry=(0.25, 0), points=((450, 950), (450, 1045), (802, 1045)), label_pos=0.2),
        Edge("e_simulator_igw", "simulator", "bank_igw", kind="async", exit=(0, 0.5), entry=(1, 0.5)),
        Edge("e_simulator_files", "bank_igw", "bank_files", kind="async", label="CSV · HTTPS", exit=(0, 0.5),
             entry=(1, 0.5)),
        Edge("e_ci1", "repo", "ci", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_ci2", "ci", "trivy", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_ci3", "trivy", "oidc", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_ci4", "oidc", "cd", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_ci5", "cd", "terraform", exit=(1, 0.5), entry=(0, 0.5)),
        Edge("e_ecr", "cd", "ecr", label="images", exit=(0.5, 1), entry=(0.5, 0)),
        Edge("e_state", "terraform", "tf_state", label="state", exit=(0.5, 1), entry=(0.5, 0)),
    ] + [Edge(f"legend_{kind}", f"legend_{kind}_a", f"legend_{kind}_b", kind=kind)
         for kind in ("sync", "async", "db", "replication")]


def build() -> Model:
    items = (_frame_and_people() + _cicd() + _edge_and_identity() + _vpc() + _ecs() + _data() + _right_side()
             + _bottom() + _outside_right() + _panels() + _legend())
    return Model("D0 Solution view", items, _edges(), width=2420, height=1720)

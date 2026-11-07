"""D7–D10: the delivery pipeline, resilience, UC-04 without a single point of failure and the UC-01 security layers,
drawn from Terraform and the workflows.

D8 shows one region only: the course account's service control policy allows no other, so AWS Backup keeps its
recovery points in ap-southeast-1 and nothing is copied out. D7's job boxes carry the job ids of
.github/workflows/ci.yml and cd.yml; a test checks they match the workflows.
"""
from __future__ import annotations

from diagram import Badge
from solution_model import CD, CI, DEV, NET
from views import Canvas

AURORA = "modules/aurora"


def _panel_list(c: Canvas, id: str, title: str, x, y, w, items: list[str], footer: str = "", line: int = 17,
                per_line: int = 62):
    """A numbered list panel whose numbers match the badges on the drawing."""
    import re

    def lines(text: str) -> int:
        return max(1, -(-len(re.sub(r"<[^>]+>", "", text)) // per_line))

    body = "<br>".join(f"<b>{index}</b>&nbsp; {text}" for index, text in enumerate(items, 1))
    body_height = line * sum(lines(text) for text in items) + 4
    footer_height = line * sum(lines(part) for part in footer.split("<br>")) + 8 if footer else 0
    height = 40 + body_height + footer_height + 16
    c.frame(id, title, "panel", x, y, w, height, style_extra="fontSize=15;align=left;spacingLeft=10;")
    c.text(f"{id}_list", body, x + 10, y + 32, w - 20, body_height, font=14, parent=id,
           style_extra="spacingTop=0;")
    if footer:
        c.text(f"{id}_footer", footer, x + 10, y + 36 + body_height, w - 20, footer_height, font=14, parent=id)
    return y + height


def d8() -> Canvas:
    c = Canvas("d8-resilience", "D8 · Resilience: what happens when a part fails",
               "Today's system on <b>main</b>, one region, two Availability Zones. Numbers match the list.",
               1500, 980)
    c.use("cloudfront", 496, 76, None, label="<b>CloudFront + WAF</b> · global edge", at="right")
    c.frame("region", "Region ap-southeast-1 (Singapore)", "region", 20, 150, 1000, 810, external="frame")
    c.frame("vpc", "VPC", "vpc", 40, 190, 960, 560, parent="region", tf=[f"{NET}/aws_vpc.main"])
    c.use("alb", 496, 214, "vpc", label="Internal ALB · nodes in both zones · health checks", at="right")
    c.frame("az_a", "Availability Zone A", "az", 60, 300, 450, 430, parent="vpc")
    c.frame("az_b", "Availability Zone B", "az", 530, 300, 450, 430, parent="vpc")
    c.use("nat_a", 100, 350, "az_a", label="NAT gateway A")
    c.use("client_management", 300, 350, "az_a", label="a task of each service", new_id="tasks_a")
    c.use("nat_b", 900, 350, "az_b", label="NAT gateway B")
    c.use("client_management", 720, 350, "az_b", label="a task of each service", new_id="tasks_b")
    c.use("aurora_writer", 300, 490, "az_a", label="Aurora writer")
    c.use("aurora_reader", 570, 490, "az_b", label="Aurora reader (1–2)<br>promotion tier 1")
    c.use("valkey_primary", 300, 620, "az_a", label="Valkey primary<br>transaction pages")
    c.use("valkey_replica", 570, 620, "az_b", label="Valkey replica")
    c.frame("regional", "Regional services: AWS runs these across the zones", "panel", 40, 770, 960, 170,
            parent="region", style_extra="fontSize=13;fillColor=#FFFFFF;")
    c.use("documents", 80, 812, "regional", label="S3 buckets<br>versioning on<br>(not bank-files)")
    c.use("audit_table", 220, 812, "regional", label="DynamoDB<br>point-in-time recovery")
    c.use("audit_queue", 380, 812, "regional", label="SQS<br>+ dead-letter queues")
    c.use("bus", 520, 812, "regional", label="EventBridge")
    c.use("audit_ingestion", 640, 812, "regional", label="Lambda")
    c.use("cognito", 760, 812, "regional", label="Cognito")
    c.use("backup", 900, 812, "regional", label="AWS Backup<br>every 12 h, kept 7 days")

    c.edge("cloudfront", "alb", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "tasks_a", exit=(0.3, 1), entry=(0.5, 0), points=((510, 286), (324, 286)))
    c.edge("alb", "tasks_b", exit=(0.7, 1), entry=(0.5, 0), points=((530, 286), (744, 286)))
    c.edge("aurora_writer", "aurora_reader", "replication", kind="replication", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("valkey_primary", "valkey_replica", "replication", kind="replication", exit=(1, 0.5), entry=(0, 0.5))
    for number, (x, y, parent) in enumerate([(356, 352, "az_a"), (942, 306, "az_b"), (420, 470, "az_a"),
                                             (420, 600, "az_a"), (966, 776, "regional"), (986, 158, "region")], 1):
        c.items.append(Badge(id=f"badge{number}", label=str(number), x=x, y=y, parent=parent))

    bottom = _panel_list(c, "failures", "If this fails", 1040, 70, 440, [
        "<b>A task.</b> The ALB health check stops sending it requests and ECS starts a new one. Each CRM "
        "service keeps 2 to 10 tasks across both zones (lake agent 2 to 4, transcription 2 to 6); a failed "
        "deployment rolls back by itself. The one Vexa host is replaced when it fails its EC2 check.",
        "<b>A zone.</b> The other zone's tasks keep serving while ECS replaces the lost ones. Each zone has its "
        "own NAT gateway for calls to Google, and the Bedrock endpoint has an interface in each zone.",
        "<b>The Aurora writer.</b> Aurora promotes the reader in the other zone; services reconnect through "
        "the same cluster endpoint.",
        "<b>The Valkey primary.</b> The replica takes over (automatic failover). While the cache is down, "
        "transaction pages are read from Aurora.",
        "<b>Data deleted or damaged.</b> Aurora point-in-time restore reaches back 7 days; the audit and "
        "lake-agent tables have point-in-time recovery; buckets other than bank-files keep old versions. AWS Backup takes Aurora, "
        "the audit table and the documents bucket every 12 hours, into a vault in this region.",
        "<b>The region.</b> Not recoverable in this account. Its service control policy allows only "
        "ap-southeast-1, so no backup is copied to another region.",
    ], footer="<b>Target: RTO 12 h · RPO 12 h.</b> Met for failures 1 to 5; not met for 6 in this account "
              "(docs/cloud/disaster-recovery.md).<br>"
              "Dev settings: Aurora has no deletion protection or final snapshot; destroying dev deletes the "
              "backup vaults with their recovery points (backup_force_destroy); services stop while dev "
              "is paused.")
    c.legend(1040, bottom + 16, 440,
             rows=[("sync", "request (sync)"), ("replication", "replication")])
    return c


def d10() -> Canvas:
    c = Canvas("d10-security-layers", "D10 · UC-01 in depth: the security layers a request passes",
               "Today's system on <b>main</b>. Layer 5 is where UC-01 refuses a disabled user. "
               "Red dashed frames are security groups; numbers match the list.",
               1500, 940)
    c.use("browser", 20, 300, None, label="Staff browser", at="top")
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 150, 70, 870, 860, external="frame")
    c.use("sec_shield", 200, 140, "cloud", label="Shield Standard", at="top")
    c.use("waf", 330, 140, "cloud", label="WAF: managed rules,<br>2,000 requests / 5 min per IP", at="right")
    c.use("cloudfront", 330, 300, "cloud", label="CloudFront<br>/api/* HTTPS only")
    c.use("cognito", 200, 480, "cloud", label="Cognito<br>password + TOTP")
    c.frame("vpc", "VPC", "vpc", 460, 200, 540, 540, parent="cloud", tf=[f"{NET}/aws_vpc.main"])
    c.frame("sg_ingress", "ALB security group", "security_group", 480, 250, 150, 170, parent="vpc",
            tf=["modules/internal-alb/aws_security_group.ingress",
                "modules/internal-alb/aws_vpc_security_group_ingress_rule.cloudfront"])
    c.use("alb", 531, 300, "sg_ingress", label="Internal ALB<br>no public address")
    c.frame("sg_application", "Application security group", "security_group", 660, 250, 320, 190, parent="vpc",
            tf=[f"{DEV}/aws_security_group.application", f"{DEV}/aws_vpc_security_group_ingress_rule.load_balancer_tls"])
    c.use("case_service", 700, 300, "sg_application", label="", new_id="service_task")
    c.text("service_task_label", "any service task", 752, 278, 110, 20, parent="sg_application")
    c.use("user_management", 880, 300, "sg_application", label="User<br>Management")
    c.frame("sg_database", "Database security group", "security_group", 480, 520, 250, 190, parent="vpc",
            tf=[f"{AURORA}/aws_security_group.database", f"{AURORA}/aws_vpc_security_group_ingress_rule.database"])
    c.use("aurora_writer", 640, 570, "sg_database", label="Aurora<br>encrypted with KMS")
    c.frame("sg_cache", "Cache security group", "security_group", 770, 520, 210, 190, parent="vpc",
            tf=["modules/valkey/aws_security_group.cache", "modules/valkey/aws_vpc_security_group_ingress_rule.cache"])
    c.use("valkey_primary", 900, 570, "sg_cache", label="Valkey<br>encrypted, TLS")
    c.frame("support", "Keys, secrets, detection and records", "panel", 170, 760, 830, 150, parent="cloud",
            style_extra="fontSize=13;fillColor=#FFFFFF;")
    for index, (id, label) in enumerate([
            ("sec_iam", "IAM: one role<br>per task"), ("sec_kms", "KMS key<br>yearly rotation"),
            ("sec_secrets", "Secrets Manager<br>logins and keys"), ("sec_guardduty", "GuardDuty"),
            ("cloudtrail", "CloudTrail<br>log validation"), ("audit_table", "Audit table<br>create-only writes")]):
        c.use(id, 200 + 135 * index, 800, "support", label=label, size=44)

    c.edge("browser", "cloudfront", "HTTPS", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cognito", "sign in", exit=(0.5, 1), entry=(0, 0.5), points=((44, 504),))
    c.edge("sec_shield", "cloudfront", kind="association", exit=(0.5, 1), entry=(0.25, 0), points=((224, 270), (342, 270)))
    c.edge("waf", "cloudfront", kind="association", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("cloudfront", "alb", "VPC origin<br>:80", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("alb", "service_task", "HTTPS<br>:8443", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("service_task", "user_management", "may act?<br>:8080", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("service_task", "cognito", "signing keys", exit=(0.5, 1), entry=(1, 0.5), points=((724, 470), (420, 470), (420, 504)),
           label_pos=0.6)
    c.edge("service_task", "aurora_writer", "TLS verify-full :5432", kind="db", exit=(0.25, 1), entry=(0.5, 0),
           points=((712, 450), (664, 450)), label_pos=0.4)
    c.edge("service_task", "valkey_primary", "TLS :6379", kind="cache", exit=(0.75, 1), entry=(0.5, 0),
           points=((736, 490), (924, 490)), label_pos=0.6)
    for number, (x, y, parent) in enumerate([(274, 112, "cloud"), (384, 290, "cloud"), (596, 386, "sg_ingress"),
                                             (946, 256, "sg_application"), (840, 380, "sg_application"),
                                             (486, 670, "sg_database"), (966, 766, "support")], 1):
        c.items.append(Badge(id=f"badge{number}", label=str(number), x=x, y=y, parent=parent))

    _panel_list(c, "layers", "Layers", 1040, 70, 440, [
        "<b>Edge filtering.</b> Shield Standard and WAF sit in front of CloudFront. WAF runs four AWS managed "
        "rule groups (common, IP reputation, known bad inputs, SQL injection) and a per-IP rate limit; its "
        "logs are off, because the account allows no log group in us-east-1.",
        "<b>CloudFront.</b> /api/* is HTTPS only and the app's pages redirect HTTP to HTTPS, with the default "
        "*.cloudfront.net certificate. The React app comes from a private bucket that only CloudFront can read.",
        "<b>No public entry to the VPC.</b> The ALB is internal; its security group admits only CloudFront's "
        "origin-facing addresses, on port 80, through the VPC origin.",
        "<b>ALB to tasks over HTTPS.</b> Each task makes its certificate when it starts; the application "
        "group admits the ALB and its own members only.",
        "<b>Every request is checked (UC-01).</b> The service verifies the Cognito token, then asks User "
        "Management whether this user may do this now (S0a). Disabling a user ends their CRM sessions, so "
        "their next request gets 401 even though their token has not expired. If User Management cannot "
        "answer, the request is refused (503). Service-to-service calls use Cloud Map on 8080.",
        "<b>Data.</b> Aurora and Valkey admit only the application group, use TLS and are encrypted with "
        "the KMS key. The CRM services verify Aurora's certificate; Vexa's third-party image does not. "
        "Database logins live in Secrets Manager.",
        "<b>Detect and record.</b> GuardDuty and CloudTrail watch the account. The audit Lambda may only add "
        "new records: no update or delete permission.",
    ], footer="<b>UC-01 target:</b> a disabled user is refused within 5 s. <b>Verified:</b> 10 trials, "
              "0.75 s average, 2.6 s slowest.<br>"
              "Inside the VPC, CloudFront to the ALB and Cloud Map calls between services are plain HTTP.")
    return c


JOBS_CI = [
    ("service-validation", "Maven tests · image · Trivy scan"),
    ("frontend-validation", "lint · unit tests · build"),
    ("frontend-browser-tests", "Playwright"),
    ("draft-reply-safety", "Bedrock eval: draft replies"),
    ("classification-safety", "Bedrock eval: email sorting"),
    ("case-proposal-safety", "Bedrock eval: case proposals"),
    ("document-safety", "Bedrock eval: document reading"),
]
JOBS_CI_ALWAYS = [
    ("repository-checks", "scripts, Lambdas, diagrams"),
    ("secrets", "Trivy secret scan"),
    ("sast", "Semgrep, ERROR rules block"),
    ("iac-scan", "Checkov, reports only for now"),
    ("database-migrations", "migrations on PostgreSQL"),
    ("terraform-validation", "fmt · validate · test"),
]


def d7() -> Canvas:
    c = Canvas("d7-delivery-pipeline", "D7 · Delivery: from pull request to the dev environment",
               "Job names are the ids in .github/workflows/ci.yml and cd.yml on <b>main</b>.", 1500, 960)
    c.frame("pr_lane", "Pull request · ci.yml", "panel", 20, 70, 1460, 480, style_extra="fontSize=15;align=left;spacingLeft=10;")
    c.use("repo", 40, 290, "pr_lane", label="pull request", at="bottom")
    c.frame("changes", "<b>changes</b><br>which paths changed", "job", 130, 286, 170, 56, parent="pr_lane", tf=[CI])
    c.frame("jobs", "Each runs when its paths changed; the four evals call the real model on pull requests only",
            "external", 340, 104, 820, 430, parent="pr_lane", style_extra="fontSize=12;fontStyle=2;")
    for index, (job, what) in enumerate(JOBS_CI):
        c.frame(job, f"<b>{job}</b><br>{what}", "job", 360, 140 + 54 * index, 340, 46, parent="jobs", tf=[CI])
    for index, (job, what) in enumerate(JOBS_CI_ALWAYS):
        c.frame(job, f"<b>{job}</b><br>{what}", "job", 790, 140 + 48 * index, 340, 42, parent="jobs", tf=[CI])
    c.frame("terraform-plans", "<b>terraform-plans</b><br>plan each root with the CI role", "job", 790, 140 + 48 * 7,
            340, 42, parent="jobs", tf=[CI])
    c.text("always_note", "always run", 790, 118, 200, 20, font=12, parent="jobs")
    c.text("filtered_note", "after changes", 360, 118, 200, 20, font=12, parent="jobs")
    c.frame("ci-gate", "<b>ci-gate</b><br>the required check: every<br>job passed or was skipped", "job", 1200, 276,
            250, 76, parent="pr_lane", tf=[CI])
    c.edge("repo", "changes", exit=(1, 0.5), entry=(0, 0.5))
    for job, _ in JOBS_CI:
        c.edge("changes", job, exit=(1, 0.5), entry=(0, 0.5))
    c.edge("terraform-validation", "terraform-plans", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("jobs", "ci-gate", exit=(1, 0.42), entry=(0, 0.5))

    c.frame("cd_lane", "Merge to main · cd.yml · one run at a time (concurrency group shared-dev-lifecycle)", "panel",
            20, 580, 1460, 360, style_extra="fontSize=15;align=left;spacingLeft=10;")
    c.use("repo", 40, 730, "cd_lane", label="push to main", new_id="repo_main")
    c.frame("select", "<b>select</b><br>changed artifacts", "job", 130, 726, 180, 56, parent="cd_lane", tf=[CD])
    c.frame("images", "<b>images</b><br>build and push each image", "job", 370, 646, 250, 56, parent="cd_lane", tf=[CD])
    c.frame("frontend", "<b>frontend</b><br>lint · build · upload", "job", 370, 806, 250, 56, parent="cd_lane", tf=[CD])
    c.use("ecr", 670, 650, "cd_lane", label="ECR", at="right")
    c.new("artifacts", "S3 frontend<br>artifacts", "s3", 670, 810, "cd_lane", at="right",
          tf=["foundation/aws_s3_bucket.frontend_artifacts"])
    c.frame("deploy", "<b>deploy</b><br>record the release; deploy<br>when dev is running", "job", 820, 716, 230, 76,
            parent="cd_lane", tf=[CD, "file:scripts/deploy/environment.py"])
    c.use("oidc", 1110, 640, "cd_lane", label="IAM role via OIDC<br>assumed by every job", at="right")
    c.use("terraform", 1110, 730, "cd_lane", label="Terraform apply", at="right")
    c.new("dev_rollout", "migration tasks · ECS<br>rollout · SPA to CloudFront", "fargate", 1110, 830, "cd_lane",
          at="right", tf=[f"{DEV}/aws_ecs_cluster.main", "file:scripts/deploy/environment.py"])
    c.edge("repo_main", "select", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("select", "images", exit=(1, 0.3), entry=(0, 0.5))
    c.edge("select", "frontend", exit=(1, 0.7), entry=(0, 0.5))
    c.edge("images", "ecr", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("frontend", "artifacts", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("images", "deploy", exit=(0.5, 1), entry=(0, 0.3), points=((495, 739),))
    c.edge("frontend", "deploy", exit=(0.5, 0), entry=(0, 0.7), points=((495, 769),))
    c.edge("deploy", "oidc", "assume", exit=(1, 0.2), entry=(0, 0.5), points=((1080, 731), (1080, 664)))
    c.edge("deploy", "terraform", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("terraform", "dev_rollout", exit=(0.5, 1), entry=(0.5, 0))
    c.text("cd_notes", "A merge that changes only docs deploys nothing.<br>ZAP baseline (zap-baseline.yml) is a "
           "separate, manual scan of dev.", 1110, 600, 360, 36, font=12, parent="cd_lane")
    c.text("ops_note", "<b>Infrastructure Operations</b> (dev-environment.yml), run by hand: plan, apply, pause, "
           "resume or destroy dev, foundation or security, with the feature switches. It shares the "
           "shared-dev-lifecycle group, so it never runs alongside a deploy.", 130, 880, 900, 40, font=12,
           parent="cd_lane")
    return c


def d9() -> Canvas:
    c = Canvas("d9-uc04-no-single-point-of-failure",
               "D9 · UC-04: a client email becomes a case with no single point of failure",
               "Today's system on <b>main</b>. Every step has a second path; numbers follow an email in order and match the list.", 1500, 900)
    c.use("browser", 40, 96, None, label="Agent · CRM web app")
    c.use("cloudfront", 600, 96, None, label="<b>CloudFront + WAF</b> · global edge", at="right")
    c.frame("google", "Google", "external", 20, 560, 180, 150, external="Google APIs")
    c.gate("gmail_switch", "enable_case_gmail", 30, 592, 160, 108, parent="google")
    c.use("gmail", 86, 606, "gmail_switch", label="Gmail", size=40)
    c.frame("region", "Region ap-southeast-1 (Singapore)", "region", 230, 170, 800, 710, external="frame")
    c.frame("vpc", "VPC", "vpc", 250, 210, 560, 650, parent="region", tf=[f"{NET}/aws_vpc.main"])
    c.use("alb", 506, 232, "vpc", label="Internal ALB · nodes in both zones · health checks", at="right")
    c.frame("az_a", "Availability Zone A", "az", 270, 320, 260, 520, parent="vpc")
    c.frame("az_b", "Availability Zone B", "az", 550, 320, 260, 520, parent="vpc")
    c.use("case_service", 420, 372, "az_a", label="Case service task<br>+ keyword rules", at="left", new_id="case_a")
    c.use("case_service", 700, 372, "az_b", label="Case service task<br>+ keyword rules", at="left", new_id="case_b")
    c.use("nat_a", 296, 530, "az_a", label="NAT gateway A", size=44)
    c.use("bedrock_endpoint", 474, 530, "az_a", label="Bedrock<br>endpoint A", size=44, new_id="endpoint_a")
    c.use("bedrock_endpoint", 740, 530, "az_b", label="Bedrock<br>endpoint B", size=44, new_id="endpoint_b")
    c.use("nat_b", 600, 530, "az_b", label="NAT gateway B", size=44)
    c.use("aurora_writer", 420, 700, "az_a", label="Aurora writer")
    c.use("aurora_reader", 700, 700, "az_b", label="Aurora reader<br>promotion tier 1")
    c.gate("intake_switch", "enable_case_gmail", 846, 340, 174, 150, parent="region")
    c.use("case_intake", 896, 362, "intake_switch", label="case-intake SQS<br>+ DLQ after 5 tries")
    c.use("bedrock", 896, 530, "region", label="Bedrock · Nova Lite", size=48)
    c.frame("fallback", "<b>If Bedrock fails</b> or its breaker is open, the task sorts the email with keyword "
            "rules and flags the case for the Agent to confirm.", "scheduled", 846, 690, 170, 110, parent="region",
            style_extra="fontSize=12;fontStyle=0;whiteSpace=wrap;spacingLeft=8;spacingRight=8;spacingTop=8;align=left;")

    c.edge("browser", "cloudfront", "Fetch emails", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "case_a", exit=(0.3, 1), entry=(0.5, 0), points=((520, 304), (444, 304)))
    c.edge("alb", "case_b", exit=(0.7, 1), entry=(0.5, 0), points=((540, 304), (724, 304)))
    c.edge("case_b", "case_intake", "one message per email", kind="both", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("case_a", "nat_a", exit=(0.25, 1), entry=(0.5, 0), points=((432, 470), (318, 470)))
    c.edge("nat_a", "gmail", "read the email", exit=(0, 0.5), entry=(1, 0.5), points=((240, 552), (240, 632)))
    c.edge("case_a", "endpoint_a", exit=(0.75, 1), entry=(0.5, 0), points=((456, 470), (496, 470)))
    c.edge("case_b", "endpoint_b", exit=(0.75, 1), entry=(0.5, 0), points=((736, 470), (762, 470)))
    c.edge("case_b", "nat_b", exit=(0.25, 1), entry=(0.5, 0), points=((712, 470), (622, 470)))
    c.edge("endpoint_b", "bedrock", "sort the email", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("case_a", "aurora_writer", "save the case", kind="db", exit=(0.5, 1), entry=(0.5, 0), label_pos=0.75)
    c.edge("aurora_writer", "aurora_reader", "replication", kind="replication", exit=(1, 0.5), entry=(0, 0.5))
    for number, (x, y, parent) in enumerate([(654, 70, None), (476, 360, "az_a"), (948, 350, "intake_switch"),
                                             (160, 566, "google"), (944, 520, "region"), (476, 690, "az_a")], 1):
        c.items.append(Badge(id=f"badge{number}", label=str(number), x=x, y=y, parent=parent))

    bottom = _panel_list(c, "path", "Why no single failure stops a case", 1050, 70, 430, [
        "<b>Entry.</b> CloudFront and WAF run at the global edge. The internal ALB has nodes in both zones and "
        "sends requests only to tasks that pass its health check.",
        "<b>Case service.</b> 2 to 10 tasks across both zones; ECS replaces a failed one. Any task can take any "
        "email, because the state is in the queue and Aurora, not in the task.",
        "<b>Intake queue.</b> Each email is one SQS message, stored across zones. If a task dies mid-email, the "
        "message reappears for another task; after 5 failed tries it moves to the dead-letter queue and raises "
        "an alarm, so no email is lost silently.",
        "<b>Gmail.</b> The task reads the email over the NAT gateway in its own zone.",
        "<b>Bedrock, the would-be single point of failure.</b> Reached through an endpoint interface in each "
        "zone. If it still fails, keyword rules in the task sort the email and the case is flagged for the "
        "Agent. Demonstrated with model access denied: both test emails became cases in 190 and 210 s.",
        "<b>Aurora.</b> The writer saves the case; if it fails, Aurora promotes the reader in the other zone "
        "and the services reconnect through the same endpoint.",
    ], footer="<b>UC-04 target:</b> every client email becomes a case within 300 s, with or without Bedrock.<br>"
              "<b>Accepted dependency:</b> Gmail is Google's service. If it is down, emails wait in the mailbox "
              "and are fetched at the next sync; none are lost.")
    c.legend(1050, bottom + 16, 430, rows=[("sync", "request (sync)"), ("both", "send and receive (queue)"),
                                          ("db", "database access"), ("replication", "replication")])
    return c


ALL = [d7, d8, d9, d10]

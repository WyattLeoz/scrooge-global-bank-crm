"""D1–D6: one AWS view per brief feature, drawn from D0's elements.

Each view shows only what the feature uses. The numbers on its arrows are the steps of the feature's main
sequence diagram (docs/architecture/features/feature-<n>-*.md); the steps panel lists them. Every API call
also follows the shared flows S0a (token and authorization check) and S0b (audit), which are not repeated.
"""
from __future__ import annotations

from solution_model import DEV, NOTETAKER
from views import Canvas

SUBTITLE = ("Today's system on <b>main</b>, with the optional parts switched on. "
            "Numbers are the steps of the main sequence diagram.")

# Columns and rows shared by the views, so they read alike.
C0, C1, C2, C3, C4, C5 = 20, 150, 330, 520, 710, 900
R0, R1, R2, R3, R4 = 110, 270, 440, 610, 770


def d1() -> Canvas:
    c = Canvas("d1-user-management", "D1 · Feature 1: User Management", SUBTITLE, 1500, 790)
    c.new("staff", "New staff<br>member", "user", C1, R0, None, external="people", at="left")
    c.use("admins", C0, R1, None, label="Admin")
    c.use("browser", C1, R1, None, label="CRM web app")
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 240, 64, 800, 700)
    c.use("cognito", C3 + 40, R0 + 10, "cloud", label="<b>Amazon Cognito</b><br>TOTP MFA required", at="top")
    c.use("pre_token", C4 + 50, R0 + 10, "cloud", label="pre-token<br>Lambda", at="right")
    c.use("cloudfront", C2, R1, "cloud", label="<b>CloudFront + WAF</b>", at="top")
    c.use("sign_in_events", C4 + 50, R1 + 10, "cloud", label="sign-in-events<br>Lambda", at="right")
    c.frame("vpc", "VPC", "vpc", 300, 390, 420, 320, parent="cloud", tf=["modules/network/aws_vpc.main"])
    c.use("alb", C2, R2, "vpc", label="Internal ALB")
    c.use("user_management", C3 + 40, R2, "vpc", label="")
    c.text("um_label", "<b>User</b><br><b>Management</b>", C3 + 94, R2 - 40, 104, 36,
           parent="vpc")
    c.use("aurora_writer", C3 + 40, R3 + 10, "vpc", label="Aurora PostgreSQL<br>user_management")
    c.use("sign_in_queue", C4 + 50, R2, "cloud", label="sign-in queue<br>SQS + DLQ", at="right")
    c.frame("audit", "Audit trail · S0b", "event", 745, 585, 280, 150, parent="cloud")
    c.use("bus", C4 + 50, R3 + 30, "audit", label="EventBridge")
    c.use("audit_table", C5, R3 + 30, "audit", label="DynamoDB<br>audit table")

    c.edge("admins", "browser", "1", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("staff", "browser", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("browser", "cloudfront", "2 · 12 · 15", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", "3", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "user_management", "3", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cognito", "7 – 9 · 11", kind="both", exit=(1, 0.25), entry=(0, 0.75),
           points=((250, 282), (250, 166)), label_pos=0.3)
    c.edge("cognito", "staff", "6 · invitation email", exit=(0, 0.25), entry=(1, 0.25), label_pos=0.1)
    c.edge("cognito", "pre_token", "10", exit=(1, 0.25), entry=(0, 0.25))
    c.edge("user_management", "cognito", "5 · 13", exit=(0.25, 0), entry=(0.25, 1), label_pos=0.2)
    c.edge("cognito", "sign_in_events", "failed sign-in log", kind="async", exit=(1, 0.75), entry=(0, 0.5),
           points=((700, 166), (700, 304)), label_pos=0.1)
    c.edge("sign_in_events", "sign_in_queue", kind="async", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("sign_in_queue", "user_management", "LOGIN_FAILED", kind="async", exit=(0, 0.5), entry=(1, 0.5))
    c.edge("user_management", "aurora_writer", "users · sessions", kind="db", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("user_management", "bus", "4 · 14 · 16", kind="async", exit=(1, 0.85), entry=(0, 0.5),
           points=((735, 481), (735, 664)), label_pos=0.15)
    c.edge("bus", "audit_table", kind="async", exit=(1, 0.5), entry=(0, 0.5))

    c.steps(1060, 64, 420, ("f1-invite-send-email", "f1-first-sign-in"), "feature-1-user-management.md", [
        "Admin invites a user (name, email, role).",
        "POST /api/v1/users through CloudFront and WAF.",
        "The internal ALB forwards it to User Management.",
        "USER_CREATED goes to the audit trail.",
        "AdminCreateUser in Cognito.",
        "Cognito emails the invitation (its own sender).",
        "The new user signs in: USER_PASSWORD_AUTH.",
        "Cognito asks for a new password, then MFA setup.",
        "The user registers a TOTP app.",
        "The pre-token Lambda adds the API scopes.",
        "Cognito returns access and refresh tokens.",
        "POST /api/v1/me/onboarding-completions.",
        "User Management checks Cognito: password, TOTP.",
        "USER_ONBOARDING_COMPLETED audited.",
        "First protected request, e.g. GET /api/v1/me.",
        "The CRM session opens: LOGIN_SUCCEEDED.",
    ], cuts=(6,), notes="Unnumbered arrows: a failed sign-in (f1-failed-sign-in) goes from the Cognito log to "
             "User Management through the sign-in-events Lambda and queue.")
    c.legend(1060, c.steps_bottom + 16, 420)
    return c


def d2() -> Canvas:
    c = Canvas("d2-client-profile", "D2 · Feature 2: Client Profile Management", SUBTITLE, 1520, 900)
    c.use("clients", C1, R0, None, label="Bank client<br>onboarding page", at="left")
    c.use("agents", C0, R1, None, label="Agent")
    c.use("browser", C1, R1, None, label="CRM web app")
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 240, 64, 840, 820)
    c.use("ses", C3, R0, "cloud", label="Amazon SES", at="right")
    c.use("cloudfront", C2, R1, "cloud", label="<b>CloudFront</b><br><b>+ WAF</b>", at="right")
    c.frame("vpc", "VPC", "vpc", 300, 390, 400, 340, parent="cloud", tf=["modules/network/aws_vpc.main"])
    c.use("alb", C2, R2, "vpc", label="Internal ALB")
    c.use("client_management", C3, R2, "vpc", label="")
    c.text("cm_label", "<b>Client</b><br><b>Management</b>", C3 + 54, R2 - 44, 110, 38, parent="vpc")
    c.use("aurora_writer", C3, R3, "vpc", label="Aurora PostgreSQL<br>client_management")
    c.use("documents", 740, R2, "cloud", label="S3 documents<br>onboarding/")
    c.use("document_reads", 740, R3, "cloud", label="document-reads<br>SQS + DLQ")
    c.use("document_readings", 740, R4, "cloud", label="client-onboarding-<br>readings SQS")
    c.use("document_reader", 930, R3, "cloud", label="document-<br>reader<br>Lambda", at="right")
    c.use("bedrock", 930, R2, "cloud", label="Bedrock<br>Nova Pro", at="right")

    c.edge("agents", "browser", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cloudfront", "1 · 3", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", "1 · 3 · 7", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "client_management", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("client_management", "ses", "5", exit=(0.5, 0), entry=(0.5, 1))
    c.edge("ses", "clients", "6 · link, 48 h", exit=(0, 0.25), entry=(1, 0.25))
    c.edge("clients", "cloudfront", "7 · upload", exit=(1, 0.75), entry=(0.5, 0), points=((354, 146),),
           label_pos=-0.4)
    c.edge("client_management", "aurora_writer", "2 · 4 · 15", kind="db", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("client_management", "documents", "8", exit=(1, 0.25), entry=(0, 0.25))
    c.edge("client_management", "document_reads", "9", kind="async", exit=(1, 0.6), entry=(0, 0.5),
           points=((660, 469), (660, 634)))
    c.edge("client_management", "document_readings", "14 · poll", kind="async", exit=(1, 0.9), entry=(0, 0.5),
           points=((630, 483), (630, 794)), label_pos=0.6)
    c.edge("document_reads", "document_reader", "10", kind="async", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("document_reader", "documents", "11", exit=(0.5, 0), entry=(1, 0.5), points=((954, 520), (870, 520),
           (870, 464)), label_pos=0.5)
    c.edge("document_reader", "bedrock", "12", exit=(0.85, 0), entry=(0.85, 1))
    c.edge("document_reader", "document_readings", "13", kind="async", exit=(0.5, 1), entry=(1, 0.5),
           points=((954, 794),))

    c.steps(1100, 64, 400, ("f2-create-and-send-link", "f2-upload-read-verify"), "feature-2-client-profile.md", [
        "Agent creates the client: POST /api/v1/clients.",
        "Saved; NRIC encrypted and hashed; outbox rows.",
        "Agent asks for a verification link.",
        "Token hash saved; PENDING_SUBMISSION.",
        "SES emails the portal link.",
        "The client gets the link (valid 48 h).",
        "The client uploads an ID and proof of address.",
        "Files stored under onboarding/ (KMS).",
        "One read request per file.",
        "SQS delivers it to the Lambda.",
        "The Lambda gets the file.",
        "Nova Pro extracts the fields and NRIC/FIN.",
        "The reading goes to the readings queue.",
        "Client Management polls every 5 s.",
        "NRIC hash compared, checks run: verified or review.",
    ], cuts=(6,), notes="CLIENT_VERIFIED is audited through S0b. Delete, with its refusal while "
             "accounts are active, is a separate diagram on the page.")
    c.legend(1100, c.steps_bottom + 16, 400)
    return c


def d3() -> Canvas:
    c = Canvas("d3-transactions", "D3 · Feature 3: Bank Account Transactions", SUBTITLE, 1520, 900)
    c.use("admins", C0, R1, None, label="Admin or Agent")
    c.use("browser", C1, R1, None, label="CRM web app")
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 240, 64, 860, 820)
    c.use("cloudfront", C2, R1, "cloud", label="<b>CloudFront + WAF</b>", at="top")
    c.new("import_schedule", "EventBridge Scheduler<br>every 5 min", "scheduler", C4, R0 + 20, "cloud",
          tf=[f"{DEV}/aws_scheduler_schedule.transaction_import"], at="left")
    c.frame("vpc", "VPC", "vpc", 300, 390, 520, 390, parent="cloud", tf=["modules/network/aws_vpc.main"])
    c.use("alb", C2, R2, "vpc", label="Internal ALB")
    c.use("client_management", C3, R2, "vpc", label="<b>Client Management</b><br>service", at="top")
    c.use("valkey_primary", C2, R3, "vpc", label="Valkey<br>page cache", size=44)
    c.use("aurora_reader", C4, 706, "vpc", label="Aurora reader", size=44)
    c.use("transaction_import", C4, R2, "vpc", label="transaction<br>import task", at="left")
    c.use("aurora_writer", C4, R3, "vpc", label="Aurora writer<br>client_management")
    c.use("bus", C3 - 12, R4 + 30, "cloud", label="EventBridge bus<br>→ audit trail (S0b)", at="right")
    c.frame("core_banking", "Outside the CRM boundary", "boundary", 850, 90, 230, 470, parent="cloud")
    c.gate("simulator_switch", "enable_transaction_simulator", 862, 118, 206, 250, parent="core_banking")
    c.frame("bank_vpc", "Bank VPC · not peered", "vpc", 870, 124, 190, 220, parent="simulator_switch",
            tf=[f"{DEV}/aws_vpc.bank"], style_extra="fontSize=11;")
    c.use("simulator", 884, R0 + 84, "bank_vpc", label="core banking<br>simulator", size=40, at="top")
    c.use("bank_upload", 994, R0 + 84, "bank_vpc", label="upload page<br>(scenarios)", size=40, at="top")
    c.new("bank_igw", "own internet<br>gateway", "igw", 886, R0 + 176, "bank_vpc", size=36, at="right",
          tf=[f"{DEV}/aws_internet_gateway.bank"])
    c.use("bank_files", C5, R2, "core_banking", label="S3 bank-files<br>inbound/ · processing/<br>processed/ · failed/")

    c.edge("admins", "browser", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cloudfront", "views", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "client_management", "import runs ·<br>transactions", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("simulator", "bank_igw", kind="async", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("bank_igw", "bank_files", "1 · CSV<br>over HTTPS", kind="async", exit=(0.5, 1), entry=(0.25, 0),
           points=((904, 420),), label_pos=-0.55)
    c.edge("bank_upload", "bank_files", "1 · a person's CSV<br>(browser to S3)", kind="async", exit=(0.5, 1),
           entry=(0.75, 0), points=((1014, 420), (936, 420)), label_pos=0.35)
    c.edge("import_schedule", "transaction_import", "2", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("transaction_import", "bank_files", "4 · 6 · 7 · 10", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("transaction_import", "aurora_writer", "3 · 5 · 8 · 9 · 11", kind="db", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("client_management", "aurora_writer", "12", kind="db", exit=(0.75, 1), entry=(0, 0.5),
           points=((556, 634),))
    c.edge("client_management", "bus", "13", kind="async", exit=(0.25, 1), entry=(0.5, 0))
    c.edge("client_management", "valkey_primary", "pages", kind="cache", exit=(0, 0.9), entry=(1, 0.5),
           points=((440, 483), (440, 632)))
    c.edge("client_management", "aurora_reader", "on a miss", kind="db", exit=(0.5, 1), entry=(0, 0.5),
           points=((544, 728),), label_pos=0.6)

    c.steps(1120, 64, 380, "f3-bank-file-to-transactions", "feature-3-transactions.md", [
        "Core banking puts a CSV in inbound/.",
        "The scheduler starts the import task.",
        "Take the import lock.",
        "List inbound/ in name order.",
        "Save the RUNNING run + start audit intent.",
        "Claim the file: move to processing/.",
        "Read it; verify its SHA-256.",
        "Per chunk: upsert rows, save rejections.",
        "Complete the run + its audit intent.",
        "Move to processed/ (or failed/).",
        "Release the lock; the task exits.",
        "The service reads the import audit outbox.",
        "It sends the audit events (S0b).",
    ], notes="Core banking is the simulator, a person on the bank's upload page (it signs a 5-minute link; "
             "the browser puts the file), or the demo seed's history files. "
             "Unnumbered arrows: the Import runs page, and an account's transactions, read from the Valkey "
             "page cache or, on a miss, the Aurora reader. Each import run clears the cache. A partly "
             "successful run is audited as PARTIALLY_SUCCESSFUL.")
    c.legend(1120, c.steps_bottom + 16, 380)
    return c


def d4() -> Canvas:
    c = Canvas("d4-smart-case-desk", "D4 · Feature 4: Smart Case Desk", SUBTITLE, 1480, 900)
    c.use("agents", C0, R1, None, label="Agent")
    c.use("browser", C1, R1, None, label="CRM web app")
    c.frame("google", "Google", "external", 20, 660, 200, 160, external="Google APIs")
    c.gate("gmail_switch", "enable_case_gmail", 30, 692, 180, 118, parent="google")
    c.use("gmail", 50, 712, "gmail_switch", label="Gmail", size=40)
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 240, 64, 790, 820)
    c.use("cloudfront", C2, R1, "cloud", label="<b>CloudFront + WAF</b>", at="top")
    c.use("bedrock", C4, R1, "cloud", label="Bedrock<br>Nova Lite<br>Nova Pro", at="left")
    c.frame("vpc", "VPC", "vpc", 300, 390, 370, 316, parent="cloud", tf=["modules/network/aws_vpc.main"])
    c.use("alb", C2, R2, "vpc", label="Internal ALB")
    c.use("case_service", C3, R2, "vpc", label="")
    c.text("case_label", "<b>Case service</b>", 560, 404, 100, 20, parent="vpc")
    c.use("client_management", C3, R3, "vpc", label="Client Management")
    c.use("documents", C4, R3, "cloud", label="S3 documents<br>cases/")
    c.use("document_reads", C5, R3, "cloud", label="document-reads", at="top")
    c.use("document_reader", C5, R4, "cloud", label="document-reader<br>Lambda")
    c.use("document_readings", C4, R4, "cloud", label="document-readings<br>SQS")
    c.gate("intake_switch", "enable_case_gmail", 420, 236, 170, 96, parent="cloud")
    c.use("case_intake", 524, 252, "intake_switch", label="case-intake<br>SQS + DLQ", at="left")

    c.edge("agents", "browser", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cloudfront", "1 · 15 · 18", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", "2", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "case_service", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("case_service", "case_intake", "5 · 6", kind="both", exit=(0.5, 0), entry=(0.5, 1))
    c.edge("case_service", "client_management", "3 · 16", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("case_service", "gmail", "4 · 7 · 19 · over NAT", exit=(0, 0.8), entry=(1, 0.5),
           points=((470, 478), (470, 732)), label_pos=0.55)
    c.edge("case_service", "bedrock", "8 · 17", exit=(1, 0.25), entry=(0.5, 1), points=((734, 452),))
    c.edge("case_service", "documents", "9", exit=(1, 0.7), entry=(0.5, 0), points=((734, 474),))
    c.edge("documents", "document_reads", "10", kind="async", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("document_reads", "document_reader", "11", kind="async", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("document_reader", "bedrock", "12", exit=(1, 0.5), entry=(1, 0.5), points=((990, 794), (990, 294)))
    c.edge("document_reader", "document_readings", "13", kind="async", exit=(0, 0.5), entry=(1, 0.5))
    c.edge("case_service", "document_readings", "14 · poll", kind="async", exit=(1, 0.9), entry=(0, 0.5),
           points=((640, 483), (640, 794)), label_pos=0.7)

    c.steps(1050, 64, 410, ("f4-email-to-case", "f4-attachment-read", "f4-draft-and-send"), "feature-4-smart-case-desk.md", [
        "Agent clicks Fetch emails (or the 5-min sync).",
        "POST /api/v1/mailbox/fetch to the case service.",
        "It lists the Agent's clients.",
        "It searches Gmail for new messages.",
        "One message per email to case-intake.",
        "The intake worker takes the message.",
        "It reads the email from Gmail.",
        "Nova Lite sorts it (keyword fallback).",
        "An attachment is stored under cases/.",
        "S3 event to the document-reads queue.",
        "SQS delivers it to the Lambda.",
        "Nova Pro reads the document.",
        "The result goes to document-readings.",
        "The case service polls the readings.",
        "Agent asks for a draft reply.",
        "Profile, accounts, transactions.",
        "Nova Lite writes the draft; code checks it.",
        "Agent sends the edited reply.",
        "Sent in the client's Gmail thread.",
    ], cuts=(8, 14), notes="The case service reaches Bedrock through its VPC endpoint and Gmail over the NAT gateways; the "
             "Lambda calls Bedrock directly. Case changes, "
             "drafts and connections are audited through S0b.")
    c.legend(1050, c.steps_bottom + 16, 410)
    return c


def d5() -> Canvas:
    c = Canvas("d5-client-memory", "D5 · Feature 5: Client Memory", SUBTITLE, 1500, 920)
    c.use("agents", C0, R1, None, label="Agent")
    c.use("browser", C1, R1, None, label="CRM web app")
    c.frame("google", "Google", "external", 20, 620, 200, 260, external="Google APIs")
    c.gate("calendar_switch", "enable_case_gmail", 30, 652, 180, 104, parent="google")
    c.use("calendar", 50, 664, "calendar_switch", label="Calendar", size=36)
    c.gate("meet_switch", "enable_notetaker", 30, 766, 180, 104, parent="google", gate_removed_in_pr=NOTETAKER,
           label_after={NOTETAKER: "enable_notetaker · on"})
    c.use("meet", 50, 778, "meet_switch", label="Google Meet", size=36)
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 240, 64, 820, 840)
    c.use("transcribe", C5, R0, "cloud", label="Amazon Transcribe", at="top")
    c.use("cloudfront", C2, R1, "cloud", label="<b>CloudFront + WAF</b>", at="top")
    c.use("bus", C3, R1, "cloud", label="EventBridge<br>audit (S0b)", at="top")
    c.use("bedrock", C4, R1, "cloud", label="Bedrock", at="right")
    c.frame("vpc", "VPC", "vpc", 300, 390, 720, 360, parent="cloud", tf=["modules/network/aws_vpc.main"])
    c.use("alb", C2, R2, "vpc", label="Internal<br>ALB", at="left")
    c.use("case_service", C3, R2, "vpc", label="")
    c.text("case_label", "<b>Case service</b>", 574, 404, 110, 20, parent="vpc")
    c.use("client_management", C3, R3, "vpc", label="Client<br>Management")
    c.use("engagement_outreach", 740, R2, "vpc", label="<b>Engagement &amp;<br>Outreach</b>", at="right")
    c.gate("notetaker_switch", "enable_notetaker", 680, 560, 330, 170, parent="vpc", label="enable_notetaker · preview",
           gate_removed_in_pr=NOTETAKER, label_after={NOTETAKER: "enable_notetaker · on by default · preview"})
    c.use("vexa", C4, R3 - 10, "notetaker_switch", label="Vexa bot host", at="bottom")
    c.use("notetaker_transcription", C5, R3 - 10, "notetaker_switch", label="notetaker-<br>transcription")

    c.edge("agents", "browser", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cloudfront", "1 · 7 · 13 – 16", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", "2 · 17", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "case_service", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("alb", "client_management", "14", exit=(0.5, 1), entry=(0, 0.5), points=((354, 634),))
    c.edge("alb", "engagement_outreach", exit=(0.9, 0), entry=(0.5, 0), points=((373, 428), (764, 428)))
    c.edge("engagement_outreach", "client_management", "18 – 21", kind="both", exit=(0.5, 1), entry=(0.8, 0),
           points=((764, 560), (558, 560)), label_pos=-0.25)
    c.edge("engagement_outreach", "case_service", "22 · 23", kind="both", exit=(0, 0.5), entry=(1, 0.5))
    c.edge("browser", "transcribe", "5 · 6 · speech, straight from the browser", kind="both", exit=(0.5, 0),
           entry=(0, 0.5), points=((174, 134),), label_pos=0.2)
    c.edge("case_service", "client_management", "3", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("case_service", "bus", "11", kind="async", exit=(0.5, 0), entry=(0.5, 1))
    c.edge("case_service", "bedrock", "8 · 9", kind="both", exit=(1, 0.25), entry=(0.5, 1),
           points=((700, 452), (700, 360), (734, 360)), label_pos=-0.4)
    c.edge("case_service", "vexa", "consent → bot", exit=(1, 0.75), entry=(0, 0.5), points=((640, 476), (640, 624)),
           label_pos=0.6)
    c.edge("vexa", "notetaker_transcription", "audio", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("notetaker_transcription", "transcribe", exit=(0.5, 0), entry=(0.5, 1))
    c.edge("vexa", "meet", "joins the call", exit=(0.5, 1), entry=(1, 0.5), points=((734, 796),), label_pos=0.6)
    c.edge("case_service", "calendar", "brief", exit=(0, 0.85), entry=(1, 0.5), points=((450, 481), (450, 682)),
           label_pos=0.6)

    c.steps(1080, 64, 400, "f5-debrief-by-speech", "feature-5-client-memory.md", [
        "Agent starts a debrief.",
        "Forwarded to the case service.",
        "It checks the client is the Agent's.",
        "It returns a signed Transcribe address.",
        "The browser streams the microphone.",
        "Transcribe returns the words.",
        "The browser sends the edited text.",
        "The case service asks Bedrock.",
        "Moments, promises and issues come back.",
        "No usable answer: 503 or 422.",
        "CASE_CLIENT_MEMORY_READ, no text.",
        "Checked suggestions with their quotes.",
        "The debrief prompt is answered.",
        "Kept notes saved as client notes.",
        "A case opens only when the Agent asks.",
    ], notes="Steps 1 to 15 are part 1, the debrief; steps 16 to 24 are part 2, the Follow-ups board. Replies 4, "
             "10, 12 and 24 return the way the request came. Unnumbered: the pre-meeting brief (Calendar) and "
             "the notetaker, still a <b>preview</b> until a real Google Meet call is tried.",
       then=(("f5-follow-ups-board", [
           "The Agent opens the Follow-ups page.",
           "Forwarded to Engagement &amp; Outreach.",
           "It reads the Agent's clients.",
           "The clients come back.",
           "It reads the clients' reminders.",
           "The reminders come back.",
           "It reads the Agent's cases.",
           "The cases come back.",
           "The board, with its own callbacks added.",
       ]),))
    c.legend(1080, c.steps_bottom + 16, 400)
    return c


def d6() -> Canvas:
    c = Canvas("d6-ask-the-lake", "D6 · Feature 6: Ask the Lake", SUBTITLE, 1540, 920)
    c.use("admins", C0, R1, None, label="Admin")
    c.use("browser", C1, R1, None, label="CRM web app")
    c.frame("cloud", "AWS Cloud · ap-southeast-1", "aws_cloud", 240, 64, 880, 840)
    c.use("cloudfront", C2, R1, "cloud", label="<b>CloudFront + WAF</b>", at="top")
    c.use("bedrock", C3, R1, "cloud", label="Bedrock · Kimi K3", at="top")
    c.gate("schedule_switch", "enable_lake", 690, 236, 200, 110, parent="cloud")
    c.new("lake_schedule", "Scheduler<br>every 15 min", "scheduler", C4, R1 - 14, "schedule_switch",
          tf=[f"{DEV}/aws_scheduler_schedule.lake_export"], at="right")
    c.gate("answers_switch", "enable_lake", 890, 80, 220, 110, parent="cloud")
    c.use("lake_table", 910, R0 - 14, "answers_switch", label="lake-agent table<br>DynamoDB", at="right")
    c.frame("vpc", "VPC", "vpc", 300, 390, 560, 440, parent="cloud", tf=["modules/network/aws_vpc.main"])
    c.use("alb", C2, R2, "vpc", label="Internal ALB")
    c.gate("ecs_switch", "enable_lake", 460, 404, 380, 320, parent="vpc")
    c.use("lake_agent", C3, R2, "ecs_switch", label="")
    c.text("agent_label", "<b>lake-agent</b>", 410 + 164, 404 + 6, 100, 20, parent="ecs_switch")
    c.use("lake_judge", C3, R3, "ecs_switch", label="lake judge<br>02:00 daily")
    c.use("lake_export", C4, R3, "ecs_switch", label="lake export", at="left")
    c.use("aurora_reader", C4, R4 - 10, "vpc", label="Aurora reader<br>endpoint", at="left")
    c.gate("data_switch", "enable_lake", 890, 560, 220, 300, parent="cloud", label="enable_lake · lake data")
    c.use("s3_tables", 910, R3, "data_switch", label="S3 Tables<br>Iceberg", at="right")
    c.use("glue", 910, R4 - 10, "data_switch", label="Glue", size=40)
    c.use("athena", 1010, R4 - 10, "data_switch", label="Athena", size=40)

    c.edge("admins", "browser", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("browser", "cloudfront", "6 · 13", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("cloudfront", "alb", "7 · 14", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("alb", "lake_agent", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("lake_schedule", "lake_export", "1", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("lake_export", "aurora_reader", "2 · 3", kind="db", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("lake_export", "s3_tables", "4", exit=(1, 0.5), entry=(0, 0.5))
    c.edge("lake_agent", "s3_tables", "5", exit=(1, 0.75), entry=(0.5, 0), points=((934, 476),), label_pos=0.6)
    c.edge("lake_agent", "lake_table", "8 · 12 · 15", exit=(1, 0.25), entry=(0, 0.5), points=((640, 452), (640, 110)),
           label_pos=0.2)
    c.edge("lake_agent", "bedrock", "10 · 11", kind="both", exit=(0.5, 0), entry=(0.5, 1))
    c.edge("s3_tables", "glue", "catalog", kind="association", exit=(0.5, 1), entry=(0.5, 0))
    c.edge("glue", "athena", kind="association", exit=(1, 0.5), entry=(0, 0.5))

    c.steps(1140, 64, 380, ("f6-export", "f6-ask"), "feature-6-ask-the-lake.md", [
        "The scheduler starts the export task.",
        "It reads as crm_lake_reader.",
        "Changed rows or whole tables.",
        "Iceberg snapshots and export_runs.",
        "The agent reloads after a new export.",
        "Admin asks: POST /api/v1/lake/ask.",
        "Forwarded to the lake agent.",
        "Job saved as running.",
        "202 with the job id.",
        "Kimi K3 with the run_sql tool.",
        "SQL to run, or the answer.",
        "Job done; answer remembered.",
        "The page polls every 1.5 s.",
        "Forwarded to the lake agent.",
        "It reads the job.",
        "200: the answer and its SQL.",
    ], cuts=(5,), notes="Replies 9 and 16 return the way the request "
             "came. SQL runs in DuckDB over the agent's in-memory copy; Glue and Athena are for ad-hoc "
             "queries.<br>Questions, ratings, triage and export runs go to the central audit trail (S0b) "
             "with IDs and counts only. Answers cover this deployment's legal entity only.")
    c.legend(1140, c.steps_bottom + 16, 380)
    return c


ALL = [d1, d2, d3, d4, d5, d6]

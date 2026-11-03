"""Styles copied from the team's original diagram (docs/architecture/diagrams/source/original.drawio):
the AWS 2025 icon set (mxgraph.aws4), its category colours, group frames, arrows, legend and step badges.

Logos that are not AWS icons (GitHub, GitHub Actions, Trivy, Terraform, Gmail, Google Calendar) are the
embedded images of that file, read from it by cell, so this module holds no image data of its own except
a small Google Meet glyph the original did not have.
"""
from __future__ import annotations

import base64
import re
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ORIGINAL = ROOT / "docs/architecture/diagrams/source/original.drawio"

# Original cell id suffix → logo name.
_ORIGINAL_IMAGES = {
    "tqeT-3": "github", "tqeT-4": "github_actions", "tqeT-5": "trivy", "tqeT-6": "terraform",
    "qeT-92": "gmail", "qeT-93": "google_calendar", "qeT-94": "zoom",
}

_MEET_SVG = (
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48">'
    '<rect x="4" y="12" width="28" height="24" rx="4" fill="#00832D"/>'
    '<path d="M32 21l12-8v22l-12-8z" fill="#00AC47"/>'
    '<rect x="4" y="12" width="10" height="10" fill="#2684FC"/>'
    '<rect x="4" y="26" width="10" height="10" fill="#FFBA00"/></svg>'
)


def _load_images() -> dict[str, str]:
    images = {"google_meet": "data:image/svg+xml," + base64.b64encode(_MEET_SVG.encode()).decode()}
    if not ORIGINAL.exists():
        return images
    # The repository's own checked-in diagram, never outside input.
    # nosemgrep: python.lang.security.use-defused-xml-parse.use-defused-xml-parse
    for cell in ET.parse(ORIGINAL).getroot().iter("mxCell"):
        for suffix, name in _ORIGINAL_IMAGES.items():
            if (cell.get("id") or "").endswith(suffix):
                found = re.search(r"image=(data:[^;]*)", cell.get("style") or "")
                if found:
                    # draw.io's style syntax has no escaping, so the data URI stays as stored.
                    images[name] = found.group(1)
    return images


IMAGES = _load_images()

# AWS 2025 category colours, as in the original.
COMPUTE, STORAGE, DATABASE, NETWORK, SECURITY, INTEGRATION, ML, PEOPLE = (
    "#ED7100", "#7AA116", "#C925D1", "#8C4FFF", "#DD344C", "#E7157B", "#01A88D", "#232F3D")

# name → (resIcon, fill) drawn as mxgraph.aws4.resourceIcon.
RESOURCE_ICONS = {
    "fargate": ("fargate", COMPUTE), "lambda": ("lambda", COMPUTE), "ecr": ("ecr", COMPUTE),
    "ec2": ("ec2", COMPUTE), "s3": ("s3", STORAGE), "backup": ("backup", STORAGE),
    "aurora": ("aurora", DATABASE), "elasticache": ("elasticache", DATABASE),
    "dynamodb": ("dynamodb", DATABASE), "cloudfront": ("cloudfront", NETWORK),
    "cloud_map": ("cloud_map", NETWORK), "athena": ("athena", NETWORK), "glue": ("glue", NETWORK),
    "cognito": ("cognito", SECURITY), "waf": ("waf", SECURITY), "shield": ("shield", SECURITY),
    "iam": ("identity_and_access_management", SECURITY), "kms": ("key_management_service", SECURITY),
    "secrets": ("secrets_manager", SECURITY), "guardduty": ("guardduty", SECURITY),
    "ses": ("simple_email_service", SECURITY), "acm": ("certificate_manager_3", SECURITY), "route_53": ("route_53", NETWORK), "sqs": ("sqs", INTEGRATION), "sns": ("sns", INTEGRATION),
    "eventbridge": ("eventbridge", INTEGRATION), "cloudwatch": ("cloudwatch_2", INTEGRATION),
    "cloudtrail": ("cloudtrail", INTEGRATION), "ssm": ("systems_manager", INTEGRATION),
    "bedrock": ("bedrock", ML), "transcribe": ("transcribe", ML), "textract": ("textract", ML), "budgets": ("budgets", STORAGE),
}

# name → (shape, fill) drawn as a bare mxgraph.aws4 shape.
SHAPE_ICONS = {
    "users": ("users", PEOPLE), "user": ("user", PEOPLE), "client": ("client", PEOPLE),
    "corporate": ("corporate_data_center", PEOPLE), "nat": ("nat_gateway", NETWORK),
    "igw": ("internet_gateway", NETWORK), "alb": ("application_load_balancer", NETWORK),
    "endpoint": ("endpoints", NETWORK), "scheduler": ("eventbridge_scheduler", INTEGRATION),
}

LABEL_AT = {
    "bottom": "verticalLabelPosition=bottom;verticalAlign=top;align=center;labelPosition=center;",
    "top": "verticalLabelPosition=top;verticalAlign=bottom;align=center;labelPosition=center;",
    "right": "labelPosition=right;verticalLabelPosition=middle;align=left;verticalAlign=middle;spacingLeft=6;",
    "left": "labelPosition=left;verticalLabelPosition=middle;align=right;verticalAlign=middle;spacingRight=6;",
}


def icon_style(icon: str, label_at: str, font_size: int) -> str:
    common = f"sketch=0;outlineConnect=0;fontColor=#232F3E;html=1;fontSize={font_size};fontStyle=0;aspect=fixed;"
    where = LABEL_AT[label_at]
    if icon in RESOURCE_ICONS:
        res, fill = RESOURCE_ICONS[icon]
        return (f"{common}fillColor={fill};strokeColor=#ffffff;dashed=0;shape=mxgraph.aws4.resourceIcon;"
                f"resIcon=mxgraph.aws4.{res};{where}")
    if icon in SHAPE_ICONS:
        shape, fill = SHAPE_ICONS[icon]
        return (f"{common}gradientColor=none;fillColor={fill};strokeColor=none;dashed=0;pointerEvents=1;"
                f"shape=mxgraph.aws4.{shape};labelBackgroundColor=none;{where}")
    if icon in IMAGES:
        return f"shape=image;html=1;imageAspect=0;aspect=fixed;fontSize={font_size};fontColor=#232F3E;image={IMAGES[icon]};{where}"
    raise KeyError(f"unknown icon {icon!r}")


def label_style(font_size: int, align: str) -> str:
    return (f"text;html=1;whiteSpace=wrap;align={align};verticalAlign=top;fontSize={font_size};"
            "fontColor=#232F3E;strokeColor=none;fillColor=none;")


_CONTAINER = "container=1;pointerEvents=0;collapsible=0;recursiveResize=0;html=1;whiteSpace=wrap;"
_AWS_GROUP = "points=[];outlineConnect=0;gradientColor=none;fontSize=13;fontStyle=0;shape=mxgraph.aws4.group;verticalAlign=top;align=left;spacingLeft=30;" + _CONTAINER


def _dashed_panel(stroke: str, font: str, align: str = "left") -> str:
    return (f"rounded=1;arcSize=3;fillColor=#FFFFFF;strokeColor={stroke};dashed=1;verticalAlign=top;"
            f"align={align};spacingLeft=10;spacingRight=10;spacingTop=4;fontSize=13;fontStyle=1;fontColor={font};" + _CONTAINER)


GROUP_STYLES = {
    "aws_cloud": _AWS_GROUP + "grIcon=mxgraph.aws4.group_aws_cloud_alt;strokeColor=#232F3E;fillColor=none;fontColor=#232F3E;dashed=0;",
    "region": _AWS_GROUP + "grIcon=mxgraph.aws4.group_region;strokeColor=#00A4A6;fillColor=none;fontColor=#147EBA;dashed=1;",
    "vpc": _AWS_GROUP + "grIcon=mxgraph.aws4.group_vpc2;strokeColor=#8C4FFF;fillColor=none;fontColor=#8C4FFF;dashed=0;",
    "az": "fillColor=none;strokeColor=#147EBA;dashed=1;verticalAlign=top;align=left;spacingLeft=10;fontStyle=1;fontColor=#147EBA;fontSize=13;" + _CONTAINER,
    "public_subnet": _AWS_GROUP + "grIcon=mxgraph.aws4.group_security_group;strokeColor=#7AA116;fillColor=#F2F6E8;fontColor=#248814;dashed=1;",
    "private_subnet": _AWS_GROUP + "grIcon=mxgraph.aws4.group_security_group;strokeColor=#00A4A6;fillColor=#E6F6F7;fontColor=#147EBA;dashed=1;",
    "private_subnet_right": _AWS_GROUP.replace("align=left;spacingLeft=30;", "align=right;spacingRight=85;") + "grIcon=mxgraph.aws4.group_security_group;strokeColor=#00A4A6;fillColor=#E6F6F7;fontColor=#147EBA;dashed=1;",
    "ecs_cluster": "rounded=1;arcSize=2;fillColor=#FFF7EE;strokeColor=#ED7100;strokeWidth=2;verticalAlign=top;align=left;spacingLeft=12;spacingTop=4;fontSize=15;fontStyle=1;fontColor=#D05C17;" + _CONTAINER,
    "panel": "rounded=0;fillColor=#F2F2F2;strokeColor=#666666;verticalAlign=top;fontSize=16;fontStyle=1;fontColor=#000000;spacingTop=4;" + _CONTAINER,
    "scheduled": _dashed_panel("#ED7100", "#D05C17"),
    "event": _dashed_panel("#E7157B", "#B0125E"),
    "documents": _dashed_panel("#0D9488", "#0F766E"),
    "lake": _dashed_panel("#8C4FFF", "#6B2FD6"),
    "external": "rounded=1;arcSize=6;fillColor=#FFFFFF;strokeColor=#5A6B86;dashed=1;verticalAlign=top;fontSize=13;fontStyle=1;fontColor=#232F3E;" + _CONTAINER,
    "boundary": "rounded=1;arcSize=4;fillColor=#F4F4F4;strokeColor=#232F3D;strokeWidth=2;dashed=1;dashPattern=1 3;verticalAlign=top;align=left;spacingLeft=10;spacingTop=2;fontSize=12;fontStyle=1;fontColor=#232F3E;" + _CONTAINER,
    "gate": "rounded=1;arcSize=5;fillColor=none;strokeColor=#7D8998;strokeWidth=1.5;dashed=1;dashPattern=8 4;verticalAlign=bottom;align=left;spacingLeft=6;spacingBottom=1;fontSize=10;fontStyle=2;fontColor=#545B64;" + _CONTAINER,
    "security_group": "rounded=0;fillColor=none;strokeColor=#DD344C;strokeWidth=1.5;dashed=1;dashPattern=4 3;verticalAlign=top;align=left;spacingLeft=8;spacingTop=2;fontSize=12;fontStyle=1;fontColor=#DD344C;" + _CONTAINER,
    "job": "rounded=1;arcSize=12;fillColor=#FFFFFF;strokeColor=#232F3E;strokeWidth=1.5;verticalAlign=middle;align=left;spacingLeft=10;fontSize=13;fontStyle=0;fontColor=#232F3E;" + _CONTAINER,
    "badge": "ellipse;whiteSpace=wrap;html=1;aspect=fixed;fillColor=#00A4A6;strokeColor=#FFFFFF;strokeWidth=2;fontColor=#FFFFFF;fontStyle=1;fontSize=13;",
}

_EDGE = ("edgeStyle=orthogonalEdgeStyle;rounded=1;orthogonalLoop=1;jettySize=auto;html=1;endArrow=classic;"
         "endFill=1;strokeWidth=1.5;fontSize=10;fontStyle=1;fontColor=#232F3E;labelBackgroundColor=#FFFFFF;"
         "jumpStyle=arc;jumpSize=10;")

EDGE_STYLES = {
    "sync": _EDGE + "strokeColor=#232F3E;",
    "both": _EDGE + "strokeColor=#232F3E;startArrow=classic;startFill=1;",
    "async": _EDGE + "strokeColor=#232F3E;dashed=1;dashPattern=6 4;",
    "db": _EDGE + "strokeColor=#8C4FFF;",
    "cache": _EDGE + "strokeColor=#C925D1;",
    "replication": _EDGE + "strokeColor=#8C4FFF;dashed=1;dashPattern=6 4;",
    "association": _EDGE + "strokeColor=#232F3E;dashed=1;dashPattern=2 2;endArrow=none;",
}

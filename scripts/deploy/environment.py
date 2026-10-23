"""GitHub delivery runner. Uses non-secret Terraform outputs and AWS APIs only."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

import boto3

ROOT = Path(__file__).resolve().parents[2]
DEV = ROOT / "terraform/environments/dev"
IMPLEMENTED = ("user-management", "client-management", "meeting-copilot", "document-verification", "client-request-case-management")
STATUS = "/scrooge-crm-dev/status"
RELEASE = "/scrooge-crm-dev/release"


def terraform(*arguments, capture=False, variables=None):
    environment = os.environ.copy()
    for name, value in (variables or {}).items():
        environment[f"TF_VAR_{name}"] = json.dumps(value) if not isinstance(value, str) else value
    return subprocess.run(["terraform", f"-chdir={DEV}", *arguments], env=environment,
                          check=True, text=True, capture_output=capture).stdout


def read_parameter(ssm, name):
    try:
        return ssm.get_parameter(Name=name)["Parameter"]["Value"]
    except ssm.exceptions.ParameterNotFound:
        return None


def release_variables(release):
    return dict(legal_entity_id=release.get("legal_entity", "sg"),
                enable_transaction_import=release.get("transaction_import", False),
                import_schedule_enabled=release.get("import_schedule", False),
                core_banking_base_url=release.get("core_banking_url", "https://core-banking-unconfigured.invalid"),
                core_banking_token_uri=release.get("core_banking_token", "https://core-banking-unconfigured.invalid/oauth/token"),
                core_banking_source_system=release.get("core_banking_source", "CORE-BANK"),
                service_image_tags=release["images"], tools_image_tag=release["tools"],
                frontend_revision=release["frontend"], enable_copilot=release["copilot"], enable_case_gmail=release.get("gmail", False),
                enable_lake=release.get("lake", False),
                paused=release.get("paused", False),
                enable_model_endpoint=release["model"], model_image_digest=release["model_image"],
                model_artifact_key=release["model_key"],
                enable_document_service=release.get("document", False),
                document_access_api_ready=release.get("document_access_ready", False),
                document_model_version=release.get("document_model_version", ""),
                document_checkpoint_sha256=release.get("document_checkpoint", ""))


def apply(variables, destroy=False):
    # Saved plans can contain generated Cognito secrets. Never upload them.
    with tempfile.TemporaryDirectory(prefix="crm-plan-") as directory:
        plan = str(Path(directory) / "environment.tfplan")
        arguments = ["plan", "-input=false", f"-out={plan}"]
        if destroy:
            arguments.append("-destroy")
        terraform(*arguments, variables=variables)
        terraform("apply", "-input=false", plan)


def run_task(ecs, deployment, task_definition):
    result = ecs.run_task(cluster=deployment["cluster"], taskDefinition=task_definition,
                          launchType="FARGATE", platformVersion="1.4.0",
                          networkConfiguration={"awsvpcConfiguration": {
                              "subnets": deployment["subnets"],
                              "securityGroups": [deployment["security_group"]], "assignPublicIp": "DISABLED"}})
    if result.get("failures") or len(result.get("tasks", [])) != 1:
        raise RuntimeError("ECS could not start the migration/setup task")
    arn = result["tasks"][0]["taskArn"]
    print(f"Waiting for task {arn}", flush=True)
    ecs.get_waiter("tasks_stopped").wait(cluster=deployment["cluster"], tasks=[arn],
                                        WaiterConfig={"Delay": 10, "MaxAttempts": 180})
    result = ecs.describe_tasks(cluster=deployment["cluster"], tasks=[arn])
    if result.get("failures") or not result.get("tasks"):
        raise RuntimeError("ECS task disappeared before its result could be checked")
    containers = result["tasks"][0].get("containers", [])
    if not containers or any(container.get("exitCode") != 0 for container in containers):
        raise RuntimeError(f"Task {arn} failed; inspect its CloudWatch log stream")


def setup_lake(ecs, deployment):
    """The lake exporter's read-only login and column grants, which need the migrated tables. Optional
    like the demo data: a failure warns and the next deploy or resume retries."""
    task = deployment.get("lake_setup_task")
    if not task:
        return
    try:
        run_task(ecs, deployment, task)
    except Exception as error:
        print(f"::warning::The data lake login was not set up ({error}). Exports fail until the next deploy or resume.", flush=True)


def seed_demo_data(ecs, deployment):
    """Dev demo clients for every Agent. Optional: a failure warns and never blocks the environment."""
    task = deployment.get("seed_demo_task")
    if not task:
        return
    try:
        run_task(ecs, deployment, task)
    except Exception as error:  # A release whose tools image predates the seed lands here too.
        print(f"::warning::Demo data was not seeded ({error}). Dev still works; the next deploy or resume retries.", flush=True)


def wait_services(ecs, deployment):
    names = deployment["services"]
    if not names:
        return
    ecs.get_waiter("services_stable").wait(cluster=deployment["cluster"], services=names,
                                           WaiterConfig={"Delay": 15, "MaxAttempts": 100})
    actual = ecs.describe_services(cluster=deployment["cluster"], services=names)
    if actual.get("failures"):
        raise RuntimeError("Expected services are missing")
    if {service["serviceName"] for service in actual["services"]} != set(names):
        raise RuntimeError("Expected services are missing")
    for service in actual["services"]:
        expected = deployment["service_tasks"][service["serviceName"]]
        minimum = deployment["service_minimum_counts"][service["serviceName"]]
        if service["runningCount"] < minimum or service["runningCount"] != service["desiredCount"] or service["taskDefinition"] != expected:
            raise RuntimeError(f"{service['serviceName']} did not deploy the expected task revision (possible rollback)")
        if any(item.get("rolloutState") == "FAILED" for item in service.get("deployments", [])):
            raise RuntimeError(f"{service['serviceName']} deployment failed")


def check_lake_agent(ecs, deployment):
    """The Ask the lake agent is optional like the lake: a failed rollout warns instead of failing dev."""
    name = deployment.get("lake_agent_service")
    if not name:
        return
    try:
        ecs.get_waiter("services_stable").wait(cluster=deployment["cluster"], services=[name],
                                               WaiterConfig={"Delay": 15, "MaxAttempts": 40})
        service = ecs.describe_services(cluster=deployment["cluster"], services=[name])["services"][0]
        if service["runningCount"] != service["desiredCount"] or any(
                item.get("rolloutState") == "FAILED" for item in service.get("deployments", [])):
            raise RuntimeError(f"{service['runningCount']} of {service['desiredCount']} tasks running")
    except Exception as error:
        print(f"::warning::The lake agent is not running ({error}). Ask the lake is unavailable; see its ECS logs.", flush=True)


def write_summary(website):
    """Put the dev address at the top of the GitHub Actions run page."""
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if not path:
        return
    with open(path, "a", encoding="utf-8") as summary:
        summary.write(f"## Dev is ready\n\nSign in at **{website}**\n\n"
                      "Invitation emails come from no-reply@verificationemail.com and include this link.\n")


def publish_frontend(s3, cloudfront, deployment, revision):
    source, destination = deployment["artifact_bucket"], deployment["frontend_bucket"]
    prefix = f"builds/{revision}/"
    # Validate the release before copying or invalidating anything.
    s3.head_object(Bucket=source, Key=prefix + "index.html")
    for page in s3.get_paginator("list_objects_v2").paginate(Bucket=source, Prefix=prefix):
        for item in page.get("Contents", []):
            key = item["Key"][len(prefix):]
            if key and key != "runtime-config.json":
                s3.copy_object(Bucket=destination, Key=key, CopySource={"Bucket": source, "Key": item["Key"]})
    s3.put_object(Bucket=destination, Key="runtime-config.json",
                  Body=json.dumps(deployment["runtime_config"]).encode(),
                  ContentType="application/json", CacheControl="no-store")
    cloudfront.create_invalidation(DistributionId=deployment["distribution"],
        InvalidationBatch={"Paths": {"Quantity": 3, "Items": ["/index.html", "/runtime-config.json", "/"]},
                           "CallerReference": f"{revision}-{os.environ.get('GITHUB_RUN_ID', '')}-{os.environ.get('GITHUB_RUN_ATTEMPT', '')}"})



def disable_imports(deployment):
    """Stop new invocations before changing credentials, schema or workload availability."""
    importer = deployment.get("transaction_import")
    if not importer:
        return
    scheduler = boto3.Session(region_name="ap-southeast-1").client("scheduler")
    current = scheduler.get_schedule(Name=importer["schedule_name"], GroupName="default")
    fields = {key: current[key] for key in (
        "Name", "GroupName", "ScheduleExpression", "ScheduleExpressionTimezone", "FlexibleTimeWindow",
        "Target", "Description", "StartDate", "EndDate", "KmsKeyArn", "ActionAfterCompletion"
    ) if key in current}
    scheduler.update_schedule(**fields, State="DISABLED")


def require_import_credentials(store, deployment, include_database=False):
    importer = deployment.get("transaction_import")
    if not importer:
        return
    fields = ["oauth_secret_arn"] + (["database_secret_arn"] if include_database else [])
    for field in fields:
        metadata = store.describe_secret(SecretId=importer[field])
        if not any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            raise RuntimeError(f"Populate the importer's {field} through Secrets Manager before enabling imports; its schedule remains disabled")


def activate_imports(variables):
    if variables.get("enable_transaction_import") and variables.get("import_schedule_enabled"):
        variables["transaction_import_ready"] = True
        apply(variables)


def pause(ssm, ecs, previous):
    """Keep accounts, data and the address; stop everything that costs money while idle."""
    variables = release_variables(json.loads(previous))
    deployment = json.loads(terraform("output", "-json", "deployment", capture=True))
    disable_imports(deployment)
    # Stop the tasks first, so nothing is running when the NAT gateways go.
    for name in deployment["services"]:
        ecs.update_service(cluster=deployment["cluster"], service=name, desiredCount=0)
    if deployment["services"]:
        ecs.get_waiter("services_stable").wait(cluster=deployment["cluster"], services=deployment["services"],
                                               WaiterConfig={"Delay": 15, "MaxAttempts": 100})
    ssm.put_parameter(Name=STATUS, Value="pausing", Type="String", Overwrite=True)
    variables.update(paused=True, start_services=False, transaction_import_ready=False)
    apply(variables)
    ssm.put_parameter(Name=STATUS, Value="paused", Type="String", Overwrite=True)
    print(f"Paused: {deployment['website']} keeps its accounts and data. Run operation=resume to bring it back.")


def resume(ssm, ecs, previous):
    """Bring back the services, NAT and cache with the same release, accounts and data."""
    variables = release_variables(json.loads(previous))
    ssm.put_parameter(Name=STATUS, Value="resuming", Type="String", Overwrite=True)
    variables.update(paused=False, start_services=True, transaction_import_ready=False)
    apply(variables)
    deployment = json.loads(terraform("output", "-json", "deployment", capture=True))
    # Migrations first: Flyway retries its connection while the paused database resumes (~15 s),
    # which the services' short pool timeouts would not survive. They apply nothing if up to date.
    for definition in deployment["migration_tasks"].values():
        run_task(ecs, deployment, definition)
    # Idempotent: invites only root or staff emails added to the lists while dev was paused.
    run_task(ecs, deployment, deployment["bootstrap_root_task"])
    seed_demo_data(ecs, deployment)
    setup_lake(ecs, deployment)
    for name, definition in deployment["service_tasks"].items():
        ecs.update_service(cluster=deployment["cluster"], service=name, taskDefinition=definition,
                           forceNewDeployment=True, desiredCount=deployment["service_minimum_counts"][name])
    wait_services(ecs, deployment)
    check_lake_agent(ecs, deployment)
    if deployment.get("transaction_import"):
        require_import_credentials(boto3.Session(region_name="ap-southeast-1").client("secretsmanager"), deployment, include_database=True)
    activate_imports(variables)
    ssm.put_parameter(Name=STATUS, Value="running", Type="String", Overwrite=True)
    print(f"Ready: {deployment['website']}")
    write_summary(deployment["website"])


def enabled_services(variables):
    names = ["user-management", "client-management", "client-request-case-management"]
    if variables["enable_copilot"]:
        names.append("meeting-copilot")
    if variables.get("enable_document_service", False):
        names.append("document-verification")
    return names


def require_images(ecr, revision, services, include_importer=False, include_lake=False):
    for service in services:
        ecr.describe_images(repositoryName=f"scrooge-crm/{service}",
                            imageIds=[{"imageTag": revision}, {"imageTag": revision + "-migration"}])
    ecr.describe_images(repositoryName="scrooge-crm/database-tools", imageIds=[{"imageTag": revision}])
    if include_importer:
        ecr.describe_images(repositoryName="scrooge-crm/client-management", imageIds=[{"imageTag": revision + "-importer"}])
    if include_lake:
        ecr.describe_images(repositoryName="scrooge-crm/lake-exporter", imageIds=[{"imageTag": revision}])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("operation", choices=("start", "deploy", "destroy", "destroy-plan", "plan", "pause", "resume"))
    parser.add_argument("--revision", default=os.environ.get("GITHUB_SHA", ""))
    parser.add_argument("--enable-copilot", action="store_true")
    parser.add_argument("--enable-model", action="store_true")
    parser.add_argument("--enable-gmail", action="store_true")
    parser.add_argument("--enable-lake", action="store_true")
    parser.add_argument("--enable-transaction-import", action="store_true")
    parser.add_argument("--model-image", default="")
    parser.add_argument("--model-key", default="")
    parser.add_argument("--confirm", default="")
    args = parser.parse_args()
    session = boto3.Session(region_name="ap-southeast-1")
    ssm, ecs = session.client("ssm"), session.client("ecs")
    status = read_parameter(ssm, STATUS)
    previous = read_parameter(ssm, RELEASE)
    if args.operation == "deploy" and status is None:
        print("Environment absent: artifacts published; deployment skipped.")
        return 0
    if args.operation == "deploy" and status == "paused":
        print("Dev is paused: artifacts published; deployment skipped. Resume dev to run the latest release.")
        return 0
    if args.operation in {"pause", "resume"}:
        expected = "running" if args.operation == "pause" else "paused"
        if status != expected or not previous:
            raise RuntimeError(f"Dev is {status!r}; {args.operation} needs it to be {expected!r}.")
        terraform("init", "-input=false")
        (pause if args.operation == "pause" else resume)(ssm, ecs, previous)
        return 0
    if args.operation == "deploy" and status != "running":
        raise RuntimeError(
            f"Dev environment status is {status!r}, not 'running'. "
            "Artifacts have been published, but CD cannot recover incomplete setup. "
            "Open GitHub Actions > Dev Environment > Run workflow, select the branch "
            "whose CD artifact jobs succeeded, choose target=dev and operation=apply, "
            "and select the intended optional workload inputs. "
            "This runs full startup/recovery using that workflow run's commit. "
            "Wait for 'Ready:' before expecting automatic CD deployment. "
            "Do not manually change the status parameter to running."
        )
    terraform("init", "-input=false")
    if args.operation in {"destroy", "destroy-plan"}:
        if args.operation == "destroy" and args.confirm != "destroy-dev":
            raise ValueError("Destroy requires --confirm destroy-dev")
        variables = release_variables(json.loads(previous)) if previous else {}
        if args.operation == "destroy-plan":
            terraform("plan", "-destroy", "-input=false", "-no-color", variables=variables)
        else:
            apply(variables, destroy=True)
        return 0
    if not re.fullmatch(r"[0-9a-f]{40}", args.revision):
        raise ValueError("A full Git commit SHA is required")
    if args.operation == "deploy" or (args.operation == "plan" and previous):
        variables = release_variables(json.loads(previous))
    else:
        if args.enable_model:
            args.model_image = args.model_image or read_parameter(ssm, "/scrooge-crm/operator/model/image-digest") or ""
            args.model_key = args.model_key or read_parameter(ssm, "/scrooge-crm/operator/model/artifact-key") or ""
        variables = dict(enable_copilot=args.enable_copilot, enable_case_gmail=args.enable_gmail, enable_lake=args.enable_lake,
                         enable_model_endpoint=args.enable_model,
                         model_image_digest=args.model_image, model_artifact_key=args.model_key,
                         legal_entity_id=os.environ.get("LEGAL_ENTITY_ID") or "sg",
                         enable_transaction_import=args.enable_transaction_import,
                         import_schedule_enabled=args.enable_transaction_import,
                         core_banking_base_url=os.environ.get("CORE_BANKING_BASE_URL") or "https://core-banking-unconfigured.invalid",
                         core_banking_token_uri=os.environ.get("CORE_BANKING_TOKEN_URI") or "https://core-banking-unconfigured.invalid/oauth/token",
                         core_banking_source_system=os.environ.get("CORE_BANKING_SOURCE_SYSTEM") or "CORE-BANK")
    images = {name: args.revision for name in IMPLEMENTED}
    if variables.get("enable_lake", False):
        images["lake-exporter"] = args.revision
    variables.update(service_image_tags=images, tools_image_tag=args.revision, frontend_revision=args.revision)
    variables["start_services"] = args.operation == "deploy" or status == "running"
    if args.operation == "plan":
        variables["transaction_import_ready"] = status == "running"
        terraform("plan", "-input=false", "-no-color", variables=variables)
        return 0
    require_images(session.client("ecr"), args.revision, enabled_services(variables), include_importer=variables.get("enable_transaction_import", False),
                   include_lake=variables.get("enable_lake", False))
    if variables["enable_model_endpoint"]:
        digest = variables["model_image_digest"]
        if not re.fullmatch(r"sha256:[0-9a-f]{64}", digest):
            raise ValueError("A verified model sha256 digest is required")
        session.client("ecr").describe_images(repositoryName="scrooge-crm/document-model", imageIds=[{"imageDigest": digest}])
        session.client("s3").head_object(Bucket="scrooge-crm-123456789012-frontend-artifacts", Key=variables["model_artifact_key"])
        if args.operation == "start":
            for suffix, value in (("image-digest", digest), ("artifact-key", variables["model_artifact_key"])):
                ssm.put_parameter(Name=f"/scrooge-crm/operator/model/{suffix}", Type="String", Value=value, Overwrite=True)
    session.client("s3").head_object(
        Bucket="scrooge-crm-123456789012-frontend-artifacts",
        Key=f"builds/{args.revision}/index.html")
    # Verify mandatory operator metadata without retrieving secret values.
    store = session.client("secretsmanager")
    for name in (["copilot"] if variables["enable_copilot"] else []) + (["gmail"] if variables.get("enable_case_gmail") else []):
        metadata = store.describe_secret(SecretId=f"scrooge-crm/operator/{name}")
        if not any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            raise RuntimeError(f"Populate operator/{name} through Secrets Manager before Start")
    variables["start_services"] = args.operation == "deploy"
    variables["transaction_import_ready"] = False
    if previous:
        disable_imports(json.loads(terraform("output", "-json", "deployment", capture=True)))
    if status is not None:
        ssm.put_parameter(Name=STATUS, Value="deploying" if args.operation == "deploy" else "provisioning", Type="String", Overwrite=True)
    apply(variables)
    deployment = json.loads(terraform("output", "-json", "deployment", capture=True))
    require_import_credentials(store, deployment)
    if previous:
        ssm.put_parameter(Name=deployment["previous_release_parameter"], Value=previous, Type="String", Overwrite=True)
    if args.operation == "start":
        # Scaling is suspended by Terraform before credentials or schemas change.
        for name in deployment["services"]:
            ecs.update_service(cluster=deployment["cluster"], service=name, desiredCount=0)
        # Explicit Start may be used for recovery; wait for old tasks to stop first.
        if deployment["services"]:
            ecs.get_waiter("services_stable").wait(cluster=deployment["cluster"], services=deployment["services"], WaiterConfig={"Delay": 15, "MaxAttempts": 100})
        run_task(ecs, deployment, deployment["provision_task"])
    for definition in deployment["migration_tasks"].values():
        run_task(ecs, deployment, definition)
    if args.operation == "start":
        run_task(ecs, deployment, deployment["bootstrap_root_task"])
    # Agents invited since the last run get their demo clients; others are skipped.
    seed_demo_data(ecs, deployment)
    setup_lake(ecs, deployment)
    if args.operation == "start":
        variables["start_services"] = True
        apply(variables)
    # Preserve live autoscaled capacity on deploy; Start explicitly restores the minimum.
    for name, definition in deployment["service_tasks"].items():
        capacity = {"desiredCount": deployment["service_minimum_counts"][name]} if args.operation == "start" else {}
        ecs.update_service(cluster=deployment["cluster"], service=name, taskDefinition=definition,
                           forceNewDeployment=True, **capacity)
    wait_services(ecs, deployment)
    check_lake_agent(ecs, deployment)
    publish_frontend(session.client("s3"), session.client("cloudfront"), deployment, args.revision)
    require_import_credentials(store, deployment, include_database=True)
    activate_imports(variables)
    ssm.put_parameter(Name=STATUS, Value="running", Type="String", Overwrite=True)
    print(f"Ready: {deployment['website']}")
    write_summary(deployment["website"])
    return 0


if __name__ == "__main__":
    sys.exit(main())

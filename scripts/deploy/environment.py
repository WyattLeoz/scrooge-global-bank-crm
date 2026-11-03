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
from botocore.exceptions import ClientError

sys.path.insert(0, str(Path(__file__).resolve().parent))
from artifacts import versions as artifact_versions
import published_release

ROOT = Path(__file__).resolve().parents[2]
DEV = ROOT / "terraform/environments/dev"
IMPLEMENTED = ("user-management", "client-management", "client-request-case-management", "engagement-outreach")
STATUS = "/scrooge-crm-dev/status"
RELEASE = "/scrooge-crm-dev/release"
CLUSTER = "scrooge-crm-dev"
AURORA_CLUSTER = "scrooge-crm-dev-aurora"
SCALED_READER_PREFIX = "application-autoscaling-"
ALB_TLS_PORT = 8443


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
                core_banking_base_url=release.get("core_banking_url", "https://core-banking-unconfigured.invalid"),
                service_image_tags=release["images"],
                migration_image_tags=release.get("migrations", release["images"]),
                simulator_image_tag=release.get("simulator", release["tools"]),
                tools_image_tag=release["tools"],
                frontend_revision=release["frontend"], enable_case_gmail=release.get("gmail", False),
                enable_lake=release.get("lake", False),
                enable_transaction_simulator=release.get("transaction_simulator", False),
                enable_notetaker=release.get("notetaker", False),
                paused=release.get("paused", False))


def apply(variables, destroy=False):
    # Saved plans can contain generated Cognito secrets. Never upload them.
    with tempfile.TemporaryDirectory(prefix="crm-plan-") as directory:
        plan = str(Path(directory) / "environment.tfplan")
        arguments = ["plan", "-input=false", f"-out={plan}"]
        if destroy:
            arguments.append("-destroy")
        terraform(*arguments, variables=variables)
        terraform("apply", "-input=false", plan)


def remove_scaled_readers(rds, cluster=AURORA_CLUSTER):
    """Delete the readers Aurora Auto Scaling added. Terraform does not know them, and RDS refuses to
    delete a cluster that still has instances, so destroy removes them first."""
    try:
        members = rds.describe_db_clusters(DBClusterIdentifier=cluster)["DBClusters"][0]["DBClusterMembers"]
    except rds.exceptions.DBClusterNotFoundFault:
        return []
    scaled = [member["DBInstanceIdentifier"] for member in members
              if member["DBInstanceIdentifier"].startswith(SCALED_READER_PREFIX)]
    for identifier in scaled:
        print(f"Deleting reader {identifier}, added by Aurora Auto Scaling", flush=True)
        try:
            rds.delete_db_instance(DBInstanceIdentifier=identifier)
        except rds.exceptions.InvalidDBInstanceStateFault:
            pass  # Already being deleted, for example by a scale-in.
    for identifier in scaled:
        rds.get_waiter("db_instance_deleted").wait(DBInstanceIdentifier=identifier,
                                                   WaiterConfig={"Delay": 30, "MaxAttempts": 60})
    return scaled


def start_task(ecs, deployment, task_definition):
    result = ecs.run_task(cluster=deployment["cluster"], taskDefinition=task_definition,
                          launchType="FARGATE", platformVersion="1.4.0",
                          networkConfiguration={"awsvpcConfiguration": {
                              "subnets": deployment["subnets"],
                              "securityGroups": [deployment["security_group"]], "assignPublicIp": "DISABLED"}})
    if result.get("failures") or len(result.get("tasks", [])) != 1:
        raise RuntimeError("ECS could not start the migration/setup task")
    arn = result["tasks"][0]["taskArn"]
    print(f"Started task {arn}", flush=True)
    return arn


def wait_for_tasks(ecs, deployment, arns):
    """Wait until every task has stopped; return {arn: error or None}."""
    ecs.get_waiter("tasks_stopped").wait(cluster=deployment["cluster"], tasks=arns,
                                        WaiterConfig={"Delay": 10, "MaxAttempts": 180})
    result = ecs.describe_tasks(cluster=deployment["cluster"], tasks=arns)
    found = {task.get("taskArn"): task for task in result.get("tasks", [])}
    outcomes = {}
    for arn in arns:
        containers = found.get(arn, {}).get("containers", [])
        if arn not in found:
            outcomes[arn] = RuntimeError(f"Task {arn} disappeared before its result could be checked")
        elif not containers or any(container.get("exitCode") != 0 for container in containers):
            outcomes[arn] = RuntimeError(f"Task {arn} failed; inspect its CloudWatch log stream")
        else:
            outcomes[arn] = None
    return outcomes


def settle_tasks(ecs, deployment, task_definitions):
    """Start every task at once, then wait for all of them; return {task definition: error} for the
    ones that failed. A task that started is always waited for, even when another could not start."""
    started, errors = {}, {}
    for definition in task_definitions:
        try:
            started[definition] = start_task(ecs, deployment, definition)
        except Exception as error:
            errors[definition] = error
    if started:
        try:
            outcomes = wait_for_tasks(ecs, deployment, list(started.values()))
        except Exception as error:  # A waiter timeout leaves every task's result unknown.
            outcomes = {arn: error for arn in started.values()}
        errors.update({definition: outcomes[arn] for definition, arn in started.items() if outcomes[arn]})
    return errors


def run_tasks(ecs, deployment, task_definitions):
    errors = settle_tasks(ecs, deployment, task_definitions)
    if errors:
        raise RuntimeError("; ".join(str(error) for error in errors.values()))


def run_task(ecs, deployment, task_definition):
    run_tasks(ecs, deployment, [task_definition])


def run_migrations(ecs, deployment):
    """Each service has its own database, so their migrations run side by side."""
    run_tasks(ecs, deployment, list(deployment["migration_tasks"].values()))


OPTIONAL_SETUP = {
    # Dev demo clients for every Agent. A release whose tools image predates the seed fails here too.
    "seed_demo_task": "Demo data was not seeded ({error}). Dev still works; the next deploy or resume retries.",
    # The lake exporter's read-only login and column grants, which need the migrated tables.
    "lake_setup_task": "The data lake login was not set up ({error}). Exports fail until the next deploy or resume.",
}


def run_optional_setup(ecs, deployment):
    """The demo seed and the lake login, together, after the migrations. Neither blocks the environment:
    a failure warns and the next deploy or resume retries."""
    tasks = {deployment[key]: message for key, message in OPTIONAL_SETUP.items() if deployment.get(key)}
    for definition, error in settle_tasks(ecs, deployment, list(tasks)).items():
        print("::warning::" + tasks[definition].format(error=error), flush=True)


def ensure_runtime_keys(ecs, deployment):
    """Make any random runtime key a release added (such as client-nric-index) before a task reads it.
    Start's setup task makes them too; this one never touches database logins, so every deploy may run it.
    Required: ECS cannot start a task whose secret has no value."""
    task = deployment.get("runtime_keys_task")
    if task:
        run_task(ecs, deployment, task)


def maps_tls_port(ecs, task_definition):
    definition = ecs.describe_task_definition(taskDefinition=task_definition)["taskDefinition"]
    return any(mapping.get("containerPort") == ALB_TLS_PORT
               for container in definition.get("containerDefinitions", []) for mapping in container.get("portMappings", []))


def alb_mode(ecs, cluster=CLUSTER, names=IMPLEMENTED):
    """Where the internal ALB may send traffic now, from what ECS is running (alb_target_protocol).

    https: there are no services yet, or every one is already registered with its HTTPS:8443 group.
    attach: every service's running task definition maps 8443, so ECS accepts the HTTPS group.
    http: otherwise; adding a load balancer whose port the running tasks lack would be refused.
    """
    try:
        found = ecs.describe_services(cluster=cluster, services=list(names)).get("services", [])
    except ClientError as error:
        if error.response.get("Error", {}).get("Code") == "ClusterNotFoundException":
            return "https"
        raise
    services = [service for service in found if service.get("status") == "ACTIVE"]
    if not services:
        return "https"
    if all(any(item.get("containerPort") == ALB_TLS_PORT for item in service.get("loadBalancers", []))
           for service in services):
        return "https"
    if all(maps_tls_port(ecs, service["taskDefinition"]) for service in services):
        return "attach"
    return "http"


def finish_alb_rollout(ecs, deployment, variables):
    """After the services run tasks that listen on 8443: register them with the HTTPS groups, wait until
    they are healthy there, then move the listener rules. One apply each, so no request meets a group
    with no healthy targets. Nothing to do once the mode is https."""
    mode = variables.get("alb_target_protocol", "https")
    if mode == "https":
        return
    print(f"ALB target mode: {mode} -> attach -> https", flush=True)
    variables["alb_target_protocol"] = "attach"
    apply(variables)
    wait_services(ecs, deployment)
    check_lake_agent(ecs, deployment)
    variables["alb_target_protocol"] = "https"
    apply(variables)
    print("ALB target mode: https", flush=True)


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


def rollout_services(ecs, deployment, restore_minimum=False):
    """Update receivers and prove their revision healthy before starting Outreach."""
    receivers = [name for name in deployment["services"] if name != "engagement-outreach"]
    for names in (receivers, ["engagement-outreach"] if "engagement-outreach" in deployment["services"] else []):
        for name in names:
            capacity = {"desiredCount": deployment["service_minimum_counts"][name],
                        "forceNewDeployment": True} if restore_minimum else {}
            needs_update = restore_minimum
            if not restore_minimum:
                current = ecs.describe_services(cluster=deployment["cluster"], services=[name])
                if current.get("failures") or not current.get("services"):
                    raise RuntimeError(f"Expected service {name} is missing")
                needs_update = current["services"][0]["taskDefinition"] != deployment["service_tasks"][name]
            if needs_update:
                ecs.update_service(cluster=deployment["cluster"], service=name,
                                   taskDefinition=deployment["service_tasks"][name], **capacity)
        if names:
            wait_services(ecs, dict(deployment, services=names))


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


def check_notetaker(ecs, deployment):
    """The notetaker is optional like the lake agent: a failed rollout warns instead of failing dev. Vexa's
    first start pulls a 2.3 GB image onto a new instance, so this waits longer than the other checks."""
    names = deployment.get("notetaker_services") or []
    if not names:
        return
    try:
        ecs.get_waiter("services_stable").wait(cluster=deployment["cluster"], services=names,
                                               WaiterConfig={"Delay": 15, "MaxAttempts": 80})
        for service in ecs.describe_services(cluster=deployment["cluster"], services=names)["services"]:
            if service["runningCount"] != service["desiredCount"] or any(
                    item.get("rolloutState") == "FAILED" for item in service.get("deployments", [])):
                raise RuntimeError(f"{service['serviceName']}: {service['runningCount']} of {service['desiredCount']} tasks running")
    except Exception as error:
        print(f"::warning::The notetaker is not running ({error}). Agents can't send it to calls; see its ECS logs.", flush=True)


def write_delivery_note(message):
    print(message, flush=True)
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as summary:
            summary.write(f"## Deployment outcome\n\n{message}\n")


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



def pause(ssm, ecs, previous):
    """Keep accounts, data and the address; stop everything that costs money while idle."""
    variables = release_variables(json.loads(previous))
    deployment = json.loads(terraform("output", "-json", "deployment", capture=True))
    # Stop the tasks first, so nothing is running when the NAT gateways go.
    for name in deployment["services"]:
        ecs.update_service(cluster=deployment["cluster"], service=name, desiredCount=0)
    if deployment["services"]:
        ecs.get_waiter("services_stable").wait(cluster=deployment["cluster"], services=deployment["services"],
                                               WaiterConfig={"Delay": 15, "MaxAttempts": 100})
    ssm.put_parameter(Name=STATUS, Value="pausing", Type="String", Overwrite=True)
    variables.update(paused=True, start_services=False, alb_target_protocol=alb_mode(ecs))
    apply(variables)
    ssm.put_parameter(Name=STATUS, Value="paused", Type="String", Overwrite=True)
    print(f"Paused: {deployment['website']} keeps its accounts and data. Run operation=resume to bring it back.")


def check_release_artifacts(session, release, settings):
    normalized = dict(release, migrations=release.get("migrations", release["images"]),
                      simulator=release.get("simulator", release["tools"]))
    require_images(session.client("ecr"), "", list(IMPLEMENTED),
                   include_lake=settings.get("lake", False),
                   include_simulator=settings.get("transaction_simulator", False),
                   include_notetaker=settings.get("notetaker", False), release=normalized)
    session.client("s3").head_object(Bucket=published_release.BUCKET,
                                     Key=f"builds/{release['frontend']}/index.html")


def record_published_release(session, revision, previous):
    release = artifact_versions(revision)
    check_release_artifacts(session, release, json.loads(previous) if previous else {})
    published_release.record(session.client("s3"), revision, release)


def resume(ssm, ecs, previous, session):
    """Deploy the latest complete published artifacts while preserving saved settings/data."""
    saved = json.loads(previous)
    latest = published_release.latest(session.client("s3"))
    selected = dict(saved)
    if latest:
        selected.update({name: latest["artifacts"][name]
                         for name in ("images", "migrations", "tools", "simulator", "frontend")})
        write_delivery_note(f"Resume selected published revision {latest['revision']} with independent artifact versions.")
    else:
        write_delivery_note("No published release manifest yet; Resume is using the saved release.")
    # Check before changing status or infrastructure; never silently deploy a partial release.
    check_release_artifacts(session, selected, saved)
    variables = release_variables(selected)
    ssm.put_parameter(Name="/scrooge-crm-dev/previous-release", Value=previous, Type="String", Overwrite=True)
    ssm.put_parameter(Name=STATUS, Value="resuming", Type="String", Overwrite=True)
    variables.update(paused=False, start_services=False, alb_target_protocol=alb_mode(ecs))
    apply(variables)
    deployment = json.loads(terraform("output", "-json", "deployment", capture=True))
    ensure_runtime_keys(ecs, deployment)
    # Migrations first: Flyway retries its connection while the paused database resumes (~15 s),
    # which the services' short pool timeouts would not survive. They apply nothing if up to date.
    run_migrations(ecs, deployment)
    # Idempotent: invites only root or staff emails added to the lists while dev was paused.
    run_task(ecs, deployment, deployment["bootstrap_root_task"])
    run_optional_setup(ecs, deployment)
    variables["start_services"] = True
    apply(variables)
    rollout_services(ecs, deployment, restore_minimum=True)
    finish_alb_rollout(ecs, deployment, variables)
    check_lake_agent(ecs, deployment)
    check_notetaker(ecs, deployment)
    publish_frontend(session.client("s3"), session.client("cloudfront"), deployment, selected["frontend"])
    ssm.put_parameter(Name=STATUS, Value="running", Type="String", Overwrite=True)
    print(f"Ready: {deployment['website']}")
    write_summary(deployment["website"])


def enabled_services(variables):
    return list(IMPLEMENTED)


def require_images(ecr, revision, services, include_lake=False, include_simulator=False, include_notetaker=False,
                   release=None):
    release = release or dict(images={name: revision for name in (*services, "lake-exporter", "notetaker-transcription")},
                              migrations={name: revision for name in services}, tools=revision, simulator=revision)
    for service in services:
        ecr.describe_images(repositoryName=f"scrooge-crm/{service}",
                            imageIds=[{"imageTag": release["images"][service]},
                                      {"imageTag": release["migrations"][service] + "-migration"}])
    ecr.describe_images(repositoryName="scrooge-crm/database-tools", imageIds=[{"imageTag": release["tools"]}])
    if include_lake:
        ecr.describe_images(repositoryName="scrooge-crm/lake-exporter", imageIds=[{"imageTag": release["images"]["lake-exporter"]}])
    if include_simulator:
        ecr.describe_images(repositoryName="scrooge-crm/core-banking-simulator", imageIds=[{"imageTag": release["simulator"]}])
    if include_notetaker:
        ecr.describe_images(repositoryName="scrooge-crm/notetaker-transcription",
                            imageIds=[{"imageTag": release["images"]["notetaker-transcription"]}])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("operation", choices=("start", "deploy", "destroy", "destroy-plan", "plan", "pause", "resume"))
    parser.add_argument("--revision", default=os.environ.get("GITHUB_SHA", ""))
    parser.add_argument("--enable-gmail", action="store_true")
    parser.add_argument("--enable-lake", action="store_true")
    parser.add_argument("--enable-transaction-simulator", action="store_true")
    parser.add_argument("--enable-notetaker", action="store_true")
    parser.add_argument("--confirm", default="")
    args = parser.parse_args()
    session = boto3.Session(region_name="ap-southeast-1")
    ssm, ecs = session.client("ssm"), session.client("ecs")
    status = read_parameter(ssm, STATUS)
    previous = read_parameter(ssm, RELEASE)
    if ((args.operation == "deploy" and status == "running") or (args.operation == "resume" and status == "paused")) and previous and "engagement-outreach" not in json.loads(previous).get("images", {}):
        raise RuntimeError("Outreach needs its first database/runtime setup. Run Infrastructure Operations operation=apply before deploy or resume.")
    if args.operation == "deploy":
        record_published_release(session, args.revision, previous)
    if args.operation == "deploy" and status is None:
        write_delivery_note("Environment absent: published release recorded; deployment skipped. Use Apply for first startup.")
        return 0
    if args.operation == "deploy" and status == "paused":
        write_delivery_note("Dev is paused: published release recorded; deployment skipped. Resume will deploy the latest successful published release.")
        return 0
    if args.operation in {"pause", "resume"}:
        expected = "running" if args.operation == "pause" else "paused"
        if status != expected or not previous:
            raise RuntimeError(f"Dev is {status!r}; {args.operation} needs it to be {expected!r}.")
        terraform("init", "-input=false")
        if args.operation == "pause":
            pause(ssm, ecs, previous)
        else:
            resume(ssm, ecs, previous, session)
        return 0
    if args.operation == "deploy" and status != "running":
        raise RuntimeError(
            f"Dev environment status is {status!r}, not 'running'. "
            "Artifacts have been published, but CD cannot recover incomplete setup. "
            "Open GitHub Actions > Infrastructure Operations > Run workflow, select the branch "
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
            remove_scaled_readers(session.client("rds"))
            apply(variables, destroy=True)
        return 0
    if not re.fullmatch(r"[0-9a-f]{40}", args.revision):
        raise ValueError("A full Git commit SHA is required")
    if args.operation == "deploy" or (args.operation == "plan" and previous):
        variables = release_variables(json.loads(previous))
    else:
        variables = dict(enable_case_gmail=args.enable_gmail, enable_lake=args.enable_lake,
                         enable_transaction_simulator=args.enable_transaction_simulator,
                         enable_notetaker=args.enable_notetaker,
                         legal_entity_id=os.environ.get("LEGAL_ENTITY_ID") or "sg",
                         core_banking_base_url=os.environ.get("CORE_BANKING_BASE_URL") or "https://core-banking-unconfigured.invalid")
    release = artifact_versions(args.revision)
    images = {name: release["images"][name] for name in IMPLEMENTED}
    if variables.get("enable_lake", False):
        images["lake-exporter"] = release["images"]["lake-exporter"]
    if variables.get("enable_notetaker", False):
        images["notetaker-transcription"] = release["images"]["notetaker-transcription"]
    variables.update(service_image_tags=images, migration_image_tags=release["migrations"],
                     tools_image_tag=release["tools"], simulator_image_tag=release["simulator"],
                     frontend_revision=release["frontend"])
    variables["start_services"] = args.operation == "deploy" or status == "running"
    variables["alb_target_protocol"] = alb_mode(ecs)
    print(f"ALB target mode: {variables['alb_target_protocol']}", flush=True)
    if args.operation == "plan":
        terraform("plan", "-input=false", "-no-color", variables=variables)
        return 0
    require_images(session.client("ecr"), args.revision, enabled_services(variables), include_lake=variables.get("enable_lake", False),
                   include_simulator=variables.get("enable_transaction_simulator", False),
                   include_notetaker=variables.get("enable_notetaker", False), release=release)
    session.client("s3").head_object(
        Bucket="scrooge-crm-123456789012-frontend-artifacts",
        Key=f"builds/{release['frontend']}/index.html")
    # Verify mandatory operator metadata without retrieving secret values.
    store = session.client("secretsmanager")
    for name in ["gmail"] if variables.get("enable_case_gmail") else []:
        metadata = store.describe_secret(SecretId=f"scrooge-crm/operator/{name}")
        if not any("AWSCURRENT" in stages for stages in metadata.get("VersionIdsToStages", {}).values()):
            raise RuntimeError(f"Populate operator/{name} through Secrets Manager before Start")
    variables["start_services"] = args.operation == "deploy"
    if status is not None:
        ssm.put_parameter(Name=STATUS, Value="deploying" if args.operation == "deploy" else "provisioning", Type="String", Overwrite=True)
    apply(variables)
    deployment = json.loads(terraform("output", "-json", "deployment", capture=True))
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
    else:
        ensure_runtime_keys(ecs, deployment)
    run_migrations(ecs, deployment)
    if args.operation == "start":
        run_task(ecs, deployment, deployment["bootstrap_root_task"])
    # Agents invited since the last run get their demo clients; others are skipped.
    run_optional_setup(ecs, deployment)
    if args.operation == "start":
        variables["start_services"] = True
        apply(variables)
    # Preserve live autoscaled capacity on deploy; Start explicitly restores the minimum.
    rollout_services(ecs, deployment, restore_minimum=args.operation == "start")
    finish_alb_rollout(ecs, deployment, variables)
    check_lake_agent(ecs, deployment)
    check_notetaker(ecs, deployment)
    publish_frontend(session.client("s3"), session.client("cloudfront"), deployment, release["frontend"])
    ssm.put_parameter(Name=STATUS, Value="running", Type="String", Overwrite=True)
    print(f"Ready: {deployment['website']}")
    write_summary(deployment["website"])
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ -z "${JAVA_HOME:-}" && -d /opt/homebrew/opt/openjdk@25 ]]; then
  export JAVA_HOME=/opt/homebrew/opt/openjdk@25
fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
docker info >/dev/null || { echo 'Start Docker Desktop, then run this command again.'; exit 1; }
[[ -d ../../frontend/node_modules/vite ]] || {
  echo 'Install frontend dependencies first: cd frontend && npm ci'; exit 1;
}

# Backend-only Spring configuration; the browser receives only a generation label.
case "${CRM_OUTREACH_WORKFLOW_MODEL:-fake}" in
  fake|disabled) ;;
  bedrock)
    [[ -n "${AWS_PROFILE:-}" && -n "${CRM_OUTREACH_WORKFLOW_MODELID:-}" && -n "${CRM_OUTREACH_WORKFLOW_REGION:-}" ]] || {
      echo 'Bedrock mode requires AWS_PROFILE, CRM_OUTREACH_WORKFLOW_MODELID and CRM_OUTREACH_WORKFLOW_REGION.'; exit 1;
    }
    echo 'Bedrock generation selected: at most 5 requests per backend process, including corrections; 2200 output tokens each.'
    echo 'Verify project identity and model availability first. Restarting does not authorise a new live-request budget.'
    ;;
  *) echo 'CRM_OUTREACH_WORKFLOW_MODEL must be fake, disabled or bedrock.'; exit 1 ;;
esac

# Compile the local fixture without executing tests, generating coverage or installing Maven globally.
./mvnw -q test-compile dependency:build-classpath \
  -DincludeScope=test -Dmdep.outputFile=target/workflow-demo-classpath.txt
exec java -cp "target/test-classes:target/classes:$(cat target/workflow-demo-classpath.txt)" \
  com.scrooge.crm.engagementoutreach.support.WorkflowLocalDemo

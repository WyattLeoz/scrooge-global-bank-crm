#!/bin/sh
# Use the existing AWS CLI login without writing credentials into the repository.
set -eu
root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
aws_bin=$(command -v aws)
terraform_bin=${DOCUMENT_TESTER_TERRAFORM_BIN:-terraform}
if ! command -v "$terraform_bin" >/dev/null 2>&1; then
  terraform_bin=/private/tmp/document-tester-tools/terraform
fi
if [ ! -x "$terraform_bin" ] && ! command -v "$terraform_bin" >/dev/null 2>&1; then
  echo "Install Terraform >= 1.14, or set DOCUMENT_TESTER_TERRAFORM_BIN to its executable." >&2
  exit 1
fi
umask 077
config=$(mktemp "${TMPDIR:-/tmp}/document-tester-aws.XXXXXX")
trap 'rm -f "$config"' EXIT HUP INT TERM
printf '[profile document-tester-terraform]\nregion = ap-southeast-1\ncredential_process = env -u AWS_CONFIG_FILE -u AWS_PROFILE "%s" configure export-credentials --profile doc-verification --region ap-southeast-1 --format process\n' "$aws_bin" > "$config"
AWS_CONFIG_FILE="$config" AWS_PROFILE=document-tester-terraform "$terraform_bin" "-chdir=$root" "$@"

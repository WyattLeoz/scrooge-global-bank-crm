#!/usr/bin/env bash
# Start User Management in another terminal before running this script.
set -euo pipefail
service_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec bash "$service_dir/../../scripts/start-local-service.sh" client-management "$@"

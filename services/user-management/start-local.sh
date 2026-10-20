#!/usr/bin/env bash
# Run from any directory. Use --bootstrap-root once for a fresh test database.
set -euo pipefail
service_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec bash "$service_dir/../../scripts/start-local-service.sh" user-management "$@"

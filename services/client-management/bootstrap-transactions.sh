#!/usr/bin/env bash
# Explicit local dummy-data bootstrap; never runs during normal application startup.
set -euo pipefail
service_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 "$service_dir/demo/transaction-scenarios/bootstrap.py" "$@"

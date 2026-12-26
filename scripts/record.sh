#!/usr/bin/env bash
# Records published.jsonl with the account Verity has (verity account login). Needs mvn package, and VERITY_CLI, the
# path of Verity's CLI jar.
set -euo pipefail
cd "$(dirname "$0")/.."

python -I scripts/labymod_client.py fetch laby 1.21.8-fabric
java -jar "$VERITY_CLI" run verity-record.json -r record-report
cp "$(find "${VERITY_HOME:-$HOME/.verity}/instances/labyclient-data-record" -name published.jsonl)" published.jsonl

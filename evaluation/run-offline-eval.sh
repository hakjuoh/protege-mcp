#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

jar="$(find cli/target -maxdepth 1 -name 'protege-mcp-cli-*-all.jar' ! -name 'original-*' | head -n 1 || true)"
if [[ -z "$jar" ]]; then
  echo "Shaded CLI jar not found under cli/target/. Build with 'mvn -o package -DskipTests' first." >&2
  exit 1
fi

java -cp "$jar" io.github.hakjuoh.protege_mcp.cli.OfflineEvaluationHarness \
  --fixtures evaluation/fixtures \
  --cli-jar "$jar" \
  --pretty \
  "$@"

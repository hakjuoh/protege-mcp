#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

jar="$(find cli/target -maxdepth 1 -name 'protege-mcp-cli-*-all.jar' ! -name 'original-*' | head -n 1 || true)"
if [[ -z "$jar" ]]; then
  echo "Shaded CLI jar not found under cli/target/. Build with 'mvn -o test-compile package -DskipTests' first." >&2
  exit 1
fi

test_classes="cli/target/test-classes"
if [[ ! -d "$test_classes" ]]; then
  echo "Compiled test harness classes not found under $test_classes. Build with 'mvn -o test-compile package -DskipTests' first." >&2
  exit 1
fi

java -cp "$test_classes:$jar" io.github.hakjuoh.protege_mcp.cli.OfflineEvaluationHarness \
  --fixtures evaluation/fixtures \
  --cli-jar "$jar" \
  --pretty \
  "$@"

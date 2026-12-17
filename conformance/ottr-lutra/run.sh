#!/usr/bin/env bash
# Expands every case in cases/ with the Lutra reference implementation and stores its verdict (X.status) and
# RDF output (X.out) next to a copy of the case, ready for the opt-in LutraTripleDifferentialProbeTest.
#
#   LUTRA_JAR=/path/to/lutra.jar JAVA=/path/to/java21/bin/java conformance/ottr-lutra/run.sh [OUT_DIR]
#
# Lutra needs Java 21 and fetches the standard template library (ax:, o-rdf:) from tpl.ottr.xyz.
set -euo pipefail
: "${LUTRA_JAR:?set LUTRA_JAR to a built lutra.jar}"
JAVA="${JAVA:-java}"
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:-$(mktemp -d)}"
mkdir -p "$out"
cp "$here"/cases/* "$out"/
cd "$out"
for f in *.stottr; do
  b="${f%.stottr}"
  lib=""
  if [ -s "$b.lib" ] && grep -q '::' "$b.lib"; then lib="-l $b.lib -L stottr"; fi
  rc=0
  # shellcheck disable=SC2086
  "$JAVA" -jar "$LUTRA_JAR" -m expand -I stottr -O wottr -f -F stottr --stdout --haltOn=ERROR $lib "$f" > "$b.out" 2> "$b.err" || rc=$?
  if [ "$rc" -ne 0 ] || grep -q ERROR "$b.out" "$b.err" 2>/dev/null; then echo REJECT > "$b.status"; else echo ACCEPT > "$b.status"; fi
done
echo "Lutra results in $out"
echo "Compare: mvn -o -pl core test -Dtest=LutraTripleDifferentialProbeTest -Dlutra.dirs=$out"

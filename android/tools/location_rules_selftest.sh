#!/usr/bin/env bash
# Runs the location consent rules (LocationRules) on a plain JVM, then checks in the source that
# nothing reads or sends a position without asking LocationConsent first.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
OUT="build/location-rules-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -Werror -d "$OUT" \
  src/org/abueloos/os/LocationRules.java tools/LocationRulesSelfTest.java
java -cp "$OUT" org.abueloos.os.LocationRulesSelfTest

python3 tools/location_source_test.py

#!/usr/bin/env bash
# Runs the browser's rules (WebRules) on a plain JVM. They are compiled without android.jar,
# so any Android type creeping into them fails this script.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
OUT="build/web-rules-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -Werror -d "$OUT" \
  src/org/abueloos/os/WebRules.java src/org/abueloos/os/WebLookalike.java \
  src/org/abueloos/os/WebPageMarks.java tools/WebRulesSelfTest.java
java -cp "$OUT" org.abueloos.os.WebRulesSelfTest

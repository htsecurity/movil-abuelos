#!/usr/bin/env bash
# Runs the countdown's pure rules on a plain JVM, then its source checks, and then breaks the app
# one way at a time: every broken copy must be noticed.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
OUT="build/countdown-rules-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -Werror -d "$OUT" \
  src/org/abueloos/os/CountdownRules.java tools/CountdownRulesSelfTest.java
java -cp "$OUT" org.abueloos.os.CountdownRulesSelfTest
python3 -I tools/countdown_source_test.py
python3 -I tools/countdown_mutants.py "$OUT"

#!/usr/bin/env bash
# Runs the sizes of her screens (ScreenRules), the links of a message (SmsRules) and its pages (SmsPages) on a plain JVM,
# then checks that the screens obey them, and then breaks the app one way at a time: every broken
# copy must be noticed.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
OUT="build/screen-rules-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -Werror -d "$OUT" \
  src/org/abueloos/os/ScreenRules.java src/org/abueloos/os/SmsRules.java src/org/abueloos/os/SmsPages.java \
  src/org/abueloos/os/OutsideText.java \
  tools/ScreenRulesSelfTest.java
java -cp "$OUT" org.abueloos.os.ScreenRulesSelfTest
python3 -I tools/screen_source_test.py
python3 -I tools/screen_mutants.py "$OUT"

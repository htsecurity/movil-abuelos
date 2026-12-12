#!/usr/bin/env bash
# Runs her agenda's pure classes (EventText, EventSigning, EventRules, EventSayings, EventRefusals, EventHold)
# on a plain JVM. The exhaustive replay of EventHold is tools/event_hold_replay_selftest.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SRC="src/org/abueloos/os"
OUT="build/event-rules-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -d "$OUT" \
  "$SRC/RemoteSigning.java" "$SRC/SpokenTime.java" "$SRC/EventText.java" "$SRC/EventSigning.java" \
  "$SRC/EventRules.java" "$SRC/EventSayings.java" "$SRC/EventRefusals.java" "$SRC/EventHold.java" \
  tools/EventRulesSelfTest.java
java -cp "$OUT" org.abueloos.os.EventRulesSelfTest

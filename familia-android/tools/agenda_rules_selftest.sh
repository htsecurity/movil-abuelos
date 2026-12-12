#!/usr/bin/env bash
# Runs AgendaRules (familia-android) on a plain JVM: signing vectors and text samples of docs/AGENDA.md,
# the phone's notice-time cases, the status pill and the cloud answers.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SRC_DIR="$(dirname "$(find "$HERE/src" -name AgendaRules.java)")"
OUT="$HERE/build/agenda-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -d "$OUT" "$SRC_DIR/RemoteSigning.java" "$SRC_DIR/AgendaRules.java" "$SRC_DIR/AgendaPreview.java" \
  "$HERE/tools/AgendaRulesSelfTest.java"
java -Dagenda.root="$HERE/.." -cp "$OUT" "$(sed -n 's/^package \(.*\);/\1/p' "$SRC_DIR/AgendaRules.java").AgendaRulesSelfTest"

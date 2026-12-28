#!/usr/bin/env bash
# Runs the WhatsApp notice rules on a plain JVM (no Android type is used).
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
OUT="build/whatsapp-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -nowarn -d "$OUT" src/org/abueloos/os/WhatsAppRules.java tools/WhatsAppSelfTest.java
java -Dstdout.encoding=UTF-8 -cp "$OUT" org.abueloos.os.WhatsAppSelfTest

#!/usr/bin/env bash
# Runs PREGUNTAR's pure classes (AskSafetyRules, AskIntents, AskSayings, AskRss, AskForecast) on a plain JVM.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SRC="src/org/abueloos/os"
OUT="build/ask-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -sourcepath src -encoding UTF-8 --release 11 -d "$OUT" \
  "$SRC/AskSafetyRules.java" "$SRC/AskIntents.java" "$SRC/AskSayings.java" "$SRC/AskRss.java" \
  "$SRC/AskForecast.java" tools/AskSelfTest.java tools/AskWhoSelfTest.java tools/AskCallsSelfTest.java \
  tools/AskKeysSelfTest.java tools/AskDangersSelfTest.java tools/AskCriesSelfTest.java \
  tools/AskFloorSelfTest.java tools/AskHelp343.java
java -cp "$OUT" org.abueloos.os.AskSelfTest
# The hour she hears is the phone's, not Madrid's.
java -Duser.timezone=Atlantic/Canary -cp "$OUT" org.abueloos.os.AskSelfTest Atlantic/Canary \
  "Son las once y media de la noche. 2026-12-29" "11 grados hoy, 20 mañana, llueve por la mañana"
java -Duser.timezone=Europe/Madrid -cp "$OUT" org.abueloos.os.AskSelfTest Europe/Madrid \
  "Son las doce y media de la noche. 2026-12-30" "20 grados hoy, 7 mañana, llueve por la tarde"
python3 -I tools/ask_source_test.py

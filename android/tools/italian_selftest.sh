#!/usr/bin/env bash
# Runs offline. Requires Java 11+ and Python 3. No Android device or SDK required.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -I tools/language_resources_test.py
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 --release 11 -sourcepath src -d "$out" tools/ItalianSelfTest.java tools/AskCallsSelfTest.java tools/AskCriesSelfTest.java \
  tools/AskFloorSelfTest.java tools/AskHelp343.java
java -cp "$out" org.abueloos.os.ItalianSelfTest

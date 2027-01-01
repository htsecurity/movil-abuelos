#!/usr/bin/env bash
# When a finger touched, on which key, and what that key does, on a plain JVM. Needs Java 11+ and Python 3, no Android device or SDK.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 --release 11 -d "$out" src/org/abueloos/os/{TouchTimes,KeyTouch,AfterTouch,CallReturn,KeypadTones}.java \
  tools/{TouchTimes,KeyTouch,KeypadTones}SelfTest.java
for test in TouchTimes KeyTouch KeypadTones; do
  java -cp "$out" "org.abueloos.os.${test}SelfTest"
done
python3 -I tools/touch_times_source_test.py

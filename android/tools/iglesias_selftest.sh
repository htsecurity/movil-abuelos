#!/usr/bin/env bash
# Tests both public maps, the visit boundary and the closed family command format offline.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d)
trap 'rm -rf "$dest"' EXIT
python3 -B tools/iglesias/pruebas.py
python3 -I tools/iglesias/integracion.py
javac -encoding UTF-8 --release 11 -Xlint:all,-options -Werror -sourcepath src -d "$dest" tools/Church{,Switch}SelfTest.java
java -cp "$dest" org.abueloos.os.ChurchSelfTest tools/voice_assets/iglesias
java -cp "$dest" org.abueloos.os.ChurchSwitchSelfTest

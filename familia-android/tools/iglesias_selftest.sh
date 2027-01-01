#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d)
trap 'rm -rf "$dest"' EXIT
javac -encoding UTF-8 --release 11 -Xlint:all,-options -Werror -sourcepath src -d "$dest" tools/ChurchSettingSelfTest.java
java -cp "$dest" org.abueloos.familia.ChurchSettingSelfTest

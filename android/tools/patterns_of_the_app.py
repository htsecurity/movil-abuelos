#!/usr/bin/env python3
"""For android_engine_check.sh: prints the classes of the app that hold a Pattern, and writes the patterns that are
written whole inside a method (matches, replaceAll, replaceFirst, split) to a Java class, as they are in the source."""
from pathlib import Path
import re
import sys

SRC = Path("src/org/abueloos/os")
STRING = r'"(?:[^"\\\n]|\\.)*"'
CALL = re.compile(r'\.(?:matches|replaceAll|replaceFirst|split)\(\s*(' + STRING + r')\s*[,)]')

holders, inside = [], []
for path in sorted(SRC.glob("*.java")):
    text = path.read_text(encoding="utf-8")
    if "Pattern.compile(" in text:
        holders.append(path.stem)
    inside += [(path.stem, literal) for literal in dict.fromkeys(CALL.findall(text))]
if not holders or not inside:
    raise SystemExit("FAIL: no patterns found in " + str(SRC))

rows = "".join(f'            {{"{name}", {literal}}},\n' for name, literal in inside)
Path(sys.argv[1]).write_text("package org.abueloos.os;\n\nfinal class PatternsOfTheApp {\n    static final String[][] INSIDE_METHODS = {\n"
                             + rows + "    };\n\n    private PatternsOfTheApp() {}\n}\n", encoding="utf-8")
print(" ".join(holders))

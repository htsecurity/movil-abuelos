#!/usr/bin/env python3
"""Source checks for the location consent: every method that touches a position asks for the yes
itself, only the panel can give it, and changing the person or the cloud ends it."""
from pathlib import Path
import re
import sys

SRC = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / "src/org/abueloos/os"
READS = re.compile(r"\.(getLastKnownLocation|getCurrentLocation|requestLocationUpdates|requestSingleUpdate|addProximityAlert)\s*\(")
SENDS = re.compile(r'put\("(latitude|longitude)",(?!\s*JSONObject\.NULL)')
GUARD = re.compile(r"LocationConsent\.allowed\(|\bmayUseLocation\(\)")
METHOD = re.compile(r"^    (?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|private|protected|static|final|synchronized)\s+)*[\w<>\[\].]+\s+(\w+)\s*\([^;{]*\)[^;{]*\{", re.M)
# startLocationUpdates is private and only runs after ensureLocationUpdates has asked.
VOUCHED = {("AbueloCoreService.java", "startLocationUpdates"): "ensureLocationUpdates"}


def code(path):
    text = path.read_text(encoding="utf-8")
    return re.sub(r"/\*.*?\*/|(?<![:\"])//[^\n]*", "", text, flags=re.S)


def methods(text):
    for m in METHOD.finditer(text):
        depth, i = 1, m.end()
        while depth and i < len(text):
            depth += {"{": 1, "}": -1}.get(text[i], 0)
            i += 1
        yield m.group(1), text[m.end():i]


def body(name, method):
    found = [b for n, b in methods(code(SRC / name)) if n == method]
    if not found:
        raise SystemExit(f"FAIL: {name} has no method {method}")
    return found[0]


errors, touched = [], []
for path in sorted(SRC.glob("*.java")):
    text = code(path)
    uses = len(READS.findall(text)) + len(SENDS.findall(text))
    seen = 0
    for name, block in methods(text):
        hits = len(READS.findall(block)) + len(SENDS.findall(block))
        if not hits:
            continue
        seen += hits
        touched.append(f"{path.name}:{name}")
        first = min(m.start() for r in (READS, SENDS) for m in r.finditer(block))
        if (path.name, name) in VOUCHED:
            caller = VOUCHED[path.name, name]
            callers = [n for n, b in methods(text) if re.search(rf"\b{name}\(\)", b)]
            before = body(path.name, caller).split(f"{name}()")[0]
            if callers != [caller] or not GUARD.search(before):
                errors.append(f"{path.name}:{name} can run without the yes (callers: {callers})")
        elif not GUARD.search(block[:first]):
            errors.append(f"{path.name}:{name} uses a position without asking for the yes first")
    if seen < uses:
        errors.append(f"{path.name}: a position is used outside the methods this test can read")
    if path.name != "LocationConsent.java" and re.search(r"setLocationEnabled\(|(?<!checkSelfPermission\()Manifest\.permission\.ACCESS_\w*LOCATION", text) \
            and path.name != "LocationPanel.java":
        errors.append(f"{path.name} handles Android's location permission or switch")
    if path.name != "LocationPanel.java" and re.search(r"LocationConsent\.(accept|giveAgain)\(", text):
        errors.append(f"{path.name} gives the yes; only the panel on the phone may")
    if path.name not in ("LocationConsent.java", "LocationCleanup.java") and re.search(r"LocationConsent\.prefs\(|accepted_scope|\"location_consent\"", text):
        errors.append(f"{path.name} touches the stored yes; only LocationConsent may")
if "LocationConsent.allowed(" not in body("AbueloCoreService.java", "mayUseLocation"):
    errors.append("AbueloCoreService.mayUseLocation does not ask for the yes")
if len(touched) < 4:
    errors.append(f"found only {touched}: this test no longer sees where positions are used")
for setter in ("setSupabaseConfig", "setElderId", "chooseElder"):
    if "LocationConsent.forgetIfMoved(" not in body("AbueloStore.java", setter):
        errors.append(f"AbueloStore.{setter} does not end the yes")
if errors:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(errors))
print("Location source checks passed: " + ", ".join(touched))

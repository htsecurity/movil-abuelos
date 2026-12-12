#!/usr/bin/env bash
# Replays the agenda deletion design model's exhaustive search (014, the family apps, her phone) with
# her phone played by the REAL EventHold / EventRefusals (tools/EventHoldReplaySelfTest.java): no
# invariant may fail. Then mutates EventHold.java one line at a time: every mutant must be caught.
# REPLAY_DEPTH (default 7) / REPLAY_DEPTH2 (default 5): search depth with one / two event ids.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
export REPLAY_DEPTH="${REPLAY_DEPTH:-7}" REPLAY_DEPTH2="${REPLAY_DEPTH2:-5}"
SRC="src/org/abueloos/os"
OUT="build/event-hold-replay"
CLASSES=(RemoteSigning SpokenTime EventText EventSigning EventRules EventSayings EventRefusals EventHold)
compile() { # $1 = source dir, $2 = output dir
  rm -rf "$2" && mkdir -p "$2"
  local files=()
  for c in "${CLASSES[@]}"; do files+=("$1/$c.java"); done
  javac -encoding UTF-8 --release 11 -Xlint:all -d "$2" "${files[@]}" tools/EventHoldReplaySelfTest.java
}
compile "$SRC" "$OUT/real"
java -cp "$OUT/real" org.abueloos.os.EventHoldReplaySelfTest gate | grep -v "^   covered"

# name ~ exact line in EventHold.java ~ its replacement
MUTANTS=(
  "vanished-is-deleted~w.vanished.add(id);~w.vanished.add(id); w.next.remove(id);"
  "deletion-unverified~boolean verified = EventSigning.verifiesDeletion(w.code, w.elderId, r.id, r.signedAt, r.sig);~boolean verified = true;"
  "deletion-any-age~if (verified \&\& r.signedAt > newerThan) {~if (verified) {"
  "row-date-decides~if (inUse(r, w.today) || (h != null \&\& inUse(h, w.today))) w.refused~if (inUse(r, w.today)) w.refused"
  "no-republish~if (e != null \&\& heldIds.contains(id)) republish.add(e);~if (e == null \&\& heldIds.contains(id)) republish.add(e);"
  "no-tombstone-refusal~w.refused.add(new String[]{r.id, r.sig, EventRules.REFUSED_DELETION});~w.accepted.size();"
  "refusal-outlives-event~if (!res.paired || !res.complete) return null;~if (res.paired) return null;"
  "clears-standing-refusal~if (standing.contains(row[0])) continue;~if (standing.contains(row[1])) continue;"
)
missed=0
for m in "${MUTANTS[@]}"; do
  IFS='~' read -r name from to <<< "$m"
  from="${from//\\&/&}"; to="${to//\\&/&}"
  dir="$OUT/mut-$name"
  rm -rf "$dir" && mkdir -p "$dir/src"
  for c in "${CLASSES[@]}"; do cp "$SRC/$c.java" "$dir/src/"; done
  FROM="$from" TO="$to" python3 -I -c '
import os, sys
p = sys.argv[1]; s = open(p, encoding="utf-8").read(); f = os.environ["FROM"]
if s.count(f) != 1: sys.exit("mutant line not found once: " + f)
open(p, "w", encoding="utf-8").write(s.replace(f, os.environ["TO"]))' "$dir/src/EventHold.java"
  compile "$dir/src" "$dir/classes"
  if java -cp "$dir/classes" org.abueloos.os.EventHoldReplaySelfTest mutant "$name" > "$dir/run.log" 2>&1; then
    echo "mutant $name: CAUGHT ($(grep -m1 -o 'VIOLATION P[0-9]*' "$dir/run.log"))"
  else
    echo "mutant $name: NOT CAUGHT"; missed=$((missed + 1))
  fi
done
[ "$missed" -eq 0 ] && echo "== event hold replay: all mutants caught" || { echo "== $missed mutant(s) not caught"; exit 1; }

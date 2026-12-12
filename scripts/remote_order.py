#!/usr/bin/env python3
"""Signs and queues an order for the grandparent's phone (reference implementation).

The phone and both family apps must produce exactly the same signature as this script.
Format: docs/REMOTE_ORDERS.md §2.

    python3 scripts/remote_order.py selftest
    python3 scripts/remote_order.py sign  KIND TARGET [--label L] [--args JSON] --code XXXX-XXXX-XXXX-XXXX
    python3 scripts/remote_order.py send  KIND TARGET [--label L] [--args JSON] --code XXXX-XXXX-XXXX-XXXX
    python3 scripts/remote_order.py list
    python3 scripts/remote_order.py sign-event --title T --date YYYY-MM-DD [--time HH:MM] [--place P]
            [--repeat none|weekly|yearly] [--no-day-before] [--no-same-day] [--lead 60]
            [--id UUID] [--signed-at MS] [--elder ID] --code XXXX-XXXX-XXXX-XXXX
    python3 scripts/remote_order.py sign-event-delete --id UUID [--signed-at MS] [--elder ID]
            --code XXXX-XXXX-XXXX-XXXX
    python3 scripts/remote_order.py event-id [--seed UUID] [--elder ID]

`sign` prints the row as JSON, ready for the phone's TEST_ORDER action over adb
(docs/REMOTE_ORDERS.md §5). `send` inserts it into elder_commands with the anon key and waits
for the phone's answer. `list` shows the last 10 orders. The pairing code is the one shown on
the phone (FAMILIA screen > Vincular la app de la familia).

`sign-event` prints a signed row of elder_events (her agenda, docs/AGENDA.md §3), for tests:
the family apps sign the same canonical text. The elder id comes from --elder or the env file.
A new id (no --id) is bound to the elder (docs/AGENDA.md §3, «Identificador de una cita»), as 014
requires. `sign-event-delete` prints the body of a signed deletion (PATCH active=false, sig,
signed_at; «Firma de un borrado»). `event-id` prints a random id (or --seed) bound to the elder.

Reads the cloud from the env file (--env, default .env at the repo root, the same keys as
scripts/connect_cloud.sh): ABUELOOS_SUPABASE_URL, ABUELOOS_SUPABASE_ANON_KEY, ABUELOOS_ELDER_ID.
A key missing from the file is taken from the environment.
Never prints keys. Uses only the anon key.
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import os
import ssl
import sys
import time
import urllib.request
import uuid
from datetime import date
from datetime import time as dt_time
from pathlib import Path
from typing import Any, Mapping, Sequence

ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
CODE_LENGTH = 16
KINDS = frozenset({"hide_app", "show_app", "open_app", "add_button", "remove_button", "refresh_apps",
                   "set_volume"})
ROOT = Path(__file__).resolve().parent.parent
DEFAULT_ENV = ROOT / ".env"
TEST_CODE = "ABCD-EFGH-JKLM-NPQR"
SYSTEM_CA = Path("/etc/ssl/cert.pem")  # macOS; elsewhere Python's own default store is used
HTTP_TIMEOUT_S = 30
POLL_EVERY_S = 3

# Env file keys, in order of preference. code is empty: the pairing code comes from --code.
ENV_NAMES: Mapping[str, Sequence[str]] = {
    "url": ("ABUELOOS_SUPABASE_URL",),
    "key": ("ABUELOOS_SUPABASE_ANON_KEY",),
    "elder": ("ABUELOOS_ELDER_ID",),
    "code": (),
}

# (id, elder_id, kind, target, label, args, issued_at) signed with TEST_CODE -> sig
VECTORS = (
    (("3f2b8c1e-5d6a-4b7c-9e8f-0a1b2c3d4e5f", "demo", "open_app",
      "com.google.android.youtube", "", "{}", 1765200000000),
     "oxCsDrJwBaMuhI6K35nyYlPWWMcVPuKwtBUYRSP1SGE="),
    (("9a8b7c6d-1111-2222-3333-444455556666", "demo", "add_button",
      "https://www.rtve.es/play/radio/", "RADIO NACIONAL", '{"emoji":"📻"}', 1765200000000),
     "5nyvQizqQy54zEgYYU5UlOwuxwWd7TJVPy4uiCv4qnI="),
)

# Her agenda (docs/AGENDA.md §3): a different first line, so an event signature never passes
# as an order. (elder_id, id, title, place, event_date, event_time, repeat, remind_day_before,
# remind_same_day, lead_minutes, signed_at) signed with TEST_CODE -> sig. Cross-checked with
# `openssl dgst -sha256 -hmac ABCDEFGHJKLMNPQR -binary | base64` over the canonical text.
EVENT_MAGIC = "agenda-v1"
EVENT_REPEATS = ("none", "weekly", "yearly")
EVENT_LEADS = (15, 30, 60, 120, 180)
EVENT_VECTORS = (
    (("demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", "Médico de cabecera", "Centro de salud",
      "2026-12-17", "10:00", "none", True, True, 60, 1765900000000),
     "fiyaEPctYPNNdludFdz5J6Yc18FSaqSYo08e2JqA6CA="),
    (("demo", "0b9e8d7c-6a5f-4e3d-9c2b-1a0f9e8d7c6b", "Cumpleaños de Pilar 🎂", "",
      "1948-02-29", "", "yearly", True, False, 60, 1765900000000),
     "6EO47rpVOwxAbaWEmguOlmcaVj4xmBnfw+zBNY3Vp4k="),
    (("demo", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", "Peluquería", "Calle Mayor 12, 2.º",
      "2026-12-15", "07:30", "weekly", False, True, 180, 1765912345678),
     "XmI8PQnw+ScSfMs4Gj43k5y57qNOW1D/fEGAx1s30Ds="),
)

# A deletion (docs/AGENDA.md §3, «Firma de un borrado»): its own first line and four lines, so it is
# never confused with an event signature nor the other way round. (elder_id, id, signed_at) signed
# with TEST_CODE -> sig; cross-checked with openssl.
EVENT_DELETE_MAGIC = "agenda-delete-v1"
EVENT_DELETE_VECTORS = (
    (("demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000),
     "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4="),
    (("demo", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", 1765912345679),
     "Cy3Q2W8svJylKwPGS7TKGMt16RUYKN6OK4GGwAVzY8M="),
)

# An event id bound to its elder (docs/AGENDA.md §3, «Identificador de una cita»; 014's
# agenda_event_id): (elder_id, seed id) -> bound id; cross-checked with openssl and PostgreSQL.
EVENT_ID_VECTORS = (
    (("demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"), "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b"),
    (("casa_prueba", "eeeeeeee-0000-4000-8000-000000000001"), "c18cbc37-c5da-5f7f-8000-000000000001"),
    (("demo2", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"), "b62422c6-b00e-3c2c-8a7b-9c0d1e2f3a4b"),
)


def normalize_code(code: str) -> str:
    norm = "".join(ch for ch in code.upper() if ch not in "- ")
    if len(norm) != CODE_LENGTH or any(ch not in ALPHABET for ch in norm):
        raise ValueError(f"pairing code must be {CODE_LENGTH} characters of {ALPHABET}")
    return norm


def canonical(cid: str, elder_id: str, kind: str, target: str, label: str, args: str,
              issued_at: int) -> str:
    return "\n".join(["v1", cid, elder_id, kind, target, label, args, str(issued_at)])


def sign(code: str, cid: str, elder_id: str, kind: str, target: str, label: str, args: str,
         issued_at: int) -> str:
    key = normalize_code(code).encode("utf-8")
    msg = canonical(cid, elder_id, kind, target, label, args, issued_at).encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode("ascii")


def event_canonical(elder_id: str, eid: str, title: str, place: str, event_date: str, event_time: str,
                    repeat: str, remind_day_before: bool, remind_same_day: bool, lead_minutes: int,
                    signed_at: int) -> str:
    """docs/AGENDA.md §3: event_time is HH:MM or "" (all day); booleans are true/false."""
    return "\n".join([EVENT_MAGIC, elder_id, eid, title, place, event_date, event_time, repeat,
                      "true" if remind_day_before else "false", "true" if remind_same_day else "false",
                      str(lead_minutes), str(signed_at)])


def sign_event(code: str, *fields: Any) -> str:
    key = normalize_code(code).encode("utf-8")
    msg = event_canonical(*fields).encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode("ascii")


def event_delete_canonical(elder_id: str, eid: str, signed_at: int) -> str:
    return "\n".join([EVENT_DELETE_MAGIC, elder_id, eid, str(signed_at)])


def sign_event_delete(code: str, elder_id: str, eid: str, signed_at: int) -> str:
    key = normalize_code(code).encode("utf-8")
    msg = event_delete_canonical(elder_id, eid, signed_at).encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode("ascii")


def bind_event_id(elder_id: str, seed: str) -> str:
    """seed (a lowercase UUID) bound to elder_id: the first 16 hex digits are those of
    sha256(elder_id + "/" + the seed's last 17 characters); a bound id binds to itself."""
    x = str(uuid.UUID(seed))
    h = hashlib.sha256(f"{elder_id}/{x[19:]}".encode("utf-8")).hexdigest()
    return f"{h[:8]}-{h[8:12]}-{h[12:16]}{x[18:]}"


def read_env(path: Path) -> dict[str, str]:
    """KEY=value lines of an env file, without executing it. Missing file -> empty."""
    if not path.is_file():
        return {}
    env: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def first_value(env: Mapping[str, str], names: Sequence[str]) -> str:
    for name in names:
        value = env.get(name, "") or os.environ.get(name, "")
        if value:
            return value
    return ""


def cloud(env: Mapping[str, str], names: Mapping[str, Sequence[str]]) -> tuple[str, str, str]:
    url, key, elder = (first_value(env, names[k]) for k in ("url", "key", "elder"))
    missing = [names[k][0] for k, v in (("url", url), ("key", key), ("elder", elder)) if not v]
    if missing:
        sys.exit("missing in the env file: " + ", ".join(missing))
    return url.rstrip("/"), key, elder


def pairing_code(cli_code: str, env: Mapping[str, str], names: Mapping[str, Sequence[str]]) -> str:
    code = cli_code or first_value(env, names["code"])
    if not code:
        sys.exit("needs --code with the pairing code shown on the phone")
    try:
        normalize_code(code)
    except ValueError as e:
        sys.exit(str(e))
    return code


def rest(url: str, key: str, method: str, path: str, body: object | None = None,
         prefer: str | None = None) -> Any:
    headers = {"apikey": key, "Content-Type": "application/json"}
    if key.startswith("eyJ"):
        headers["Authorization"] = "Bearer " + key
    if prefer:
        headers["Prefer"] = prefer
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(f"{url}/rest/v1/{path}", data=data, method=method, headers=headers)
    ctx = None
    if url.startswith("https"):
        ctx = ssl.create_default_context(cafile=str(SYSTEM_CA)) if SYSTEM_CA.is_file() \
            else ssl.create_default_context()
    with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT_S, context=ctx) as r:
        raw = r.read().decode("utf-8")
    return json.loads(raw) if raw else None


def make_row(elder: str, code: str, kind: str, target: str, label: str, args: str,
             kinds: frozenset[str] = KINDS, created_by: str = "remote_order.py") -> dict:
    if kind not in kinds:
        sys.exit(f"unknown kind {kind!r}; known: {', '.join(sorted(kinds))}")
    try:
        json.loads(args)  # signed byte for byte, so it must already be the final JSON text
    except json.JSONDecodeError as e:
        sys.exit(f"--args is not valid JSON: {e}")
    cid, issued = str(uuid.uuid4()), int(time.time() * 1000)
    return {"id": cid, "elder_id": elder, "kind": kind, "target": target, "label": label,
            "args": args, "issued_at": issued,
            "sig": sign(code, cid, elder, kind, target, label, args, issued),
            "created_by": created_by}


def selftest(vectors: Sequence[tuple[tuple, str]] = VECTORS) -> int:
    bad = 0
    for fields, expected in vectors:
        got = sign(TEST_CODE, *fields)
        print(("OK  " if got == expected else "BAD ") + fields[2], got)
        bad += got != expected
    for fields, expected in EVENT_VECTORS:
        got = sign_event(TEST_CODE, *fields)
        print(("OK  " if got == expected else "BAD ") + "event " + fields[1], got)
        bad += got != expected
    for fields, expected in EVENT_DELETE_VECTORS:
        got = sign_event_delete(TEST_CODE, *fields)
        print(("OK  " if got == expected else "BAD ") + "deletion " + fields[1], got)
        bad += got != expected
    # Domain separation: vector 1's event sig is not a deletion of its id, and D-1 is no event sig.
    e1 = EVENT_VECTORS[0]
    not_del = sign_event_delete(TEST_CODE, "demo", e1[0][1], 1765900000000) != e1[1]
    d1 = EVENT_DELETE_VECTORS[0][1]
    not_event = all(sign_event(TEST_CODE, *f) != d1 for f, _ in EVENT_VECTORS)
    print(("OK  " if not_del and not_event else "BAD ") + "an event sig never passes as a deletion, nor back")
    bad += not (not_del and not_event)
    for (elder, seed), expected in EVENT_ID_VECTORS:
        got = bind_event_id(elder, seed)
        ok = got == expected and bind_event_id(elder, got) == got
        print(("OK  " if ok else "BAD ") + f"event id {elder} {seed}", got)
        bad += not ok
    other = bind_event_id("demo2", EVENT_ID_VECTORS[0][1])
    print(("OK  " if other != EVENT_ID_VECTORS[0][1] else "BAD ") + "an id bound to demo does not fit demo2")
    bad += other == EVENT_ID_VECTORS[0][1]
    try:
        normalize_code("ABCD-EFGH-JKLM-NPQ1")
        print("BAD code with 1 accepted")
        bad += 1
    except ValueError:
        print("OK  code with 1 refused")
    return 1 if bad else 0


def make_event_row(a: argparse.Namespace, elder: str, code: str) -> dict:
    """A signed elder_events row as the family apps send it (docs/AGENDA.md §2-3)."""
    try:
        event_date = date.fromisoformat(a.date).isoformat()
        event_time = time_of_day(a.time)
    except ValueError as e:
        sys.exit(f"bad --date or --time: {e}")
    if a.repeat not in EVENT_REPEATS:
        sys.exit(f"--repeat must be one of {', '.join(EVENT_REPEATS)}")
    if a.lead not in EVENT_LEADS:
        sys.exit(f"--lead must be one of {', '.join(map(str, EVENT_LEADS))}")
    eid = a.id or bind_event_id(elder, str(uuid.uuid4()))
    signed_at = a.signed_at or int(time.time() * 1000)
    fields = (elder, eid, a.title, a.place, event_date, event_time, a.repeat, not a.no_day_before,
              not a.no_same_day, a.lead, signed_at)
    return {"id": eid, "elder_id": elder, "title": a.title, "place": a.place, "event_date": event_date,
            "event_time": event_time or None, "repeat": a.repeat, "remind_day_before": not a.no_day_before,
            "remind_same_day": not a.no_same_day, "lead_minutes": a.lead, "signed_at": signed_at,
            "sig": sign_event(code, *fields)}


def time_of_day(raw: str) -> str:
    """"" (all day) or HH:MM with two digits each, as the canonical text needs it."""
    if not raw:
        return ""
    hh, mm = raw.split(":")
    t = dt_time(int(hh), int(mm))
    return f"{t.hour:02d}:{t.minute:02d}"


def wait_for_phone(url: str, key: str, cid: str, wait_s: int) -> int:
    deadline = time.time() + wait_s
    status = "pending"
    while time.time() < deadline:
        got = rest(url, key, "GET", f"elder_commands?id=eq.{cid}&select=status,result")
        if not got:
            print("the order is no longer visible")
            return 3
        status, result = got[0]["status"], got[0]["result"]
        if status not in ("pending", "running"):
            print(status, "-", result)
            return 0 if status == "done" else 2
        time.sleep(POLL_EVERY_S)
    print("still", status, "after", wait_s, "s")
    return 3


def main(argv: Sequence[str] | None = None, *, kinds: frozenset[str] = KINDS,
         vectors: Sequence[tuple[tuple, str]] = VECTORS,
         env_names: Mapping[str, Sequence[str]] = ENV_NAMES, default_env: Path = DEFAULT_ENV,
         created_by: str = "remote_order.py") -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("cmd", choices=["selftest", "sign", "send", "list", "sign-event", "sign-event-delete",
                                   "event-id"])
    p.add_argument("kind", nargs="?", help=", ".join(sorted(kinds)))
    p.add_argument("target", nargs="?", default="")
    p.add_argument("--label", default="")
    p.add_argument("--args", default="{}", help="JSON text, signed as is (e.g. '{\"emoji\":\"📻\"}')")
    p.add_argument("--code", default="", help="pairing code shown on the phone")
    p.add_argument("--env", default=str(default_env))
    p.add_argument("--wait", type=int, default=90, help="seconds to wait for the phone (send)")
    ev = p.add_argument_group("sign-event (docs/AGENDA.md)")
    ev.add_argument("--title", default="")
    ev.add_argument("--place", default="")
    ev.add_argument("--date", default="", help="YYYY-MM-DD, her wall clock")
    ev.add_argument("--time", default="", help="HH:MM, her wall clock; empty = all day")
    ev.add_argument("--repeat", default="none")
    ev.add_argument("--no-day-before", action="store_true", help="no notice the evening before")
    ev.add_argument("--no-same-day", action="store_true", help="no notice on the day")
    ev.add_argument("--lead", type=int, default=60, help="minutes before, for the notice on the day")
    ev.add_argument("--id", default="", help="event id (default: a new UUID)")
    ev.add_argument("--signed-at", type=int, default=0, help="epoch ms (default: now)")
    ev.add_argument("--elder", default="", help="elder id (default: from the env file)")
    ev.add_argument("--seed", default="", help="event-id: the UUID to bind (default: a new one)")
    a = p.parse_args(argv)
    if a.cmd == "selftest":
        return selftest(vectors)
    env = read_env(Path(a.env))
    if a.cmd == "list":
        url, key, elder = cloud(env, env_names)
        rows = rest(url, key, "GET", f"elder_commands?elder_id=eq.{elder}&order=created_at.desc&limit=10"
                    "&select=id,kind,target,label,status,result,created_at")
        print(json.dumps(rows, ensure_ascii=False, indent=1))
        return 0
    if a.cmd == "sign-event":
        if not a.title or not a.date:
            p.error("sign-event needs --title and --date")
        code = pairing_code(a.code, env, env_names)
        elder = a.elder or first_value(env, env_names["elder"]) or sys.exit("needs --elder or the elder id in the env file")
        print(json.dumps(make_event_row(a, elder, code), ensure_ascii=False, separators=(",", ":")))
        return 0
    if a.cmd == "event-id":
        elder = a.elder or first_value(env, env_names["elder"]) or sys.exit("needs --elder or the elder id in the env file")
        try:
            print(bind_event_id(elder, a.seed or str(uuid.uuid4())))
        except ValueError as e:
            sys.exit(f"bad --seed: {e}")
        return 0
    if a.cmd == "sign-event-delete":
        if not a.id:
            p.error("sign-event-delete needs --id")
        code = pairing_code(a.code, env, env_names)
        elder = a.elder or first_value(env, env_names["elder"]) or sys.exit("needs --elder or the elder id in the env file")
        signed_at = a.signed_at or int(time.time() * 1000)
        body = {"active": False, "sig": sign_event_delete(code, elder, a.id, signed_at), "signed_at": signed_at}
        print(json.dumps(body, separators=(",", ":")))
        return 0
    if not a.kind:
        p.error("KIND is required for sign and send")
    code = pairing_code(a.code, env, env_names)
    if a.cmd == "sign":
        elder = first_value(env, env_names["elder"]) or sys.exit("missing the elder id in the env file")
        row = make_row(elder, code, a.kind, a.target, a.label, a.args, kinds, created_by)
        print(json.dumps(row, ensure_ascii=False, separators=(",", ":")))
        return 0
    url, key, elder = cloud(env, env_names)
    row = make_row(elder, code, a.kind, a.target, a.label, a.args, kinds, created_by)
    rest(url, key, "POST", "elder_commands", row, "return=minimal")
    print("queued", row["id"], row["kind"], row["target"] or row["label"])
    return wait_for_phone(url, key, row["id"], a.wait)


if __name__ == "__main__":
    sys.exit(main())

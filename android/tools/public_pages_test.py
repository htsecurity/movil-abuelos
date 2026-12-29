#!/usr/bin/env python3
"""The public pages say what this version does: the guides link to the version of the manifest, and the
privacy page and the READMEs tell what the family's cloud keeps and since when location asks first."""
from html import unescape
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
READMES = ["README.md", "README.en.md", "README.fr.md", "README.pt.md"]
GUIDES = READMES + ["android/ITALIANO.md"]
CONSENT_VERSION = "3.4.3"  # up to 3.4.2, full protection turned location on by itself

errors = []


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def section(page, anchor):
    """The words of the page from the heading with that id to the next heading."""
    found = re.search(rf'<h2 id="{anchor}">.*?(?=<h2|</main>)', page, re.S)
    if not found:
        raise SystemExit(f"FAIL: privacidad.html has no section #{anchor}")
    return " ".join(unescape(re.sub(r"<[^>]+>", " ", found.group())).split())


def expect(where, text, *words):
    errors.extend(f"{where}: does not say «{w}»" for w in words if w.lower() not in text.lower())


version = re.search(r'android:versionName="([^"]+)"', read("android/AndroidManifest.xml")).group(1)
for name in GUIDES:
    links = re.findall(r"/download/v([\d.]+)/AbueloOS-([\d.]+)\.apk", read(name))
    if not links:
        errors.append(f"{name}: no link to the AbueloOS APK")
    errors.extend(f"{name}: links to {'/'.join(link)}, the manifest says {version}"
                  for link in links if link != (version, version))
    # What people read in the link says the same version as the file it brings.
    errors.extend(f"{name}: the link says {said}, the manifest says {version}"
                  for said in re.findall(r"\[[^\]]*?AbueloOS ([\d.]+)[^\]]*\]\([^)]*AbueloOS-[\d.]+\.apk", read(name))
                  if said != version)

for name in READMES:
    points = [p for p in re.split(r"\n(?=- |\n)", read(name)) if p.startswith("- ") and "10 min" in " ".join(p.split())]
    if len(points) != 1:
        errors.append(f"{name}: {len(points)} privacy points about location, expected 1")
    for point in points:
        expect(f"{name}, location", point, CONSENT_VERSION)

privacy = read("docs/privacidad.html")
expect("#ubicacion", section(privacy, "ubicacion"), f"Desde la versión {CONSENT_VERSION}", "En las versiones anteriores")
# Every kind of place that elder_geofences accepts.
places = {"church": "iglesia", "clinic": "médico", "home": "casa"}
schema = read("backend/supabase/migrations/001_abuelo_multitenant.sql")
kinds = re.findall(r"'(\w+)'", re.search(r"check \(kind in \(([^)]*'church'[^)]*)\)\)", schema).group(1))
expect("#nube", section(privacy, "nube"), "lugares", *(places.get(kind, kind) for kind in kinds))
expect("#contacto", section(privacy, "contacto"), "WhatsApp", "12 meses", "consentimiento", "limitar", "oponerte", "llevártelos")

if errors:
    raise SystemExit("FAIL\n" + "\n".join(errors))
print(f"PASS public pages of {version}")

#!/usr/bin/env python3
"""Gagalkan CI kalau pola bug isolasi v0.1.0/v0.2.0 muncul lagi.

Bug lama: android:process pada <activity-alias> adalah atribut invalid
yang diam-diam diabaikan Android, jadi semua slot jalan di proses main
dan berbagi profil WebView default. Manifest yang benar: 20 activity
nyata WebSlot<N>Activity, masing-masing android:process=":web<N>",
dan nol activity-alias slot.
"""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
root = pathlib.Path(__file__).resolve().parent.parent
manifest = root / "app/src/main/AndroidManifest.xml"
tree = ET.parse(manifest)
app = tree.getroot().find("application")
errors = []

aliases = app.findall("activity-alias")
for alias in aliases:
    if alias.get(f"{NS}process") is not None:
        errors.append(
            f"activity-alias {alias.get(f'{NS}name')} memakai android:process "
            "(diabaikan Android — bug isolasi v0.2.0)"
        )
    if re.search(r"WebSlot\d+$", alias.get(f"{NS}name") or ""):
        errors.append(f"activity-alias slot lama masih ada: {alias.get(f'{NS}name')}")

activities = {
    a.get(f"{NS}name"): a.get(f"{NS}process") for a in app.findall("activity")
}
for n in range(1, 21):
    name = f".WebSlot{n}Activity"
    if name not in activities:
        errors.append(f"activity slot hilang: {name}")
    elif activities[name] != f":web{n}":
        errors.append(f"{name} process={activities[name]!r}, harus ':web{n}'")

src = root / "app/src/main/java/com/arbdevai/webclone"
slots_kt = (src / "WebSlotActivities.kt").read_text()
for n in range(1, 21):
    if f"class WebSlot{n}Activity : WebViewActivity()" not in slots_kt:
        errors.append(f"subclass hilang: WebSlot{n}Activity")
if "open class WebViewActivity" not in (src / "WebViewActivity.kt").read_text():
    errors.append("WebViewActivity harus open class")
if "setDataDirectorySuffix" not in (src / "WebCloneApp.kt").read_text():
    errors.append("setDataDirectorySuffix hilang dari WebCloneApp")

if errors:
    print("VERIFY MANIFEST GAGAL:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("verify_manifest OK: 20 activity slot nyata :web1-:web20, nol alias slot")

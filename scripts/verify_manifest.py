#!/usr/bin/env python3
"""Gagalkan CI kalau pola bug isolasi v0.1.0/v0.2.0 muncul lagi.

Dibawa dari main (v0.2.1, satu flavor) dan diadaptasi untuk dua flavor
di v0.3.0. Bug lama: android:process pada <activity-alias> adalah
atribut invalid yang diam-diam diabaikan Android, jadi semua slot jalan
di proses main dan berbagi profil WebView default.

Manifest yang benar sekarang:
- flavor webview: 20 activity nyata WebSlot<N>Activity, masing-masing
  android:process=":web<N>", nol activity-alias ber-process.
- flavor gecko: 20 activity nyata WebSlot<N>Activity TANPA proses
  terpisah (satu GeckoRuntime, isolasi contextId per slot), nol
  activity-alias ber-process.
- manifest main: nol activity-alias ber-process / alias slot.

Pemeriksaan source lama dari main dipertahankan, disesuaikan ke struktur
dua flavor: subclass di SlotActivities.kt (main), `open class
WebViewActivity` di kedua flavor, `setDataDirectorySuffix` di
WebCloneApp flavor webview, dan pemakaian `contextId` sesi di flavor
gecko. Script ini melengkapi verify_slot_components.py (nama class
slot tidak dibangun dari packageName flavor + cek dex APK); keduanya
jalan di CI.
"""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
root = pathlib.Path(__file__).resolve().parent.parent
errors = []


def check_aliases(source_set):
    manifest = root / f"app/src/{source_set}/AndroidManifest.xml"
    tree = ET.parse(manifest)
    app = tree.getroot().find("application")
    if app is None:
        errors.append(f"manifest {source_set}: <application> hilang")
        return {}
    for alias in app.findall("activity-alias"):
        if alias.get(f"{NS}process") is not None:
            errors.append(
                f"manifest {source_set}: activity-alias "
                f"{alias.get(f'{NS}name')} memakai android:process "
                "(diabaikan Android — bug isolasi v0.2.0)"
            )
        if re.search(r"WebSlot\d+Activity$", alias.get(f"{NS}name") or ""):
            errors.append(
                f"manifest {source_set}: activity-alias slot lama "
                f"masih ada: {alias.get(f'{NS}name')}"
            )
    return {
        a.get(f"{NS}name"): a.get(f"{NS}process")
        for a in app.findall("activity")
    }


# Manifest main tidak boleh menyelundupkan alias slot ber-process.
check_aliases("main")

# Flavor webview: 20 activity slot nyata di proses :web<N>.
webview_activities = check_aliases("webview")
for n in range(1, 21):
    name = f".WebSlot{n}Activity"
    if name not in webview_activities:
        errors.append(f"manifest webview: activity slot hilang: {name}")
    elif webview_activities[name] != f":web{n}":
        errors.append(
            f"manifest webview: {name} "
            f"process={webview_activities[name]!r}, harus ':web{n}'"
        )

# Flavor gecko: 20 activity slot nyata tanpa proses terpisah.
gecko_activities = check_aliases("gecko")
for n in range(1, 21):
    name = f".WebSlot{n}Activity"
    if name not in gecko_activities:
        errors.append(f"manifest gecko: activity slot hilang: {name}")
    elif gecko_activities[name] is not None:
        errors.append(
            f"manifest gecko: {name} "
            f"process={gecko_activities[name]!r}, harus tanpa "
            "android:process (satu GeckoRuntime, isolasi contextId)"
        )

# Subclass slot nyata (source set main, dipakai kedua flavor).
slots_kt = (
    root / "app/src/main/java/com/arbdevai/webclone/SlotActivities.kt"
).read_text()
for n in range(1, 21):
    if f"class WebSlot{n}Activity : WebViewActivity()" not in slots_kt:
        errors.append(f"subclass hilang: WebSlot{n}Activity")

# WebViewActivity harus open class di kedua flavor (di-subclass slot).
for flavor in ("webview", "gecko"):
    activity_kt = (
        root
        / f"app/src/{flavor}/java/com/arbdevai/webclone/WebViewActivity.kt"
    ).read_text()
    if "open class WebViewActivity" not in activity_kt:
        errors.append(f"WebViewActivity flavor {flavor} harus open class")

# Inti isolasi per flavor tidak boleh hilang.
webview_app = (
    root / "app/src/webview/java/com/arbdevai/webclone/WebCloneApp.kt"
).read_text()
if "setDataDirectorySuffix" not in webview_app:
    errors.append(
        "setDataDirectorySuffix hilang dari WebCloneApp flavor webview"
    )

gecko_activity = (
    root / "app/src/gecko/java/com/arbdevai/webclone/WebViewActivity.kt"
).read_text()
if ".contextId(" not in gecko_activity:
    errors.append(
        "contextId sesi hilang dari WebViewActivity flavor gecko"
    )

if errors:
    print("VERIFY MANIFEST GAGAL:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print(
    "verify_manifest OK: webview 20 activity slot nyata :web1-:web20, "
    "gecko 20 activity slot nyata tanpa proses terpisah, "
    "nol activity-alias ber-process di main/webview/gecko"
)

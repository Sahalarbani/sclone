#!/usr/bin/env python3
"""Guard bug 0.2.0-gecko: profil tidak bisa dibuka.

Flavor gecko memakai applicationIdSuffix ".gecko", jadi packageName saat
runtime = com.arbdevai.webclone.gecko, sedangkan class slot tetap
com.arbdevai.webclone.WebSlot<N>Activity. MainActivity yang membangun nama
class dari "$packageName.WebSlot..." mencari class yang tidak ada dan
Android melempar "Unable to find explicit activity class".

Script ini gagal (exit 1) bila:
1. MainActivity membangun nama class slot dari packageName, atau tidak
   memakai package class eksplisit com.arbdevai.webclone.WebSlot<N>Activity.
2. Subclass WebSlot1..20Activity tidak lengkap di SlotActivities.kt.
3. Manifest flavor webview/gecko tidak mendeklarasikan tepat
   .WebSlot1..20Activity (yang ter-resolve ke package class di atas,
   bukan ke applicationId flavor).
4. Bila path APK diberikan: descriptor class slot tidak ditemukan di dex
   APK itu, atau nama slot tidak ada di AndroidManifest.xml biner-nya.

Jalan di CI sebelum build (cek source) dan sesudah build (cek APK).
"""
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CLASS_PACKAGE = "com.arbdevai.webclone"
SLOTS = list(range(1, 21))
errors = []


def check(condition, message):
    if condition:
        print("OK  ", message)
    else:
        print("FAIL", message)
        errors.append(message)


main_activity = (
    ROOT / "app/src/main/java/com/arbdevai/webclone/MainActivity.kt"
).read_text()
code_lines = [
    line for line in main_activity.splitlines()
    if not line.strip().startswith("//")
]
check(
    not any("$packageName.WebSlot" in line for line in code_lines),
    "MainActivity tidak membangun nama class slot dari packageName flavor",
)
check(
    '"com.arbdevai.webclone.WebSlot${profile.slot}Activity"' in main_activity,
    "MainActivity memakai nama class slot eksplisit "
    "com.arbdevai.webclone.WebSlot<N>Activity",
)

slot_activities = (
    ROOT / "app/src/main/java/com/arbdevai/webclone/SlotActivities.kt"
).read_text()
for n in SLOTS:
    check(
        re.search(rf"^class WebSlot{n}Activity\b", slot_activities, re.M)
        is not None,
        f"subclass WebSlot{n}Activity ada di SlotActivities.kt",
    )

for flavor in ("webview", "gecko"):
    manifest = (ROOT / f"app/src/{flavor}/AndroidManifest.xml").read_text()
    declared = re.findall(r'android:name="\.WebSlot(\d+)Activity"', manifest)
    check(
        sorted(int(n) for n in declared) == SLOTS,
        f"manifest {flavor} mendeklarasikan .WebSlot1..20Activity "
        f"(ter-resolve ke {CLASS_PACKAGE}.WebSlot<N>Activity)",
    )
    check(
        "<activity-alias" not in manifest,
        f"manifest {flavor} tanpa activity-alias slot",
    )

for apk in sys.argv[1:]:
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        dex = b"".join(
            z.read(n) for n in names
            if re.fullmatch(r"classes\d*\.dex", n)
        )
        manifest_bin = z.read("AndroidManifest.xml")
    for n in SLOTS:
        descriptor = f"Lcom/arbdevai/webclone/WebSlot{n}Activity;".encode()
        check(
            descriptor in dex,
            f"{apk}: class {CLASS_PACKAGE}.WebSlot{n}Activity ada di dex",
        )
        # Nama di manifest biner bisa UTF-8 atau UTF-16LE di string pool.
        plain = f"WebSlot{n}Activity".encode()
        check(
            plain in manifest_bin or plain.decode().encode("utf-16-le")
            in manifest_bin,
            f"{apk}: WebSlot{n}Activity terdaftar di manifest hasil build",
        )

if errors:
    print(f"\n{len(errors)} cek GAGAL")
    sys.exit(1)
print("\nSemua cek komponen slot lolos.")

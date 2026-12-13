#!/usr/bin/env python3
"""Guard bug 0.5.2-gecko: kartu grid tidak muncul di home.

Home folder layanan, isi folder (grid akun + kartu tambah akun),
dan hasil pencarian dirender MainActivity.twoColumnRows(): baris
LinearLayout horizontal layout_height wrap_content di dalam
container vertikal wrap_content di ScrollView. Root layout kartu
yang di-inflate ke baris itu (item_folder_grid, item_profile_grid,
item_add_account_grid; pola sama item_service_grid di tab Layanan)
TIDAK boleh android:layout_height="match_parent": sumbu silang
tidak punya tinggi induk pasti di dalam ScrollView, jadi kartu
kolaps tingginya dan tidak terlihat — header kategori tetap
tampil, area di bawahnya kosong (screenshot user 2026-12-14).

Script ini gagal (exit 1) bila:
1. Layout item_*_grid.xml mana pun root-nya memakai
   layout_height match_parent (atau tidak menyatakannya sama
   sekali, karena default-nya tidak terjamin wrap_content).
2. Salah satu dari tiga kartu twoColumnRows hilang dari repo.
3. Ketiga kartu itu tidak memakai minHeight token yang sama
   (@dimen/grid_card_min_height) — tinggi sebaris harus seragam.

Jalan di CI sebelum build (cek source saja, tanpa kuota ekstra).
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LAYOUT_DIR = ROOT / "app/src/main/res/layout"
NS = "{http://schemas.android.com/apk/res/android}"
# Kartu yang di-inflate ke baris twoColumnRows (home/folder/cari).
TWO_COLUMN_CARDS = [
    "item_folder_grid.xml",
    "item_profile_grid.xml",
    "item_add_account_grid.xml",
]
MIN_HEIGHT_TOKEN = "@dimen/grid_card_min_height"
errors = []


def check(condition, message):
    if condition:
        print("OK  ", message)
    else:
        print("FAIL", message)
        errors.append(message)


grid_layouts = sorted(LAYOUT_DIR.glob("item_*_grid.xml"))
check(bool(grid_layouts), "layout item_*_grid.xml ditemukan")

for layout in grid_layouts:
    root = ET.parse(layout).getroot()
    height = root.get(f"{NS}layout_height")
    check(
        height == "wrap_content",
        f"{layout.name}: root layout_height={height!r} harus "
        "'wrap_content' (match_parent kolaps di baris grid "
        "wrap_content dalam ScrollView — bug 0.5.2)",
    )

for name in TWO_COLUMN_CARDS:
    layout = LAYOUT_DIR / name
    check(layout.is_file(), f"{name} ada (kartu twoColumnRows)")
    if not layout.is_file():
        continue
    root = ET.parse(layout).getroot()
    check(
        root.get(f"{NS}minHeight") == MIN_HEIGHT_TOKEN,
        f"{name}: minHeight={root.get(f'{NS}minHeight')!r} harus "
        f"{MIN_HEIGHT_TOKEN} supaya tinggi kartu sebaris seragam",
    )

if errors:
    print(f"\n{len(errors)} pelanggaran guard grid layout")
    sys.exit(1)
print("\nSemua guard grid layout lolos")

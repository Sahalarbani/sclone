#!/usr/bin/env python3
"""Guard crash 2026-12-14 02:07/02:35 (v0.5.4, dua kali di HP user).

GeckoResult$UncaughtException: AssertionError "Must use an
unopened GeckoSession instance" membunuh proses setiap popup
(window.open / target=_blank, mis. login OAuth) dibuka.

Kontrak NavigationDelegate.onNewSession: sesi yang dikembalikan
HARUS instance baru yang BELUM dibuka; Gecko membuka sesi itu
sendiri dan melempar assertion bila sesi sudah terbuka. Kode lama
memanggil popup.open(...) sebelum mengembalikan sesi ke Gecko.

Script ini gagal (exit 1) bila:
1. openPopupSession() memanggil .open( pada sesi popup (sesi popup
   tidak boleh dibuka aplikasi; Gecko yang membuka).
2. Guard lifecycle PureLogic.canHandToGecko tidak dipakai di jalur
   popup dan sesi utama.
3. onNewSession tidak menangkap exception (exception di delegate
   menjadi GeckoResult UncaughtException yang membunuh proses).
4. Ada pemakaian ulang sesi yang jelas: field session/popupSession
   di-open lagi di luar pembuatan instance baru doOpenSession.

Jalan di CI sebelum build (cek source saja).
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ACTIVITY = (
    ROOT
    / "app/src/gecko/java/com/arbdevai/webclone/WebViewActivity.kt"
).read_text()
errors = []


def check(condition, message):
    if condition:
        print("OK  ", message)
    else:
        print("FAIL", message)
        errors.append(message)


def function_body(name):
    if f"fun {name}(" not in ACTIVITY:
        return ""
    start = ACTIVITY.index(f"fun {name}(")
    # Badan fungsi sampai fungsi berikutnya di level yang sama.
    rest = ACTIVITY[start:]
    match = re.search(r"\n    (private |override |protected )?fun ", rest[10:])
    return rest[: match.start() + 10] if match else rest


popup_body = function_body("openPopupSession")
# Komentar boleh menyebut popup.open; baris kode tidak boleh.
popup_code = "\n".join(
    line for line in popup_body.splitlines()
    if not line.strip().startswith("//")
    and not line.strip().startswith("*")
)
check(
    ".open(" not in popup_code,
    "openPopupSession tidak membuka sesi popup sendiri "
    "(Gecko yang membuka sesi hasil onNewSession)",
)
check(
    "GeckoSession(sessionSettings())" in popup_code,
    "popup selalu instance GeckoSession baru",
)
check(
    "canHandToGecko" in popup_code,
    "guard canHandToGecko dipakai di jalur popup",
)

main_body = function_body("doOpenSession")
check(
    "GeckoSession(sessionSettings())" in main_body,
    "sesi utama selalu instance GeckoSession baru per pembukaan",
)
check(
    "canHandToGecko" in main_body,
    "guard canHandToGecko dipakai di jalur sesi utama",
)

new_session = ACTIVITY[ACTIVITY.index("override fun onNewSession("):]
new_session = new_session[: new_session.index("override fun onLoadError(")]
check(
    "try {" in new_session and "catch" in new_session,
    "onNewSession menangkap exception (tidak menjadi "
    "GeckoResult UncaughtException)",
)

# Tidak ada open() pada field sesi lama di mana pun.
for pattern in (r"\bsession\?\.open\(", r"\bpopupSession\?\.open\("):
    check(
        re.search(pattern, ACTIVITY) is None,
        f"tidak ada pemakaian ulang sesi lama: {pattern}",
    )

if errors:
    print(f"\n{len(errors)} pelanggaran guard lifecycle sesi")
    sys.exit(1)
print("\nSemua guard lifecycle sesi lolos")

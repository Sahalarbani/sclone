# Lisensi pihak ketiga

Sclone Gecko membundel komponen pihak ketiga berikut. Ringkasan ini
juga tampil di aplikasi (tab Info & Log > Lisensi pihak ketiga).

## GeckoView / Gecko (Mozilla)

- Komponen: `org.mozilla.geckoview:geckoview-arm64-v8a:128.0.20240704121409`
  (mesin browser Firefox/Gecko, termasuk `libxul.so`, NSS, WebRTC,
  dan data `omni.ja`).
- Lisensi utama: **Mozilla Public License 2.0 (MPL-2.0)**.
- Sebagian komponen Gecko berlisensi lain, termasuk **LGPL** untuk
  komponen tertentu, sesuai pemberitahuan lisensi di dalam distribusi
  GeckoView itu sendiri (`about:license` di Firefox/Gecko).
- Kode sumber GeckoView/Gecko tersedia dari Mozilla. Sclone tidak
  mengubah kode Gecko; engine dipakai apa adanya sebagai library.

Catatan jujur: GeckoView 128 berasal dari Juli 2024 dan sudah di
luar dukungan keamanan Mozilla. Kenaikan engine + toolchain adalah
proyek terpisah yang direncanakan; lihat README.

## AndroidX, Kotlin, SnakeYAML

- AndroidX (transitif lewat GeckoView) — **Apache License 2.0**.
- Kotlin standard library — **Apache License 2.0**.
- SnakeYAML (transitif lewat GeckoView) — **Apache License 2.0**.

## Ikon Material Symbols

- Ikon UI (navigasi, menu, error, izin, Info & Log) dari
  **Material Symbols** Google — **Apache License 2.0**.

## Google Play services (FIDO2/passkey)

- Jalur passkey/WebAuthn memakai Google Play services FIDO2 —
  perangkat lunak **proprietary** Google, tunduk pada ketentuan
  Google Play services di perangkat user.

## Logo layanan

- Logo layanan bawaan adalah logo asli dari situs resmi tiap layanan
  (rincian sumber per layanan di `docs/ICONS.md`). Nama dan logo
  brand adalah merek pemiliknya masing-masing; dipakai nominatif
  hanya untuk menandai layanan tujuan profil, bukan endorsement.

## JUnit (hanya pengujian)

- JUnit 4 dipakai hanya untuk unit test di CI, tidak masuk APK
  release — **Eclipse Public License 1.0**.

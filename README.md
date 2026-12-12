# Sclone

> Nama tampil aplikasi: **Sclone** (sejak v0.2.0). Package tetap
> `com.arbdevai.webclone` dan repo kanonis sekarang `Sahalarbani/sclone`
> (mirror lama `arbdevai/webclone`) untuk sekarang, supaya update menimpa versi sebelumnya dan data
> slot/profil tidak hilang. Rename total (package/repo) belum
> dilakukan; itu bisa dilakukan terpisah, dengan konsekuensi
> terinstall sebagai aplikasi baru.

Multi-akun web yang **beneran terisolasi** — bukan cookie-swap.

Tiap profil (akun) berjalan di proses Android sendiri (`:web1` … `:web20`)
dan memakai direktori data WebView sendiri lewat
`WebView.setDataDirectorySuffix("slot<N>")`. Artinya tiap akun punya
profil Chromium sendiri: cookie, localStorage, IndexedDB, cache, dan
service worker terpisah. Buka akun A tidak pernah menyentuh data akun B,
dan tidak ada kode yang menyalin cookie antar profil — di v1 bahkan
tidak ada import/export cookie sama sekali.

Dibuat sebagai jawaban atas bedah `ngewed clone 0.3.8`, yang ternyata
hanya menukar cookie di satu WebView bersama (lihat
`docs/ngewed-analysis.md` — ringkasan, bukan kode).

## Koreksi v0.2.1 — isolasi v0.1.0/v0.2.0 ternyata tidak jalan

Tes di perangkat (2 profil Gemini malah konek ke akun yang sama)
membuktikan isolasi versi sebelumnya **tidak bekerja**: slot
dideklarasikan sebagai `<activity-alias>` dengan `android:process`,
padahal atribut itu invalid pada alias dan diam-diam diabaikan
Android. Akibatnya semua slot jalan di proses main, suffix direktori
data tidak pernah terpasang, dan semua profil berbagi profil WebView
default yang sama. Verifikasi waktu itu hanya mengecek alias ada di
manifest dan `setDataDirectorySuffix` ada di dex — tidak membuktikan
proses/direktori benar-benar terpisah di perangkat. Itu celahnya.

v0.2.1 memperbaikinya dengan 20 activity nyata
(`WebSlot1Activity` … `WebSlot20Activity`), masing-masing
dideklarasikan dengan `android:process=":web<N>"`, plus indikator
slot + nama proses di bar atas layar WebView sebagai bukti runtime,
dan cek otomatis `scripts/verify_manifest.py` di CI yang menggagalkan
build kalau pola alias+process muncul lagi.

Konsekuensi update: data lama yang terlanjur tersimpan di profil
WebView default bersama **tidak berpindah** ke direktori slot.
User harus login ulang di tiap slot — itu normal dan memang tanda
direktorinya sekarang terpisah.

## Batas yang jujur

Isolasi ini = **profil Chromium terpisah per akun**. Bukan UID Android
terpisah (itu butuh work profile / aplikasi clone sistem) dan bukan
identitas perangkat berbeda: IP, Android ID, dan fingerprint WebView
masih sama di semua profil. Layanan yang ketat soal multi-akun tetap
bisa mengaitkan akun-akun itu sebagai satu perangkat.

Batasan lain:

- Maksimal **20 profil** di v1 (20 slot proses). Kalau penuh, tambah
  profil ditolak dengan pesan yang jelas.
- Hapus profil melepaskan slot-nya dan menghapus direktori data WebView
  slot itu sebisanya (`app_webview_slot<N>`). Kalau proses slot itu
  masih hidup saat dihapus, penghapusan file bisa gagal — prosesnya
  dimatikan dulu sebisanya lewat `KILL_BACKGROUND_PROCESSES`, tapi
  tidak ada jaminan sistem langsung membunuhnya. Slot yang datanya
  gagal terhapus tetap bisa dipakai ulang; data lamanya akan tertimpa
  oleh profil baru yang memakai slot itu.
- `setDataDirectorySuffix` butuh API 28+, jadi minSdk 28.

## Navigasi & login (Part 2a, v0.2.0)

- Navigasi `http`/`https` **selalu tetap di dalam WebView slot ini**,
  host apa pun — termasuk domain login seperti `accounts.google.com`
  dan `auth.openai.com`. Session login jadi tersimpan di profil slot
  itu sendiri, bukan nyangkut di browser/aplikasi luar.
- Link scheme aplikasi (`intent://`, `youtube://`, `instagram://`,
  `market://`, …) **tidak pernah membuka aplikasi terinstall**.
  `intent://` diurai: `S.browser_fallback_url` (atau scheme `https`
  di fragment-nya) dimuat di WebView; sisanya diblokir dengan Toast.
  Buka di browser luar hanya lewat tombol **Browser** (aksi eksplisit).
- User-agent diturunkan dari UA bawaan WebView HP, penanda `; wv`
  dibuang supaya login Google tidak ditolak sebagai WebView tertanam.
  Cookie pihak ketiga diaktifkan **per slot** (tiap proses punya
  direktori datanya sendiri — bukan cookie-swap; aplikasi tetap tidak
  membaca/menyalin cookie antar profil). Popup OAuth
  (`window.open`) dibuka sebagai popup WebView di proses slot yang sama.

Batas jujur: sebagian alur OAuth pihak ketiga **masih bisa ditolak
Google** walau user-agent sudah dibersihkan, tergantung layanan dan
kebijakan Google saat itu. Jadi login Google tidak dijamin berhasil
di semua layanan — yang dijamin: navigasinya tidak lagi bocor keluar
slot, dan session yang berhasil login tersimpan terisolasi per profil.

## Build

Build hanya lewat GitHub Actions (`.github/workflows/build.yml`):
tiap push ke `main` membangun debug APK dan mengunggahnya sebagai
artifact. Tidak ada build lokal.

## Part berikutnya (rencana)

- Part 2a (selesai, v0.2.0): fix navigasi tetap di slot + login Google
  (lihat di atas).
- v0.2.1: fix kritis isolasi — activity nyata per slot (lihat koreksi
  di atas).
- Part 2b: rombak UI/UX (ikon layanan, favorit, pencarian), backup
  profil terenkripsi (bukan cookie mentah), hapus slot yang lebih kuat.
- Part 3: slot tambahan di atas 20, WebView per-profil user-agent
  (opsional), mode desktop per profil.

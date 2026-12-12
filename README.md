# Sclone

> Nama tampil aplikasi: **Sclone** (sejak v0.2.0). Package tetap
> `com.arbdevai.webclone` dan repo tetap `arbdevai/webclone` untuk
> sekarang, supaya update menimpa versi sebelumnya dan data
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

## Perbaikan isolasi: subclass Activity, bukan alias

Tes v0.2.0 di HP membuktikan isolasi WebView **tidak jalan**: dua
profil Gemini tersambung ke akun yang sama. Akar masalahnya:
`android:process` pada `<activity-alias>` adalah atribut invalid yang
diam-diam diabaikan Android — alias tidak bisa punya proses berbeda
dari `targetActivity`-nya. Semua slot jalan di proses main,
`setDataDirectorySuffix` tidak pernah terpasang, dan semua profil
berbagi profil WebView default yang sama.

Di branch ini tiap slot adalah **subclass Activity nyata**
(`WebSlot1Activity` … `WebSlot20Activity`): flavor webview
mendeklarasikannya dengan `android:process=":web<N>"` sehingga
direktori data per slot benar-benar terpisah, flavor gecko tanpa
proses terpisah (satu runtime, isolasi `contextId` — lihat bawah).
Judul layar profil menampilkan nomor slot dan logcat tag
`ScloneSlot` mencatat slot + nama proses (+ `contextId` di Gecko)
supaya isolasi bisa diverifikasi saat tes. Perbaikan yang sama perlu
dibawa ke `main` agar varian WebView utama ikut benar.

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

## Varian Gecko (branch `gecko-variant`, eksperimen perbandingan)

Branch ini menambah product flavor kedua supaya engine bisa dibandingkan
secara adil dengan UI yang sama persis:

- `webview` — Sclone utama seperti di atas (package
  `com.arbdevai.webclone`, proses per slot).
- `gecko` — **Sclone Gecko** (package `com.arbdevai.webclone.gecko`,
  versionName `0.2.0-gecko`), bisa terinstall berdampingan dengan
  varian WebView. Artifact CI: `Sclone-Gecko-v0.2.0-debug.apk`.

### Kenapa isolasinya beda dari pola proses-per-slot

Pola yang diharapkan semula — satu proses per slot, tiap proses
`GeckoRuntime` dengan direktori profil sendiri — **tidak didukung API
GeckoView**:

- `GeckoRuntimeSettings` tidak punya API publik untuk direktori/nama
  profil; argumen `-profile` adalah jalur belakang untuk test, bukan
  dukungan profil kelas satu.
- Dokumentasi Mozilla menyatakan hanya satu `GeckoRuntime` dalam satu
  proses yang diharapkan, karena data profil Gecko tidak bisa dipakai
  banyak instance sekaligus.
- Proses anak Gecko memakai nama proses tetap (`:media`, `:gpu`,
  `:socket`, …) yang akan bentrok bila banyak proses induk berjalan.

Jadi varian Gecko memakai mekanisme container resmi GeckoView: **satu
runtime di proses utama** (20 subclass Activity slot dideklarasikan
tanpa proses terpisah di manifest flavor gecko), dan tiap slot memakai
`GeckoSessionSettings.contextId("slot<N>")`. Menurut dokumentasi dan
source GeckoView, `contextId` mempartisi cookie jar dan mengisolasi
penyimpanan web (cookie, localStorage, IndexedDB, cache) antar sesi;
hanya sesi dengan ID sama yang berbagi penyimpanan, dan datanya
persisten. Popup OAuth dibuka sebagai sesi kedua dengan `contextId`
yang sama. Hapus profil membersihkan data slot lewat
`StorageController.clearDataForSessionContext`. Aplikasi tetap tidak
pernah membaca/menyalin cookie antar slot.

Batas jujur: ini isolasi penyimpanan per slot di dalam satu runtime,
**bukan** isolasi proses seperti varian WebView, dan tetap satu UID
Android + satu identitas perangkat.

### Catatan varian Gecko

- GeckoView **128.0.20240704121409** (Juli 2024) dari
  `maven.mozilla.org`, artifact `geckoview-arm64-v8a` saja. Versi ini
  dipilih karena cocok dengan compileSdk 34 + AGP 8.5.2 + Kotlin
  2.0.21 proyek; GeckoView yang jauh lebih baru menuntut compileSdk
  lebih tinggi. Konsekuensi: engine-nya lebih tua — untuk eksperimen
  perbandingan, bukan pilihan jangka panjang tanpa update toolchain.
- **arm64-v8a saja**: tidak jalan di HP 32-bit.
- APK jauh lebih besar dari varian WebView (±2,4 MB) karena engine
  Firefox ikut dibundel; angka pastinya diukur dari artifact CI.
- WebAuthn/passkey memakai jalur bawaan GeckoView (GMS FIDO2) apa
  adanya. Statusnya **siap dites** di HP — belum terbukti jalan di
  perangkat target sampai user mencobanya.
- Fitur disamakan dengan v0.2.0: http/https selalu di dalam slot,
  scheme aplikasi diblokir (intent:// diurai ke fallback), file
  chooser, izin kamera/mic/lokasi, download, progress, back, halaman
  error + coba lagi, restore sesi saat rekreasi.

## Build

Build hanya lewat GitHub Actions (`.github/workflows/build.yml`):
tiap push ke `main`/`gecko-variant` membangun debug APK kedua flavor
(`assembleWebviewDebug` + `assembleGeckoDebug`) dan mengunggahnya
sebagai artifact terpisah. Tidak ada build lokal.

## Part berikutnya (rencana)

- Part 2a (selesai, v0.2.0): fix navigasi tetap di slot + login Google
  (lihat di atas).
- Part 2b: rombak UI/UX (ikon layanan, favorit, pencarian), backup
  profil terenkripsi (bukan cookie mentah), hapus slot yang lebih kuat.
- Part 3: slot tambahan di atas 20, WebView per-profil user-agent
  (opsional), mode desktop per profil.

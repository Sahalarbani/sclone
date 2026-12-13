# Sclone

> Nama tampil aplikasi: **Sclone** (sejak v0.2.0). Package tetap
> `com.arbdevai.webclone` (flavor gecko: `com.arbdevai.webclone.gecko`)
> supaya update menimpa versi sebelumnya dan data slot/profil tidak
> hilang. Repo: `Sahalarbani/sclone`. Rename package belum dilakukan;
> itu bisa dilakukan terpisah, dengan konsekuensi terinstall sebagai
> aplikasi baru.
>
> **0.5.5-gecko** (versionCode 12, flavor gecko) adalah rilis kini:
> folder layanan grid 2 kolom (satu kartu per layanan/domain, isi
> folder grid akun, pencarian langsung ke akun), menu profil
> (Buka/Edit/Duplikat/Hapus data profil/Hapus profil), logo ori
> berwarna, ikon situs custom dari domain sendiri, in-app update
> dari GitHub Releases, backup sesi mati, hapus data slot ditunggu
> sampai terverifikasi, satu sesi profil hidup, cookie pihak ketiga
> diisolasi per situs, dan perbaikan crash popup OAuth. Flavor
> webview **dibekukan** di v0.3.0 (versionCode 4), tidak dibangun CI
> dan tidak dihapus tanpa keputusan user; fokus hanya Gecko.

Multi-akun web yang **beneran terisolasi** — bukan cookie-swap.

Di flavor Gecko (rilis kini), tiap profil memakai container
`GeckoSessionSettings.contextId("slot<N>")` dalam satu runtime:
cookie jar dan penyimpanan web (localStorage, IndexedDB, cache)
terpartisi per slot dan persisten. Buka akun A tidak pernah
menyentuh data akun B, popup OAuth memakai container slot yang
sama, dan tidak ada kode yang menyalin cookie antar profil — tidak
ada import/export cookie sama sekali. Flavor WebView beku memakai
pola lama proses per slot + `setDataDirectorySuffix` (lihat bawah).

Dibuat sebagai jawaban atas bedah `ngewed clone 0.3.8`, yang ternyata
hanya menukar cookie di satu WebView bersama (lihat
`docs/ngewed-analysis.md` — ringkasan, bukan kode).

## UI v0.3.0: tema light, ikon brand, navbar modern

Rombak UI (Bagian 1-2, dirilis sebagai v0.3.0) mengganti tampilan lama
dengan design system **light**: latar putih solid, teks gelap, aksen
biru, tanpa glass/navy. Navigasi utama adalah **navbar floating 3 tab**
di bawah — **Profil** (folder layanan + pencarian), **Layanan** (grid
layanan berkategori AI / Sosial / Custom + pencarian), dan **Info & Log**
(info aplikasi/mesin browser + log + pembaruan + lisensi). Layar profil memakai top bar modern
(ikon layanan, nama profil, badge slot, host, menu berikon).

### Ikon layanan

Sejak 0.4.0-gecko semua 15 layanan bawaan memakai **logo ori
berwarna** yang dibundel offline (PNG maks 144px dari ikon situs
resmi layanan itu sendiri; Muse AI vector gradasi public domain),
tampil full-bleed di tile putih berborder. Rincian sumber + lisensi
lengkap ada di `docs/ICONS.md`. Logo/nama brand tetap milik pemilik
brand masing-masing; dipakai nominatif hanya untuk menandai layanan
tujuan profil. **Situs custom** mengambil ikon dari domain user itu
sendiri saja (cache per profil, tanpa favicon pihak ketiga, tanpa
cookie); tile simbol hanya fallback bila ikonnya belum/gagal dimuat.
**Ikon UI** (navigasi, menu, error, izin, Info & Log) dari **Material
Symbols** Google, lisensi **Apache-2.0**.

### Menu Info & Log

Tab **Info & Log** menampilkan info aplikasi (nama, versi, paket aplikasi, mesin browser
— versi WebView/Chromium di flavor webview, versi GeckoView + status
runtime di flavor gecko — dan slot terpakai) serta log aktivitas
aplikasi lintas proses (maks 500 entri terbaru; tiap proses slot
menulis file log-nya sendiri, layar Info & Log menggabungkannya). Log bisa
difilter per kategori (Slot/Navigasi/Error), disalin, dan dibersihkan.

Jaminan privasi log: **cookie, token, dan password tidak pernah
dicatat**, dan URL hanya dicatat sebagai host/path — **query dan
fragment URL selalu dibuang** sebelum ditulis (termasuk saat menyalin
URL dari menu profil).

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
supaya isolasi bisa diverifikasi saat tes; tab Info & Log juga mencatat
slot/proses yang sama. Perbaikan ini sudah ada di `main` sejak
v0.3.0 (kedua flavor). Guard CI `scripts/verify_manifest.py` (dari
main, diadaptasi dua flavor) dan `scripts/verify_slot_components.py`
menggagalkan build bila pola alias/proses lama muncul lagi.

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

## Dua flavor di main: WebView + Gecko

Sejak v0.3.0 kedua product flavor ada di branch `main` (sebelumnya
gecko dikembangkan di branch `gecko-variant` sebagai eksperimen
perbandingan; branch itu tidak dihapus), dengan UI yang sama persis
supaya engine bisa dibandingkan secara adil:

- `webview` — **Sclone** v0.3.0 / versionCode 4 (package
  `com.arbdevai.webclone`, proses per slot). **Dibekukan**: tidak
  dibangun CI, tidak dihapus tanpa keputusan user, dan tidak boleh
  dianggap fallback siap pakai sampai dibangun + dites lagi.
- `gecko` — **Sclone Gecko** 0.5.5-gecko / versionCode 12 (package
  `com.arbdevai.webclone.gecko`), bisa terinstall berdampingan dengan
  varian WebView. Distribusi GitHub Release `v0.5.5-gecko`, asset
  `Sclone-Gecko-v0.5.5.apk`, dibaca in-app update.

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
- Fitur disamakan dengan flavor webview: http/https selalu di dalam slot,
  scheme aplikasi diblokir (intent:// diurai ke fallback), file
  chooser, izin kamera/mic/lokasi, download, progress, back, halaman
  error + coba lagi, restore sesi saat rekreasi.
- **Satu sesi profil hidup** (0.5.5): membuka profil lain menutup
  sesi lama (login tetap di container), slot yang sama tidak
  terbuka dua kali, rotasi tidak memutus sesi/popup/prompt.
- **Kontinuitas verifikasi** (0.5.5): minimize/pindah aplikasi
  untuk verifikasi Google/layanan lain tidak menutup sesi atau
  popup; kembali ke Sclone melanjutkan halaman yang sama selama
  proses hidup. Bila proses benar-benar mati (crash/dibunuh
  sistem/force-stop), membuka profil yang sama memulihkan state
  Gecko atau URL terakhir yang aman (tanpa query/token di metadata
  aplikasi) dalam jendela 30 menit. Batas Android: bila sistem
  membunuh proses dan state Gecko ikut hilang, verifikasi mungkin
  harus diulang dari halaman pemulihan itu — tidak ada aplikasi
  yang bisa menjamin sesi web tetap hidup sesudah prosesnya mati.
- Cookie pihak ketiga **diisolasi per situs** (dynamic first-party
  isolation, seperti Firefox modern), bukan diterima bebas; Storage
  Access dan DRM ditanyakan dengan origin peminta. Halaman http
  ditandai tidak aman di bar atas.

## Build & rilis

Build hanya lewat GitHub Actions (`.github/workflows/build.yml`):
tiap push ke `main` menjalankan guard source
(`verify_slot_components.py`, `verify_manifest.py`,
`verify_release_version.py`, `verify_grid_layouts.py`,
`verify_session_lifecycle.py`), unit test logika murni + lint,
lalu membangun **hanya flavor Gecko release**
(`assembleGeckoRelease`, tanpa R8/shrink sejak hotfix 0.5.1,
ditandatangani keystore release tetap dari GitHub Actions secrets
`SCLONE_*`), memverifikasi komponen slot + signature di APK hasil
build, dan job publish terpisah (tanpa secret signing) menerbitkan
GitHub Release dengan tag `v<versi>-gecko` dan asset
`Sclone-Gecko-v<versi>.apk` (versi dibaca dari
`app/build.gradle.kts`). Semua action dipin ke SHA commit.
Flavor webview dibekukan di 0.3.0 dan tidak dibangun CI lagi.
Tidak ada build lokal.

Lisensi komponen pihak ketiga (GeckoView MPL-2.0, AndroidX/Kotlin/
SnakeYAML/Material Symbols Apache-2.0, komponen LGPL, GMS
proprietary) ada di `THIRD_PARTY_NOTICES.md` dan di aplikasi
(tab Info & Log > Lisensi pihak ketiga).

## Pembaruan in-app (0.5.0-gecko)

Sclone Gecko mengecek GitHub Releases repo ini (endpoint `latest`,
tanpa token): otomatis maks sekali/24 jam saat app dibuka, atau
manual di tab Info & Log > Pembaruan. Versi dibandingkan numerik
(semver tag vs versionName terinstall); downgrade tidak ditawarkan.
Unduhan masuk `cacheDir/updates`, bisa dibatalkan, dan diverifikasi
sebelum dipasang (package sama, versionCode lebih tinggi, signature
sama dengan terinstall, SHA-256 cocok digest asset GitHub bila ada).
Pemasangan lewat installer sistem (butuh izin "install unknown
apps" untuk Sclone).

Catatan signature: build debug lama (≤0.4.0) ditandatangani debug
keystore yang berganti tiap run CI, jadi **install pertama versi
release harus uninstall dulu** (data profil/login Gecko hilang).
Sesudah itu semua update berikutnya mulus tanpa uninstall.

Catatan ukuran + hotfix 0.5.1: v0.5.0 crash native (SIGSEGV thread
launcher, libxul/libnss3) saat membuka profil di HP user. Dua
variabel yang berubah dari v0.4.0 yang jalan — R8/shrinkResources
dan native lib dimuat langsung dari APK (`extractNativeLibs=false`)
— dikembalikan ke perilaku v0.4.0: R8/shrink mati, native lib
diekstrak lagi (`extractNativeLibs=true`). Konsekuensinya APK
unduhan kembali ±88 MiB tetapi ukuran terinstall naik lagi
(±235 MiB + data profil/cache). Keselamatan runtime di atas ukuran;
optimasi dicoba lagi terpisah dengan tes HP. Sejak 0.5.1 crash juga
dicatat ke log Info & Log: uncaught exception Java langsung, crash
native dilaporkan saat aplikasi dibuka berikutnya lewat
ApplicationExitInfo (waktu, reason, status).

## Part berikutnya (rencana)

- Part 2a (selesai, v0.2.0): fix navigasi tetap di slot + login Google
  (lihat di atas).
- Rombak UI (selesai, v0.3.0 / 0.3.0-gecko): tema light, ikon brand
  asli, navbar modern, menu Info & Log; dua flavor digabung ke `main`.
- Paket fitur Gecko (selesai, 0.4.0-gecko): menu profil, grid
  berkategori AI/Sosial/Custom, logo ori berwarna, ikon situs
  custom dari domain user sendiri.
- Folder layanan (0.5.2-gecko): home satu kartu per layanan/domain
  berkategori AI/Sosial/Custom + badge jumlah akun, ketuk membuka
  grid akun 2 kolom + kartu "+ Akun baru", pencarian nama profil/
  layanan langsung membuka akun; toggle grid/daftar dihapus.
- Sisa audit v0.5.3 (selesai, 0.5.5-gecko): back stack/satu sesi,
  rotasi/callback, loading runtime, cookie pihak ketiga + indikator
  http, batas download/upload, crash log, aksesibilitas/bahasa UI,
  validasi dialog, unit test + lint, README/lisensi, CI dipin SHA,
  plus perbaikan crash popup OAuth dan kontinuitas verifikasi.
- Berikutnya (proyek besar terpisah): naikkan toolchain
  (Gradle/AGP/Kotlin/compileSdk) bertahap dengan CI hijau tiap
  langkah, lalu GeckoView ke stable terkini dan tes regresi penuh
  di HP (login, popup OAuth, izin, download, file chooser, passkey,
  isolasi dua akun). Engine 128 dari Juli 2024 adalah risiko
  keamanan terbesar yang tersisa. R8/extractNativeLibs diuji
  terpisah satu variabel dengan tes HP, tidak dicampur.
- Berikutnya (rencana lain): backup profil terenkripsi (bukan
  cookie mentah), slot tambahan di atas 20, mode desktop per
  profil, keputusan nasib flavor WebView beku.

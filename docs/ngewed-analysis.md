# Ringkasan bedah ngewed clone 0.3.8 (bahan desain, bukan kode)

APK `com.ngewed.clone` v0.3.8 (263 KB) dibedah dari file yang dikirim
user. Temuan intinya, ditulis ulang di sini sebagai alasan desain
WebClone:

- Aplikasi itu memakai **satu WebView + satu CookieManager global** di
  satu proses. Ganti akun = simpan cookie akun lama sebagai teks di
  SharedPreferences, hapus semua cookie, pasang cookie akun baru, lalu
  load ulang halaman (cookie swap).
- Akibatnya localStorage, IndexedDB, cache, dan service worker **tidak**
  pernah dipisah — semua akun berbagi satu direktori data WebView.
  Cookie disimpan plaintext dan bisa di-export sebagai JSON.
- WebClone membalik pendekatannya: tidak ada cookie-swap sama sekali.
  Tiap profil mendapat proses `:web<N>` + `setDataDirectorySuffix`,
  jadi pemisahan terjadi di level profil Chromium, bukan di level
  string cookie yang disalin manual.

Tidak ada kode, asset, atau logo dari APK itu yang dipakai di repo ini.

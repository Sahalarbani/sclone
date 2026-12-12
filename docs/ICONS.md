# Ikon: sumber & lisensi

Diunduh/diperbarui 2026-12-12 (Bagian 3 paket fitur Gecko).

Prinsip: logo layanan adalah **logo asli berwarna** dari sumber resmi
layanan itu sendiri atau berlisensi jelas — bukan logo tiruan, bukan
dari situs acak. Logo/nama brand tetap milik pemilik brand masing-masing
(trademark); di Sclone logo dipakai secara nominatif hanya untuk
menandai layanan tujuan profil, **bukan** endorsement/afiliasi.
Semua logo dibundel offline; tidak ada unduhan logo saat runtime untuk
layanan bawaan.

## Logo layanan bawaan — asli berwarna

Sumber utama: ikon yang situs resmi layanan itu sendiri sajikan di
HTML-nya (`apple-touch-icon` / manifest icons / `rel="icon"`), diambil
2026-12-12 tanpa login. File dibundel sebagai PNG maks 144px di
`app/src/main/res/drawable-nodpi/ic_brand_<layanan>.png` (dikuantisasi
256 warna supaya APK tidak meledak; total ±49 KB untuk 14 PNG),
kecuali Muse AI yang vector drawable gradasi. Di UI logo mengisi penuh
tile 48dp (top bar 40dp) di atas latar putih berborder sangat muda,
ter-clip radius 14dp, konsisten di kartu grid/daftar, grid Layanan,
dialog, dan top bar web Gecko.

| Layanan | Sumber persis (URL aset) | Format bundel | Warna |
|---|---|---|---|
| ChatGPT | `https://chatgpt.com/cdn/assets/startup-v2/optimized/assets/favicon-180x180.9e0103ce69.png` (apple-touch-icon di HTML chatgpt.com) | PNG 144px | logo hitam asli di putih |
| Claude | `https://claude.ai/apple-touch-icon.png` (HTML claude.ai membalas 403 untuk fetch biasa; aset ikon resminya tersaji di path standar itu; press kit resmi Anthropic: `https://www.anthropic.com/press-kit`) | PNG 144px | starburst putih di oranye clay asli |
| Gemini | `https://gemini.google/images/spark_4c.png` (`rel="icon"` di HTML resmi `https://gemini.google/about/`) | PNG 128px | spark 4 warna Google asli (merah/kuning/hijau/biru), bukan ungu polos |
| Muse AI | SVG `File:Muse icon.svg` Wikimedia Commons, `https://upload.wikimedia.org/wikipedia/commons/8/88/Muse_icon.svg`; metadata Commons: sumber `https://muse.ai`, penulis Meta Platforms, Inc., lisensi **public domain** (PD-textlogo), trademark tetap milik Meta. muse.ai sendiri tidak terjangkau dari jaringan build (proxy 403), jadi dipakai salinan berlisensi jelas ini | vector drawable gradasi (`ic_brand_muse.xml`) | gradasi biru Meta asli `#0082FB`→`#0064E0`→`#0040DC` |
| Flow | `https://www.gstatic.com/aitestkitchen/website/flow/favicon/flow_icon_192.png` (rel icon di HTML flow.google) | PNG 144px | ikon Flow asli berwarna di hitam |
| ElevenLabs | `https://elevenlabs.io/android-chrome-192x192.png` (manifest `https://elevenlabs.io/manifest.webmanifest`) | PNG 144px | logo hitam asli di putih |
| Suno | `https://cdn-o.suno.com/favicon-192x192.png` (manifest `https://suno.com/manifest.json`) | PNG 144px | lingkaran gradasi oranye/pink asli + SUNO |
| Manus | `https://cue.im/assets/cue/favicon-192.png` (apple-touch-icon di HTML cue.im, domain layanan Manus yang dipakai Sclone) | PNG 144px | ikon biru asli situsnya |
| Dola | `https://sf-flow-web-cdn.ciciai.com/obj/ocean-flow-web-sg/favicon/dolaball/192x192.png` (rel icon di HTML dola.com) | PNG 144px | maskot ungu asli Dola |
| Instagram | `https://static.cdninstagram.com/rsrc.php/yw/r/icwX0xAk0pz.webp` (apple-touch-icon 180px di HTML instagram.com; file `rel="icon"` 192px ternyata hanya 32px asli) | PNG 144px (dari WebP) | gradasi Instagram asli |
| Facebook | `https://www.facebook.com/apple-touch-icon.png` (tersaji sebagai WebP 180px) | PNG 144px (dari WebP) | "f" putih di biru Facebook asli |
| TikTok | `https://sf16-sg.tiktokcdn.com/obj/eden-sg/uvkuhyieh7lpqpbj/pwa/192x192.png` (manifest `https://www.tiktok.com/manifest.json`) | PNG 144px | logo TikTok asli cyan/pink di hitam |
| YouTube | `https://www.youtube.com/s/desktop/a7eea984/img/favicon_144x144.png` (rel icon di HTML youtube.com) | PNG 144px | tombol play merah asli |
| X | `https://abs.twimg.com/responsive-web/client-web/icon-ios.77d25eba.png` (apple-touch-icon di HTML x.com) | PNG 144px | X putih di hitam asli |
| Threads | `https://static.cdninstagram.com/rsrc.php/yP/r/0Qa-AOmHi0c.ico` (rel icon di HTML threads.com; entri PNG terbesar di ICO = 64px) | PNG 64px (terbesar yang situsnya sajikan) | logo Threads putih di hitam asli |

Tidak ada layanan yang fallback ke tile simbol pada Bagian 3: ke-15
layanan mendapat logo asli berwarna dari sumber di atas. Tile simbol
hanya tersisa untuk Situs custom yang ikonnya belum/gagal dimuat
(ikon bahasa Material Symbols, Apache-2.0).

Catatan lisensi: aset ikon dari situs resmi tidak disertai lisensi
terbuka oleh pemiliknya; pemakaiannya di sini nominatif (menandai
layanan tujuan, seperti favicon di browser/launcher), tanpa mengubah
logo selain resize/kuantisasi warna untuk bundel. Muse AI satu-satunya
yang berlisensi public domain eksplisit. Simple Icons (CC0) satu warna
yang sebelumnya dipakai 10 layanan sudah diganti seluruhnya; file
vector Simple Icons lama dihapus.

## Ikon situs custom

Saat profil custom dibuat, ikon diambil **dari situs itu sendiri**,
tanpa layanan favicon pihak ketiga (tanpa Google favicon service dll):

1. Baca HTML origin domain yang user masukkan (`scheme://host/` saja —
   path/query/fragment URL user tidak ikut dikirim).
2. Cari kandidat: manifest icons (`<link rel="manifest">` → `icons[]`),
   `apple-touch-icon`, `rel="icon"`; pilih terbesar masuk akal
   (target ≥64px, ideal ±192px). Bila tidak ada, coba
   `/apple-touch-icon.png` lalu `/favicon.ico` di origin yang sama
   (ICO ber-PNG di dalamnya didukung).
3. Cache lokal per profil di `filesDir/custom_icons/<profileId>.png`
   (maks 192px), tampil full-bleed di kartu grid/daftar, dialog edit,
   top bar web Gecko. Background; gagal ambil ikon tidak menggagalkan
   pembuatan profil (fallback ikon bahasa), kartu diperbarui setelah
   ikon siap.
4. Dialog edit profil custom: tombol **Muat ulang ikon** (URL
   tersimpan). Edit URL custom: cache lama dibuang, ikon URL baru
   dimuat. Duplikat custom: file cache disalin (URL sama persis);
   bila belum ada cache, diambil dari situsnya. Hapus profil: file
   cache ikon ikut dihapus.

Batas aman: hanya http/https tanpa userinfo; redirect maks 5 dan
redirect HTML/manifest hanya ke host terkait (sama/subdomain/induk);
href ikon yang dinyatakan halaman sendiri boleh ke CDN situs itu,
tetap dibatasi skema + jumlah redirect; timeout connect/read 5 detik;
HTML maks 512 KB, manifest maks 256 KB, file ikon maks 512 KB, maks
6 kandidat; ikon decode 16–2048px, disimpan maks 192px. **Tidak ada
cookie/token/Authorization yang dikirim**; permintaan hanya ke domain
yang user masukkan plus CDN ikon yang halaman itu deklarasikan.
Log Debug hanya host, tanpa path/query/cookie/token.

## Ikon UI — Material Symbols (Apache-2.0)

Sumber: Material Symbols Rounded dari Google
(`fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<nama>/default/24px.svg`),
diunduh 2026-12-12, lisensi **Apache License 2.0**.

Ikon dibundel: `search`, `add`, `person`, `person_add`, `grid_view`,
`bug_report`, `delete`, `layers`, `chevron_right`, `language`,
`auto_awesome`, `smart_toy`, `chat_bubble`, `movie`, `forum`, `close`,
`info`, `apps`, `arrow_back`, `refresh`, `more_vert`,
`open_in_browser`, `content_copy`, `error`, `warning`, `download`,
`check`, `videocam`, `mic`, `location_on`, `explore`, `group`, `list`,
`lock`, `edit` (file `ic_<nama>.xml`). Path viewBox `0 -960 960 960`
digeser `<group android:translateY="960">` (kecuali `edit`, viewport 24).

# Ikon: sumber & lisensi

Semua ikon dibundel offline sebagai Android vector drawable di
`app/src/main/res/drawable/`. Tidak ada dependency UI/ikon tambahan
(tidak ada Compose/Material Components) — tiap ikon satu file XML kecil.

## Ikon brand layanan — Simple Icons (CC0 1.0)

Sumber: [Simple Icons](https://simpleicons.org) lewat CDN resmi
`cdn.simpleicons.org/<slug>`, diunduh 2026-12-12. Lisensi Simple Icons
adalah **CC0 1.0 Universal** (diverifikasi dari `LICENSE.md` repo
simple-icons/simple-icons pada tanggal yang sama). Logo/nama brand tetap
milik pemilik brand masing-masing; ikon dipakai hanya untuk menandai
layanan tujuan profil.

| Layanan | Slug Simple Icons | File |
|---|---|---|
| Claude | `claude` | `ic_brand_claude.xml` |
| Gemini | `googlegemini` | `ic_brand_gemini.xml` |
| ElevenLabs | `elevenlabs` | `ic_brand_elevenlabs.xml` |
| Suno | `suno` | `ic_brand_suno.xml` |
| Instagram | `instagram` | `ic_brand_instagram.xml` |
| Facebook | `facebook` | `ic_brand_facebook.xml` |
| TikTok | `tiktok` | `ic_brand_tiktok.xml` |
| YouTube | `youtube` | `ic_brand_youtube.xml` |
| X | `x` | `ic_brand_x.xml` |
| Threads | `threads` | `ic_brand_threads.xml` |

Warna ikon = warna brand dari file SVG Simple Icons. Di UI logo tampil
di atas tile warna brand yang sangat muda.

### Layanan tanpa brand icon (tile simbol)

Tidak tersedia di Simple Icons saat dicek 2026-12-12 (CDN mengembalikan
404), jadi memakai tile warna brand + ikon simbol Material Symbols
(bukan huruf polos, bukan logo tiruan):

| Layanan | Alasan | Ikon simbol |
|---|---|---|
| ChatGPT | slug `openai` & `chatgpt` 404 di Simple Icons | `ic_forum` |
| Muse AI | tidak ada di Simple Icons | `ic_auto_awesome` |
| Flow | tidak ada brand icon tersendiri di Simple Icons | `ic_movie` |
| Manus | slug `manus` 404 di Simple Icons | `ic_smart_toy` |
| Dola | slug `dola` 404 di Simple Icons | `ic_chat_bubble` |
| Situs custom | bukan brand | `ic_language` |

## Ikon UI — Material Symbols (Apache-2.0)

Sumber: Material Symbols Rounded dari Google
(`fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<nama>/default/24px.svg`),
diunduh 2026-12-12. Lisensi **Apache License 2.0** (diverifikasi dari
`LICENSE` repo google/material-design-icons).

Ikon yang dibundel: `search`, `add`, `person`, `person_add`, `grid_view`,
`bug_report`, `delete`, `layers`, `chevron_right`, `language`,
`auto_awesome`, `smart_toy`, `chat_bubble`, `movie`, `forum`, `close`,
`info`, `apps` (file `ic_<nama>.xml`).

Ditambah pada Bagian 2 (top bar web, menu, error, izin, layar Debug;
sumber + lisensi Apache-2.0 yang sama, diunduh 2026-12-12 dari URL pola
yang sama di atas): `arrow_back`, `refresh`, `more_vert`,
`open_in_browser`, `content_copy`, `error`, `warning`, `download`,
`check`, `videocam`, `mic`, `location_on`, `explore`, `group`, `list`,
`lock` (file `ic_<nama>.xml`).

Path SVG Material Symbols memakai viewBox `0 -960 960 960`; di vector
drawable digeser dengan `<group android:translateY="960">`.

Ditambah pada paket fitur Gecko Bagian 1: `edit` (`ic_edit.xml`, path
Material Icons "edit", lisensi Apache-2.0 yang sama, viewport 24).

package com.arbdevai.webclone

/**
 * 20 subclass Activity nyata, satu per slot.
 *
 * PENTING (bug v0.2.0): android:process pada <activity-alias> adalah
 * atribut invalid yang diam-diam diabaikan Android — alias tidak bisa
 * punya proses berbeda dari targetActivity-nya. Akibatnya semua slot
 * dulu jalan di proses main dan berbagi satu profil WebView yang sama.
 * Karena itu tiap slot sekarang Activity sungguhan:
 * - flavor webview: dideklarasikan dengan android:process=":web<N>"
 *   di manifest flavor, jadi setDataDirectorySuffix benar-benar
 *   terpasang per proses slot;
 * - flavor gecko: dideklarasikan tanpa proses terpisah (satu
 *   GeckoRuntime di proses utama, isolasi lewat contextId per slot —
 *   lihat README/manifest flavor gecko).
 */
class WebSlot1Activity : WebViewActivity()
class WebSlot2Activity : WebViewActivity()
class WebSlot3Activity : WebViewActivity()
class WebSlot4Activity : WebViewActivity()
class WebSlot5Activity : WebViewActivity()
class WebSlot6Activity : WebViewActivity()
class WebSlot7Activity : WebViewActivity()
class WebSlot8Activity : WebViewActivity()
class WebSlot9Activity : WebViewActivity()
class WebSlot10Activity : WebViewActivity()
class WebSlot11Activity : WebViewActivity()
class WebSlot12Activity : WebViewActivity()
class WebSlot13Activity : WebViewActivity()
class WebSlot14Activity : WebViewActivity()
class WebSlot15Activity : WebViewActivity()
class WebSlot16Activity : WebViewActivity()
class WebSlot17Activity : WebViewActivity()
class WebSlot18Activity : WebViewActivity()
class WebSlot19Activity : WebViewActivity()
class WebSlot20Activity : WebViewActivity()

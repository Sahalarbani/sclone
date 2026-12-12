package com.arbdevai.webclone

/**
 * Activity nyata per slot. android:process pada <activity-alias> adalah
 * atribut invalid yang diam-diam diabaikan Android (bug v0.1.0/v0.2.0:
 * semua slot jalan di proses main dan berbagi profil WebView default).
 * Karena itu tiap slot adalah subclass Activity sendiri yang
 * dideklarasikan di manifest dengan android:process=":web<N>".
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

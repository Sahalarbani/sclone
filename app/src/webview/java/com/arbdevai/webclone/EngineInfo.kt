package com.arbdevai.webclone

import android.content.Context
import android.webkit.WebView

/** Info engine flavor webview untuk layar Debug (kontrak sama di gecko). */
object EngineInfo {

    fun label(context: Context): String {
        val pkg = try {
            WebView.getCurrentWebViewPackage()
        } catch (_: Exception) {
            null
        }
        return if (pkg != null) {
            "WebView (Chromium) ${pkg.versionName ?: "?"} • ${pkg.packageName}"
        } else {
            "WebView (Chromium)"
        }
    }
}

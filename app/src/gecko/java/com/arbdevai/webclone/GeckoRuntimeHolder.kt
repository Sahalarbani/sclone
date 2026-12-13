package com.arbdevai.webclone

import android.annotation.SuppressLint
import android.content.Context
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * Satu GeckoRuntime untuk seluruh proses aplikasi (batas API GeckoView:
 * satu runtime per proses, terikat umur proses, bukan umur activity).
 *
 * Isolasi per profil BUKAN dari runtime terpisah, melainkan dari
 * GeckoSessionSettings.contextId("slot<N>") pada tiap sesi: Mozilla
 * mempartisi cookie jar dan penyimpanan web (localStorage, IndexedDB,
 * cache) per contextId, persisten antar restart. Sesi dengan contextId
 * berbeda tidak berbagi penyimpanan, dan aplikasi tidak pernah membaca
 * atau menyalin cookie antar slot.
 */
object GeckoRuntimeHolder {

    @Volatile
    private var runtime: GeckoRuntime? = null

    fun peek(): GeckoRuntime? = runtime

    fun getOrCreate(context: Context): GeckoRuntime {
        runtime?.let { return it }
        return synchronized(this) {
            runtime ?: create(context.applicationContext).also { runtime = it }
        }
    }

    // WrongConstant: anotasi @IntDef CookieBehavior di AAR
    // GeckoView 128 belum memuat ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
    // padahal konstanta itu ada di dex/runtime 128 (terverifikasi)
    // dan dipakai Firefox untuk isolasi cookie pihak ketiga.
    @SuppressLint("WrongConstant")
    private fun create(appContext: Context): GeckoRuntime {
        val startedAt = System.currentTimeMillis()
        val settings = GeckoRuntimeSettings.Builder()
            // Cookie pihak ketiga DIISOLASI per situs utama (dynamic
            // first-party isolation / Total Cookie Protection, audit
            // S3), bukan lagi ACCEPT_ALL. Ini perilaku bawaan Firefox
            // modern: cookie pihak ketiga tidak diblokir membabi
            // buta (yang bisa mematahkan login Google/OAuth), tetapi
            // dipartisi per situs yang sedang dibuka sehingga tracker
            // tidak bisa mengikuti user lintas situs di dalam satu
            // slot. Cookie pihak pertama (login di domain layanannya
            // sendiri) tidak berubah, jadi sesi login lama tetap
            // berlaku. Isolasi antar slot tetap dari contextId:
            // cookie slot A tidak pernah terlihat oleh slot B.
            // Konstanta terbukti ada di GeckoView 128 yang dibundel
            // (dex v0.5.4: ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS).
            .contentBlocking(
                ContentBlocking.Settings.Builder()
                    .cookieBehavior(
                        ContentBlocking.CookieBehavior
                            .ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
                    )
                    .build()
            )
            .javaScriptEnabled(true)
            .build()
        val runtime = GeckoRuntime.create(appContext, settings)
        AppLog.log(
            appContext, AppLog.Category.SISTEM,
            "Runtime Gecko siap dalam " +
                "${System.currentTimeMillis() - startedAt} ms " +
                "(proses ${AppLog.processName()}, cookie pihak " +
                "ketiga diisolasi per situs)",
        )
        return runtime
    }
}

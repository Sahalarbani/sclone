package com.arbdevai.webclone

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pencatatan crash ke log Debug (AppLog), ditambah di 0.5.1 setelah
 * crash native v0.5.0 tidak meninggalkan jejak apa pun di log in-app.
 *
 * Dua jalur:
 * 1. Uncaught exception Java: dicatat (thread + kelas exception +
 *    pesan terpotong) sebelum handler bawaan dijalankan, jadi proses
 *    tetap mati seperti biasa, hanya jejaknya tertinggal.
 * 2. Crash native (SIGSEGV dsb) tidak bisa ditangkap handler Java.
 *    Saat aplikasi dibuka berikutnya, ApplicationExitInfo terakhir
 *    (API 30+) dibaca dan dicatat sekali ke log Debug kategori Error:
 *    waktu, reason, status, deskripsi singkat. Timestamp terakhir
 *    yang sudah dilaporkan disimpan supaya tidak dobel tiap buka.
 *
 * Privasi: hanya metadata proses sendiri. Tidak ada cookie, token,
 * URL, atau isi halaman yang dicatat. Deskripsi exit dipotong dan
 * dibersihkan AppLog dari newline/tab.
 */
object CrashReporter {

    private const val PREFS = "crash_reporter"
    private const val KEY_LAST_REPORTED_TS = "last_reported_exit_ts"
    private const val MAX_TEXT = 300

    @Volatile
    private var installed = false

    /** Pasang handler + laporkan exit sebelumnya. Aman dipanggil sekali di Application.onCreate. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        installUncaughtHandler(appContext)
        reportPreviousExit(appContext)
    }

    private fun installUncaughtHandler(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val message = error.message?.take(MAX_TEXT) ?: "-"
                AppLog.log(
                    context,
                    AppLog.Category.ERROR,
                    "Crash Java di thread ${thread.name}: " +
                        "${error.javaClass.name}: $message",
                )
            } catch (_: Exception) {
                // Pencatatan crash tidak boleh menghalangi handler bawaan.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                // Tanpa handler bawaan proses harus tetap berakhir.
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    private fun reportPreviousExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val manager = context.getSystemService(ActivityManager::class.java)
                ?: return
            val exits = manager.getHistoricalProcessExitReasons(
                context.packageName, 0, 1,
            )
            val exit = exits.firstOrNull() ?: return
            // Hanya exit yang berarti crash/ANR/native, bukan keluar
            // normal, force-stop user, atau dibunuh sistem karena RAM.
            val reportable = exit.reason == ApplicationExitInfo.REASON_CRASH ||
                exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                exit.reason == ApplicationExitInfo.REASON_ANR
            if (!reportable) return

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getLong(KEY_LAST_REPORTED_TS, 0L) >= exit.timestamp) return
            prefs.edit().putLong(KEY_LAST_REPORTED_TS, exit.timestamp).apply()

            val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(Date(exit.timestamp))
            val reasonText = when (exit.reason) {
                ApplicationExitInfo.REASON_CRASH -> "crash Java"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash native"
                ApplicationExitInfo.REASON_ANR -> "ANR"
                else -> "reason ${exit.reason}"
            }
            val description = exit.description?.take(MAX_TEXT) ?: "-"
            AppLog.log(
                context,
                AppLog.Category.ERROR,
                "Proses sebelumnya mati: $whenText, $reasonText " +
                    "(reason=${exit.reason}, status=${exit.status}, " +
                    "proses=${exit.processName}, $description)",
            )
        } catch (_: Exception) {
            // Exit info tidak tersedia di sebagian perangkat; abaikan.
        }
    }
}

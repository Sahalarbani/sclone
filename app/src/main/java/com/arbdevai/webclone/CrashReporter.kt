package com.arbdevai.webclone

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pencatatan crash ke log Debug (AppLog), ditambah di 0.5.1 setelah
 * crash native v0.5.0 tidak meninggalkan jejak apa pun di log in-app.
 * Diperkuat di 0.5.5 (audit v0.5.3 S8).
 *
 * Dua jalur:
 * 1. Uncaught exception Java: dicatat (thread, kelas exception, pesan
 *    teredaksi, ringkasan stack trace, versi aplikasi, perangkat)
 *    sebelum handler bawaan dijalankan, jadi proses tetap mati
 *    seperti biasa, hanya jejaknya tertinggal.
 * 2. Crash native (SIGSEGV dsb) tidak bisa ditangkap handler Java.
 *    Saat aplikasi dibuka berikutnya, beberapa ApplicationExitInfo
 *    terakhir (API 30+) dibaca; semua exit crash/ANR proses utama
 *    yang belum pernah dilaporkan dicatat sekali (dedupe per
 *    timestamp), jadi crash utama tidak tertutup exit lain sesudahnya.
 *
 * Hanya proses utama: proses anak Gecko (:media/:gpu/:socket) dan
 * proses slot WebView tidak memasang handler dan tidak menulis
 * penanda dedupe SharedPreferences (tidak aman multi-proses, audit
 * S8). Crash proses anak tetap terlihat lewat exit info proses
 * utama berikutnya bila proses utama ikut mati; bila hanya proses
 * anak yang mati, overlay error sesi yang menampilkannya.
 *
 * Privasi: pesan exception dan deskripsi exit diredaksi
 * [PureLogic.redactSensitive] (URL dipotong jadi skema+host, token
 * panjang disamarkan) dan dipotong. Tidak ada cookie, token,
 * password, query URL, atau isi halaman yang dicatat.
 */
object CrashReporter {

    private const val PREFS = "crash_reporter"
    private const val KEY_LAST_REPORTED_TS = "last_reported_exit_ts"
    private const val MAX_TEXT = 300
    private const val MAX_EXITS = 10

    @Volatile
    private var installed = false

    /** Pasang handler + laporkan exit sebelumnya. Aman dipanggil sekali di Application.onCreate. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        if (!isMainProcess(appContext)) return
        installUncaughtHandler(appContext)
        reportPreviousExits(appContext)
    }

    private fun isMainProcess(context: Context): Boolean = try {
        Application.getProcessName() == context.packageName
    } catch (_: Exception) {
        false
    }

    private fun appVersion(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName ?: "?"} (${info.longVersionCode})"
    } catch (_: Exception) {
        "?"
    }

    private fun installUncaughtHandler(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val message = PureLogic.redactSensitive(
                    error.message?.take(MAX_TEXT) ?: "-"
                )
                AppLog.log(
                    context,
                    AppLog.Category.ERROR,
                    "Crash Java di thread ${thread.name}: " +
                        "${error.javaClass.name}: $message | " +
                        "stack: ${PureLogic.stackSummary(error)} | " +
                        "app ${appVersion(context)}, " +
                        "${Build.MANUFACTURER} ${Build.MODEL}, " +
                        "Android ${Build.VERSION.RELEASE} " +
                        "(API ${Build.VERSION.SDK_INT})",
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

    private fun reportPreviousExits(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val manager = context.getSystemService(ActivityManager::class.java)
                ?: return
            val exits = manager.getHistoricalProcessExitReasons(
                context.packageName, 0, MAX_EXITS,
            )
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastReported = prefs.getLong(KEY_LAST_REPORTED_TS, 0L)
            // Hanya exit crash/ANR proses utama yang lebih baru dari
            // yang terakhir dilaporkan; urut lama -> baru supaya log
            // terbaca kronologis. Dedupe per timestamp: penanda
            // dimajukan ke timestamp terbesar yang dilaporkan.
            val reportable = exits.filter { exit ->
                exit.processName == context.packageName &&
                    exit.timestamp > lastReported &&
                    (exit.reason == ApplicationExitInfo.REASON_CRASH ||
                        exit.reason ==
                        ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        exit.reason == ApplicationExitInfo.REASON_ANR)
            }.sortedBy { it.timestamp }
            if (reportable.isEmpty()) return
            prefs.edit()
                .putLong(KEY_LAST_REPORTED_TS, reportable.maxOf { it.timestamp })
                .apply()
            for (exit in reportable) {
                val whenText = SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.US,
                ).format(Date(exit.timestamp))
                val reasonText = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "crash Java"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash native"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    else -> "reason ${exit.reason}"
                }
                val description = PureLogic.redactSensitive(
                    exit.description?.take(MAX_TEXT) ?: "-"
                )
                AppLog.log(
                    context,
                    AppLog.Category.ERROR,
                    "Proses sebelumnya mati: $whenText, $reasonText " +
                        "(reason=${exit.reason}, status=${exit.status}, " +
                        "proses=${exit.processName}, $description) | " +
                        "app ${appVersion(context)}",
                )
            }
        } catch (_: Exception) {
            // Exit info tidak tersedia di sebagian perangkat; abaikan.
        }
    }
}

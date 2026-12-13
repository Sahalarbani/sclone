package com.arbdevai.webclone

import android.app.Application
import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Log debug bersama (source set main, dipakai kedua flavor).
 *
 * Mekanisme lintas proses: tiap proses menulis HANYA file log-nya sendiri
 * di `filesDir/applog/<nama-proses>.log` (append satu baris per entri).
 * Flavor webview: proses main menulis `...webclone.log`, tiap slot
 * `:web<N>` menulis file-nya sendiri — tidak ada dua proses yang menulis
 * file yang sama, jadi tidak butuh lock antar proses dan tidak mengandalkan
 * SharedPreferences multi-proses (yang memang tidak aman). Layar Debug di
 * proses main membaca SEMUA file di direktori itu, menggabungkan, mengurutkan
 * dari timestamp, dan menampilkan maks [MAX_ENTRIES] entri terbaru
 * (ring buffer logis). Flavor gecko satu proses, mekanismenya sama.
 *
 * Privasi: pemanggil WAJIB memakai [hostPath]/[hostOnly] untuk URL —
 * query dan fragment tidak pernah dicatat. Cookie/token/password tidak
 * pernah masuk ke sini; pesan dibersihkan dari newline/tab saat ditulis.
 */
object AppLog {

    enum class Category(val label: String) {
        SLOT("Slot"),
        NAV("Navigasi"),
        ERROR("Error"),
        IZIN("Izin"),
        DOWNLOAD("Download"),
        PROFIL("Profil"),
        SISTEM("Sistem"),
        UPDATE("Update"),
    }

    data class Entry(val timeMillis: Long, val category: Category, val message: String) {
        fun timeText(): String =
            SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timeMillis))

        fun line(): String = "${timeText()} [${category.label}] $message"
    }

    const val MAX_ENTRIES = 500
    private const val DIR_NAME = "applog"
    private const val TRIM_BYTES = 256 * 1024
    private const val KEEP_LINES = 400

    /** Catat satu entri. Tidak pernah melempar exception ke pemanggil. */
    @Synchronized
    fun log(context: Context, category: Category, message: String) {
        try {
            val dir = logDir(context)
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, processFileName())
            val clean = message.replace('\n', ' ').replace('\t', ' ').trim()
            file.appendText(
                "${System.currentTimeMillis()}\t${category.name}\t$clean\n",
                Charsets.UTF_8,
            )
            trimIfNeeded(file)
        } catch (_: Exception) {
            // Log tidak boleh menjatuhkan aplikasi.
        }
    }

    /** Semua entri dari semua proses, terbaru di atas, maks [MAX_ENTRIES]. */
    fun readAll(context: Context): List<Entry> {
        val dir = logDir(context)
        val files = try {
            dir.listFiles()?.filter { it.isFile && it.name.endsWith(".log") }
                ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        val entries = mutableListOf<Entry>()
        for (file in files) {
            try {
                file.forEachLine(Charsets.UTF_8) { line ->
                    parse(line)?.let { entries += it }
                }
            } catch (_: Exception) {
                // File proses lain mungkin sedang ditulis; lewati yang rusak.
            }
        }
        return entries.sortedByDescending { it.timeMillis }.take(MAX_ENTRIES)
    }

    /** Hapus semua file log semua proses (best-effort). */
    fun clear(context: Context) {
        try {
            logDir(context).listFiles()?.forEach { file ->
                try {
                    file.delete()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    /** "host/path" saja — query + fragment selalu dibuang. */
    fun hostPath(url: String?): String {
        if (url.isNullOrBlank()) return "-"
        return try {
            val uri = Uri.parse(url)
            val host = uri.host
            if (host.isNullOrBlank()) {
                uri.scheme ?: "-"
            } else {
                host + (uri.path ?: "")
            }
        } catch (_: Exception) {
            "-"
        }
    }

    /** Host saja (tanpa path/query/fragment). */
    fun hostOnly(url: String?): String {
        if (url.isNullOrBlank()) return "-"
        return try {
            Uri.parse(url).host ?: "-"
        } catch (_: Exception) {
            "-"
        }
    }

    /** URL aman untuk disalin user: scheme://host/path, tanpa query/fragment. */
    fun cleanUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host ?: return null
            if (scheme != "http" && scheme != "https") return null
            "$scheme://$host${uri.path ?: ""}"
        } catch (_: Exception) {
            null
        }
    }

    /** Nama proses saat ini (API 28+), aman dipanggil dari mana saja. */
    fun processName(): String = try {
        Application.getProcessName() ?: "?"
    } catch (_: Exception) {
        "?"
    }

    private fun parse(line: String): Entry? {
        val parts = line.split("\t", limit = 3)
        if (parts.size < 3) return null
        val time = parts[0].toLongOrNull() ?: return null
        val category = try {
            Category.valueOf(parts[1])
        } catch (_: Exception) {
            return null
        }
        return Entry(time, category, parts[2])
    }

    private fun logDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_NAME)

    private fun processFileName(): String {
        val process = try {
            Application.getProcessName() ?: "main"
        } catch (_: Exception) {
            "main"
        }
        return process.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".log"
    }

    /** Jaga file proses ini tetap kecil: simpan [KEEP_LINES] baris terakhir. */
    private fun trimIfNeeded(file: File) {
        try {
            if (file.length() <= TRIM_BYTES) return
            val lines = file.readLines(Charsets.UTF_8)
            if (lines.size > KEEP_LINES) {
                file.writeText(
                    lines.takeLast(KEEP_LINES).joinToString("\n") + "\n",
                    Charsets.UTF_8,
                )
            }
        } catch (_: Exception) {
        }
    }
}

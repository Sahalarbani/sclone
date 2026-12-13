package com.arbdevai.webclone

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-app update Sclone Gecko dari GitHub Releases publik
 * Sahalarbani/sclone (endpoint latest, tanpa token di app).
 *
 * Skema rilis: tag `v<versi>-gecko` (mis. v0.5.0-gecko), asset
 * `Sclone-Gecko-v<versi>.apk`. App membandingkan semver tag/asset
 * dengan versionName terinstall (suffix -gecko dibuang); versi sama
 * atau lebih lama tidak pernah ditawarkan (anti-downgrade).
 *
 * Unduhan disimpan di cacheDir/updates (bukan folder Download),
 * diverifikasi sebelum install: package sama, versionCode arsip
 * lebih tinggi, signature sama dengan terinstall, dan SHA-256 cocok
 * digest asset GitHub API bila tersedia. Gagal verifikasi = file
 * dibuang, tidak pernah dipasang.
 *
 * Log kategori UPDATE tidak mencatat token/query URL (hanya host).
 */
object UpdateManager {

    private const val LATEST_URL =
        "https://api.github.com/repos/Sahalarbani/sclone/releases/latest"
    private const val PREFS = "webclone_update"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val KEY_PENDING_FILE = "pending_file"
    private const val KEY_PENDING_VERSION = "pending_version"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

    /**
     * Batas ukuran unduhan pembaruan (audit S15): jauh di atas APK
     * saat ini (~85 MB) supaya engine yang lebih besar nanti tetap
     * muat, tapi terbatas supaya respons jahat/rusak tidak memenuhi
     * penyimpanan. Melewati batas = unduhan dibatalkan + file dibuang.
     */
    const val MAX_DOWNLOAD_BYTES = 300L * 1024 * 1024
    const val GECKO_PACKAGE = "com.arbdevai.webclone.gecko"

    data class ReleaseInfo(
        val version: String,
        val tag: String,
        val notes: String,
        val assetName: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val sha256Hex: String?,
    )

    sealed class CheckResult {
        data class UpToDate(val installedVersion: String) : CheckResult()
        data class UpdateAvailable(val info: ReleaseInfo) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    /** Pegangan unduhan berjalan supaya bisa dibatalkan dari UI. */
    class DownloadHandle {
        @Volatile var cancelled = false
            private set
        @Volatile var connection: HttpURLConnection? = null

        fun cancel() {
            cancelled = true
            try {
                connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Unduhan melewati [MAX_DOWNLOAD_BYTES]; pesan user khusus. */
    private class DownloadTooLargeException : IOException()

    fun isGeckoFlavor(context: Context): Boolean =
        context.packageName == GECKO_PACKAGE

    /** versionName terinstall tanpa suffix flavor, mis. "0.5.0". */
    fun installedVersionName(context: Context): String = try {
        val raw = context.packageManager
            .getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
        raw.removeSuffix("-gecko")
    } catch (_: Exception) {
        "0.0.0"
    }

    fun installedVersionCode(context: Context): Long = try {
        context.packageManager
            .getPackageInfo(context.packageName, 0).longVersionCode
    } catch (_: Exception) {
        0L
    }

    fun lastCheckMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHECK, 0L)

    fun lastCheckText(context: Context): String {
        val ms = lastCheckMs(context)
        if (ms <= 0L) return "Belum pernah dicek"
        val fmt = SimpleDateFormat("d MMM yyyy HH:mm", Locale("in", "ID"))
        return "Terakhir dicek: ${fmt.format(Date(ms))}"
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "ukuran tidak diketahui"
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb).replace('.', ',')
    }

    // ---------------------------------------------------------------
    // Cek pembaruan
    // ---------------------------------------------------------------

    fun checkAsync(context: Context, callback: (CheckResult) -> Unit) {
        val appContext = context.applicationContext
        Thread {
            val result = try {
                checkBlocking(appContext)
            } catch (e: Exception) {
                AppLog.log(
                    appContext, AppLog.Category.UPDATE,
                    "Cek pembaruan gagal: ${e.javaClass.simpleName}",
                )
                CheckResult.Error(
                    "Tidak bisa terhubung. Periksa internet lalu coba lagi.",
                )
            }
            // Hanya cek yang BERHASIL (terbaru / ada pembaruan) yang
            // dicatat sebagai terakhir dicek. Cek gagal (jaringan,
            // rate limit GitHub, data rusak) TIDAK mengunci cek
            // otomatis berikutnya selama 24 jam (audit S15).
            if (result !is CheckResult.Error) {
                prefs(appContext).edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                    .apply()
            }
            mainHandler.post { callback(result) }
        }.start()
    }

    private fun checkBlocking(context: Context): CheckResult {
        val connection = openConnection(LATEST_URL, context)
        try {
            val code = connection.responseCode
            when {
                code == 404 -> {
                    AppLog.log(
                        context, AppLog.Category.UPDATE,
                        "Cek pembaruan: belum ada rilis (404)",
                    )
                    return CheckResult.Error(
                        "Belum ada rilis pembaruan yang diterbitkan.",
                    )
                }
                code == 403 -> {
                    val remaining =
                        connection.getHeaderField("X-RateLimit-Remaining")
                    AppLog.log(
                        context, AppLog.Category.UPDATE,
                        "Cek pembaruan ditolak GitHub (403, " +
                            "rate-limit-remaining=$remaining)",
                    )
                    return CheckResult.Error(
                        if (remaining == "0") {
                            "GitHub membatasi permintaan sementara " +
                                "(rate limit). Coba lagi nanti."
                        } else {
                            "GitHub menolak permintaan (403). Coba lagi nanti."
                        },
                    )
                }
                code != 200 -> {
                    AppLog.log(
                        context, AppLog.Category.UPDATE,
                        "Cek pembaruan: server menjawab $code",
                    )
                    return CheckResult.Error(
                        "Server pembaruan menjawab $code. Coba lagi nanti.",
                    )
                }
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            val notes = json.optString("body").trim()
            val assets = json.optJSONArray("assets")
            var assetVersion: String? = null
            var assetName: String? = null
            var downloadUrl: String? = null
            var sizeBytes = 0L
            var sha256Hex: String? = null
            if (assets != null) {
                val pattern = Regex("""Sclone-Gecko-v(\d+\.\d+\.\d+)\.apk""")
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    val match = pattern.matchEntire(name) ?: continue
                    assetVersion = match.groupValues[1]
                    assetName = name
                    downloadUrl = asset.optString("browser_download_url")
                    sizeBytes = asset.optLong("size", 0L)
                    val digest = asset.optString("digest")
                    sha256Hex = if (digest.startsWith("sha256:")) {
                        digest.removePrefix("sha256:").lowercase()
                    } else {
                        null
                    }
                    break
                }
            }
            val version = parseVersion(tag)?.let { formatVersion(it) }
                ?: assetVersion
            if (version == null || assetName == null ||
                downloadUrl.isNullOrBlank()
            ) {
                AppLog.log(
                    context, AppLog.Category.UPDATE,
                    "Cek pembaruan: rilis $tag tanpa asset Gecko yang cocok",
                )
                return CheckResult.Error(
                    "Data pembaruan tidak terbaca. Coba lagi nanti.",
                )
            }
            val installed = installedVersionName(context)
            val cmp = compareVersions(version, installed)
            AppLog.log(
                context, AppLog.Category.UPDATE,
                "Cek pembaruan: terinstall $installed, rilis terbaru " +
                    "$version (tag $tag, asset $assetName, " +
                    "${formatSize(sizeBytes)})",
            )
            return if (cmp > 0) {
                CheckResult.UpdateAvailable(
                    ReleaseInfo(
                        version = version,
                        tag = tag,
                        notes = notes,
                        assetName = assetName,
                        downloadUrl = downloadUrl,
                        sizeBytes = sizeBytes,
                        sha256Hex = sha256Hex,
                    ),
                )
            } else {
                CheckResult.UpToDate(installed)
            }
        } finally {
            connection.disconnect()
        }
    }

    // ---------------------------------------------------------------
    // Unduh + verifikasi
    // ---------------------------------------------------------------

    fun downloadAsync(
        context: Context,
        info: ReleaseInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        onDone: (file: File) -> Unit,
        onCancelled: () -> Unit,
        onError: (message: String) -> Unit,
    ): DownloadHandle {
        val appContext = context.applicationContext
        val handle = DownloadHandle()
        Thread {
            downloadBlocking(
                appContext, info, handle, onProgress, onDone,
                onCancelled, onError,
            )
        }.start()
        return handle
    }

    private fun downloadBlocking(
        appContext: Context,
        info: ReleaseInfo,
        handle: DownloadHandle,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        onDone: (file: File) -> Unit,
        onCancelled: () -> Unit,
        onError: (message: String) -> Unit,
    ) {
            var partFile: File? = null
            try {
                if (info.sizeBytes > MAX_DOWNLOAD_BYTES) {
                    AppLog.log(
                        appContext, AppLog.Category.UPDATE,
                        "Unduhan pembaruan ${info.version} ditolak: " +
                            "ukuran asset ${formatSize(info.sizeBytes)} " +
                            "melewati batas " +
                            formatSize(MAX_DOWNLOAD_BYTES),
                    )
                    mainHandler.post {
                        onError(
                            "Ukuran pembaruan tidak wajar " +
                                "(${formatSize(info.sizeBytes)}), " +
                                "unduhan dibatalkan demi keamanan.",
                        )
                    }
                    return
                }
                val dir = updatesDir(appContext)
                // Hapus unduhan lama sebelum mulai (termasuk .part
                // sisa unduhan terputus); pending lama ikut dibuang
                // karena akan diganti unduhan ini.
                dir.listFiles()?.forEach { it.delete() }
                clearPendingPrefs(appContext)
                partFile = File(dir, info.assetName + ".part")
                AppLog.log(
                    appContext, AppLog.Category.UPDATE,
                    "Unduh pembaruan ${info.version} mulai dari host " +
                        AppLog.hostOnly(info.downloadUrl) +
                        " (${formatSize(info.sizeBytes)})",
                )
                val connection = openConnection(info.downloadUrl, appContext)
                handle.connection = connection
                try {
                    val code = connection.responseCode
                    if (code != 200) {
                        throw IOException("HTTP $code")
                    }
                    val total = if (info.sizeBytes > 0) {
                        info.sizeBytes
                    } else {
                        connection.contentLengthLong
                    }
                    if (total > MAX_DOWNLOAD_BYTES) {
                        throw DownloadTooLargeException()
                    }
                    var downloaded = 0L
                    var lastReportMs = 0L
                    connection.inputStream.use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (handle.cancelled) break
                                val read = input.read(buffer)
                                if (read < 0) break
                                downloaded += read
                                if (downloaded > MAX_DOWNLOAD_BYTES) {
                                    throw DownloadTooLargeException()
                                }
                                output.write(buffer, 0, read)
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 200) {
                                    lastReportMs = now
                                    val snapshot = downloaded
                                    mainHandler.post {
                                        onProgress(snapshot, total)
                                    }
                                }
                            }
                        }
                    }
                    if (handle.cancelled) {
                        partFile.delete()
                        AppLog.log(
                            appContext, AppLog.Category.UPDATE,
                            "Unduhan pembaruan ${info.version} dibatalkan",
                        )
                        mainHandler.post { onCancelled() }
                        return
                    }
                    mainHandler.post { onProgress(downloaded, total) }
                } finally {
                    connection.disconnect()
                    handle.connection = null
                }

                val verifyError = verifyDownloaded(appContext, partFile, info)
                if (verifyError != null) {
                    partFile.delete()
                    AppLog.log(
                        appContext, AppLog.Category.UPDATE,
                        "Verifikasi pembaruan ${info.version} GAGAL: " +
                            verifyError,
                    )
                    mainHandler.post { onError(verifyError) }
                    return
                }
                val finalFile = File(dir, info.assetName)
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                prefs(appContext).edit()
                    .putString(KEY_PENDING_FILE, finalFile.absolutePath)
                    .putString(KEY_PENDING_VERSION, info.version)
                    .apply()
                AppLog.log(
                    appContext, AppLog.Category.UPDATE,
                    "Pembaruan ${info.version} terunduh dan terverifikasi " +
                        "(${formatSize(finalFile.length())}), siap dipasang",
                )
                mainHandler.post { onDone(finalFile) }
            } catch (e: Exception) {
                partFile?.delete()
                if (e is DownloadTooLargeException) {
                    AppLog.log(
                        appContext, AppLog.Category.UPDATE,
                        "Unduhan pembaruan ${info.version} dibatalkan: " +
                            "melewati batas ukuran " +
                            formatSize(MAX_DOWNLOAD_BYTES),
                    )
                    mainHandler.post {
                        onError(
                            "Unduhan pembaruan melewati batas ukuran " +
                                "wajar (${formatSize(MAX_DOWNLOAD_BYTES)}), " +
                                "dibatalkan demi keamanan.",
                        )
                    }
                } else if (handle.cancelled) {
                    AppLog.log(
                        appContext, AppLog.Category.UPDATE,
                        "Unduhan pembaruan ${info.version} dibatalkan",
                    )
                    mainHandler.post { onCancelled() }
                } else {
                    AppLog.log(
                        appContext, AppLog.Category.UPDATE,
                        "Unduhan pembaruan ${info.version} gagal: " +
                            "${e.javaClass.simpleName} ${e.message ?: ""}",
                    )
                    mainHandler.post {
                        onError(
                            "Unduhan terputus. Periksa internet lalu " +
                                "coba lagi.",
                        )
                    }
                }
            }
    }

    /** Verifikasi file hasil unduhan; null = lolos, selain itu pesan user. */
    private fun verifyDownloaded(
        context: Context,
        file: File,
        info: ReleaseInfo,
    ): String? {
        if (info.sizeBytes > 0 && file.length() != info.sizeBytes) {
            return "File unduhan rusak (ukuran tidak cocok), dibatalkan. " +
                "Coba unduh lagi."
        }
        if (info.sha256Hex != null) {
            val actual = sha256Hex(file)
            if (!actual.equals(info.sha256Hex, ignoreCase = true)) {
                return "File unduhan rusak (SHA-256 tidak cocok), " +
                    "dibatalkan. Coba unduh lagi."
            }
        }
        return verifyArchive(context, file)
    }

    /**
     * Verifikasi arsip APK terhadap app terinstall: package sama,
     * versionCode lebih tinggi, signature sama. Dipakai sesudah
     * unduh dan sekali lagi sebelum installer dibuka.
     */
    fun verifyArchive(context: Context, file: File): String? {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(
            file.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return "File pembaruan tidak terbaca sebagai APK, dibatalkan."
        if (archive.packageName != context.packageName) {
            return "File pembaruan bukan untuk aplikasi ini " +
                "(${archive.packageName}), dibatalkan."
        }
        if (archive.longVersionCode <= installedVersionCode(context)) {
            return "Versi file pembaruan tidak lebih baru dari yang " +
                "terinstall, dibatalkan."
        }
        val archiveCerts = signerCertHashes(archive.signingInfo)
        val installedCerts = try {
            signerCertHashes(
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                ).signingInfo,
            )
        } catch (_: Exception) {
            emptySet()
        }
        if (archiveCerts.isEmpty() || installedCerts.isEmpty() ||
            archiveCerts != installedCerts
        ) {
            return "Tanda tangan file pembaruan berbeda dari aplikasi " +
                "terinstall, dibatalkan demi keamanan."
        }
        return null
    }

    private fun signerCertHashes(
        signingInfo: android.content.pm.SigningInfo?,
    ): Set<String> {
        val signers = signingInfo?.apkContentsSigners ?: return emptySet()
        return signers.map { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------------------------------------------------------------
    // Pending install + bersih-bersih
    // ---------------------------------------------------------------

    fun pendingFile(context: Context): File? {
        val path = prefs(context).getString(KEY_PENDING_FILE, null)
            ?: return null
        val file = File(path)
        return if (file.isFile) file else null
    }

    fun pendingVersion(context: Context): String? =
        prefs(context).getString(KEY_PENDING_VERSION, null)

    fun clearPending(context: Context) {
        pendingFile(context)?.delete()
        clearPendingPrefs(context)
    }

    private fun clearPendingPrefs(context: Context) {
        prefs(context).edit()
            .remove(KEY_PENDING_FILE)
            .remove(KEY_PENDING_VERSION)
            .apply()
    }

    /**
     * Hapus file unduhan lama di cacheDir/updates selain [keep]
     * (mis. .part sisa unduhan terputus / APK versi sebelumnya).
     */
    fun cleanupOldDownloads(context: Context, keep: File?) {
        try {
            updatesDir(context).listFiles()?.forEach { file ->
                if (keep == null ||
                    file.absolutePath != keep.absolutePath
                ) {
                    file.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    fun updatesDir(context: Context): File {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // ---------------------------------------------------------------
    // Helper
    // ---------------------------------------------------------------

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun openConnection(url: String, context: Context): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty(
            "User-Agent",
            "Sclone-Gecko/${installedVersionName(context)}",
        )
        return connection
    }

    /** "v0.5.0-gecko" / "0.5.0" -> [0,5,0]; null bila tidak cocok. */
    fun parseVersion(raw: String?): IntArray? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:-.*)?""")
            .matchEntire(raw.trim()) ?: return null
        return intArrayOf(
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
            match.groupValues[3].toInt(),
        )
    }

    private fun formatVersion(parts: IntArray): String =
        "${parts[0]}.${parts[1]}.${parts[2]}"

    /** Banding numerik semver: >0 bila a lebih baru dari b. */
    fun compareVersions(a: String, b: String): Int {
        val pa = parseVersion(a) ?: return -1
        val pb = parseVersion(b) ?: return 1
        for (i in 0 until 3) {
            if (pa[i] != pb[i]) return pa[i] - pb[i]
        }
        return 0
    }
}

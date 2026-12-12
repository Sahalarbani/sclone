package com.arbdevai.webclone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.Executors

/**
 * Ikon situs custom: diambil dari situs itu sendiri (HTML origin yang
 * user masukkan -> manifest icons / apple-touch-icon / favicon), TANPA
 * layanan favicon pihak ketiga dan TANPA cookie/token apa pun.
 * Cache lokal per profil di `filesDir/custom_icons/<profileId>.png`.
 *
 * Batas aman: hanya http/https, redirect maks 5 ke host terkait
 * (host sama / subdomain / induknya), HTML maks 512KB, manifest maks
 * 256KB, file ikon maks 512KB, timeout connect/read 5 detik, ikon
 * disimpan maks 192px. Gagal ambil ikon tidak menggagalkan profil:
 * UI fallback ke ikon bahasa. Log Debug hanya host, tanpa query.
 */
object CustomIcons {

    private const val DIR_NAME = "custom_icons"
    private const val MAX_HTML_BYTES = 512 * 1024
    private const val MAX_MANIFEST_BYTES = 256 * 1024
    private const val MAX_ICON_BYTES = 512 * 1024
    private const val TIMEOUT_MS = 5_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_CANDIDATES = 6
    private const val STORE_PX = 192
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "Chrome/128.0 Mobile Safari/537.36 Sclone/0.4.0"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // Cache bitmap di memori supaya render kartu tidak decode berulang.
    private val memoryCache = mutableMapOf<String, Bitmap?>()

    private fun file(context: Context, profileId: String): File {
        val safe = profileId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(File(context.applicationContext.filesDir, DIR_NAME), "$safe.png")
    }

    /** Bitmap ikon cache profil, atau null bila belum ada/rusak. */
    @Synchronized
    fun load(context: Context, profileId: String): Bitmap? {
        if (memoryCache.containsKey(profileId)) return memoryCache[profileId]
        val bitmap = try {
            val f = file(context, profileId)
            if (f.isFile) BitmapFactory.decodeFile(f.absolutePath) else null
        } catch (_: Exception) {
            null
        }
        memoryCache[profileId] = bitmap
        return bitmap
    }

    /** Hapus cache ikon profil (dipakai saat profil dihapus / URL diganti). */
    @Synchronized
    fun delete(context: Context, profileId: String) {
        memoryCache.remove(profileId)
        try {
            file(context, profileId).delete()
        } catch (_: Exception) {
        }
    }

    /**
     * Salin cache ikon profil asal ke profil duplikat (URL sama persis,
     * jadi ikonnya memang untuk situs yang sama; tidak perlu unduh
     * ulang). @return true bila ada cache yang tersalin.
     */
    @Synchronized
    fun copy(context: Context, fromProfileId: String, toProfileId: String): Boolean {
        return try {
            val src = file(context, fromProfileId)
            if (!src.isFile) return false
            val dst = file(context, toProfileId)
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
            memoryCache.remove(toProfileId)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Ambil ikon situs [profile] di background; [onDone] dipanggil di
     * main thread dengan true bila ikon baru tersimpan. Tidak pernah
     * melempar exception ke pemanggil.
     */
    fun fetchAsync(
        context: Context,
        profile: Profile,
        onDone: (Boolean) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val ok = try {
                fetchBlocking(appContext, profile)
            } catch (_: Exception) {
                false
            }
            AppLog.log(
                appContext, AppLog.Category.PROFIL,
                "Ikon situs custom host ${AppLog.hostOnly(profile.url)} " +
                    if (ok) "berhasil dimuat" else "gagal dimuat (fallback ikon bahasa)",
            )
            mainHandler.post { onDone(ok) }
        }
    }

    private fun fetchBlocking(context: Context, profile: Profile): Boolean {
        val origin = originOf(profile.url) ?: return false
        val candidates = mutableListOf<Candidate>()
        val page = fetchBytes(origin, MAX_HTML_BYTES, relatedToHost = hostOf(origin))
        if (page != null) {
            val html = String(page.bytes, Charsets.UTF_8)
            candidates += parseHtmlIcons(html, page.finalUrl)
            // Manifest icons (biasanya paling besar & bersih).
            val manifestUrl = parseManifestUrl(html, page.finalUrl)
            if (manifestUrl != null) {
                val manifest = fetchBytes(
                    manifestUrl, MAX_MANIFEST_BYTES,
                    relatedToHost = hostOf(manifestUrl),
                )
                if (manifest != null) {
                    candidates += parseManifestIcons(
                        String(manifest.bytes, Charsets.UTF_8),
                        manifest.finalUrl,
                    )
                }
            }
        }
        // Fallback konvensional di origin yang sama.
        candidates += Candidate(resolve(origin, "/apple-touch-icon.png"), 180)
        candidates += Candidate(resolve(origin, "/favicon.ico"), 0)

        val ordered = candidates
            .filter { isHttpUrl(it.url) }
            .distinctBy { it.url }
            .sortedByDescending { score(it) }
            .take(MAX_CANDIDATES)
        for (candidate in ordered) {
            val bitmap = downloadIcon(candidate.url) ?: continue
            return store(context, profile.id, bitmap)
        }
        return false
    }

    /** Skor kandidat: utamakan >=64px, ideal sekitar 192px. */
    private fun score(candidate: Candidate): Int {
        val size = candidate.sizePx
        var score = when {
            size <= 0 -> 40
            size < 64 -> size
            size <= 512 -> 1000 - kotlin.math.abs(size - 192)
            else -> 100
        }
        val lower = candidate.url.lowercase()
        if (lower.endsWith(".svg")) score -= 500 // tidak bisa didecode
        if (lower.contains(".ico")) score -= 60
        return score
    }

    private data class Candidate(val url: String, val sizePx: Int)

    private data class Fetched(val bytes: ByteArray, val finalUrl: String)

    private fun parseHtmlIcons(html: String, baseUrl: String): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val linkRegex = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        for (match in linkRegex.findAll(html)) {
            val tag = match.value
            val rel = attr(tag, "rel")?.lowercase() ?: continue
            if (!rel.contains("icon")) continue
            val href = attr(tag, "href") ?: continue
            if (href.startsWith("data:", ignoreCase = true)) continue
            val size = parseSizes(attr(tag, "sizes"))
            out += Candidate(resolve(baseUrl, href), size)
        }
        return out
    }

    private fun parseManifestUrl(html: String, baseUrl: String): String? {
        val linkRegex = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        for (match in linkRegex.findAll(html)) {
            val tag = match.value
            val rel = attr(tag, "rel")?.lowercase() ?: continue
            if (rel.split(Regex("\\s+")).contains("manifest")) {
                val href = attr(tag, "href") ?: return null
                return resolve(baseUrl, href).takeIf { isHttpUrl(it) }
            }
        }
        return null
    }

    private fun parseManifestIcons(json: String, baseUrl: String): List<Candidate> {
        val out = mutableListOf<Candidate>()
        try {
            val icons = JSONObject(json).optJSONArray("icons") ?: return out
            for (i in 0 until icons.length()) {
                val icon = icons.optJSONObject(i) ?: continue
                val src = icon.optString("src")
                if (src.isBlank() || src.startsWith("data:", ignoreCase = true)) {
                    continue
                }
                // Ikon maskable punya padding aman besar; hindari bila
                // ada pilihan lain dengan menurunkan skor ukurannya.
                val purpose = icon.optString("purpose").lowercase()
                var size = parseSizes(icon.optString("sizes"))
                if (purpose.contains("maskable") && !purpose.contains("any")) {
                    size = (size / 2).coerceAtLeast(1)
                }
                out += Candidate(resolve(baseUrl, src), size)
            }
        } catch (_: Exception) {
            // Manifest rusak bukan kegagalan fatal.
        }
        return out
    }

    private fun attr(tag: String, name: String): String? {
        val regex = Regex(
            "\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))",
            RegexOption.IGNORE_CASE,
        )
        val match = regex.find(tag) ?: return null
        return match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
            ?.replace("&amp;", "&")
    }

    /** "192x192" / "any" / kosong -> sisi terbesar, 0 bila tak dikenal. */
    private fun parseSizes(sizes: String?): Int {
        if (sizes.isNullOrBlank()) return 0
        if (sizes.trim().equals("any", ignoreCase = true)) return 512
        return Regex("(\\d+)\\s*x\\s*(\\d+)").findAll(sizes)
            .map { maxOf(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            .maxOrNull() ?: 0
    }

    private fun downloadIcon(url: String): Bitmap? {
        val fetched = fetchBytes(url, MAX_ICON_BYTES, relatedToHost = null)
            ?: return null
        val bytes = extractIcoPng(fetched.bytes) ?: fetched.bytes
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth < 16 || bounds.outHeight < 16) return null
        if (bounds.outWidth > 2048 || bounds.outHeight > 2048) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return null
        return downscale(bitmap, STORE_PX)
    }

    /**
     * ICO modern membungkus PNG; ambil entri PNG terbesar. Entri BMP
     * lama tidak didukung (fallback kandidat lain / ikon bahasa).
     */
    private fun extractIcoPng(bytes: ByteArray): ByteArray? {
        if (bytes.size < 6) return null
        val reserved = bytes[0].toInt() or (bytes[1].toInt() shl 8)
        val type = bytes[2].toInt() or (bytes[3].toInt() shl 8)
        if (reserved != 0 || type != 1) return null
        val count = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
        var best: ByteArray? = null
        var bestSize = -1
        for (i in 0 until count) {
            val entry = 6 + i * 16
            if (entry + 16 > bytes.size) break
            val width = if (bytes[entry].toInt() == 0) 256 else bytes[entry].toInt() and 0xFF
            val dataSize = readIntLe(bytes, entry + 8)
            val offset = readIntLe(bytes, entry + 12)
            if (offset < 0 || dataSize <= 0 || offset + dataSize > bytes.size) {
                continue
            }
            val data = bytes.copyOfRange(offset, offset + dataSize)
            val isPng = data.size > 8 &&
                data[0] == 0x89.toByte() && data[1] == 'P'.code.toByte()
            if (isPng && width > bestSize) {
                best = data
                bestSize = width
            }
        }
        return best
    }

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun downscale(bitmap: Bitmap, maxPx: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxPx) return bitmap
        val ratio = maxPx.toFloat() / largest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    @Synchronized
    private fun store(context: Context, profileId: String, bitmap: Bitmap): Boolean {
        return try {
            val target = file(context, profileId)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            memoryCache[profileId] = bitmap
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * GET tanpa cookie, redirect manual maks [MAX_REDIRECTS]. Bila
     * [relatedToHost] diisi, redirect hanya ke host terkait host itu;
     * untuk ikon, href yang dinyatakan halaman sendiri boleh menunjuk
     * CDN situs itu, jadi redirect ikon dibatasi jumlah + skema saja.
     */
    private fun fetchBytes(
        startUrl: String,
        maxBytes: Int,
        relatedToHost: String?,
    ): Fetched? {
        var current = startUrl
        repeat(MAX_REDIRECTS + 1) {
            if (!isHttpUrl(current)) return null
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(current).openConnection() as HttpURLConnection)
                    .apply {
                        connectTimeout = TIMEOUT_MS
                        readTimeout = TIMEOUT_MS
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", USER_AGENT)
                        setRequestProperty("Accept", "text/html,application/json,image/*")
                        // Sengaja TIDAK ada Cookie/Authorization apa pun.
                    }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: return null
                    val next = resolve(current, location)
                    if (!isHttpUrl(next)) return null
                    if (relatedToHost != null &&
                        !isRelatedHost(relatedToHost, hostOf(next))
                    ) {
                        return null
                    }
                    current = next
                    return@repeat
                }
                if (code !in 200..299) return null
                val bytes = readCapped(connection.inputStream, maxBytes)
                    ?: return null
                return Fetched(bytes, current)
            } catch (_: Exception) {
                return null
            } finally {
                connection?.disconnect()
            }
        }
        return null
    }

    private fun readCapped(input: InputStream, maxBytes: Int): ByteArray? {
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    /** Origin (scheme://host[:port]/) URL user; query/path dibuang. */
    private fun originOf(url: String): String? {
        return try {
            val uri = URI(url.trim())
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host ?: return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            "$scheme://$host$port/"
        } catch (_: Exception) {
            null
        }
    }

    private fun resolve(base: String, ref: String): String {
        return try {
            URI(base).resolve(ref.trim()).toString()
        } catch (_: Exception) {
            ref.trim()
        }
    }

    private fun isHttpUrl(url: String): Boolean {
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase()
            (scheme == "http" || scheme == "https") &&
                !uri.host.isNullOrBlank() && uri.userInfo == null
        } catch (_: Exception) {
            false
        }
    }

    private fun hostOf(url: String): String? = try {
        URI(url).host?.lowercase()
    } catch (_: Exception) {
        null
    }

    private fun isRelatedHost(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val left = a.removePrefix("www.")
        val right = b.removePrefix("www.")
        return left == right ||
            left.endsWith(".$right") || right.endsWith(".$left")
    }
}

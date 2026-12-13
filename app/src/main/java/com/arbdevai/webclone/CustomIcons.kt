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
import java.net.InetAddress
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
 * (host sama / subdomain / induknya) — termasuk kandidat ikon dan
 * manifest, jadi fetch hanya ke domain user sendiri, bukan CDN/host
 * asing yang dinyatakan halaman. Host privat/LAN/localhost/
 * link-local/loopback ditolak di setiap hop redirect, termasuk
 * hasil resolusi DNS host itu (audit v0.5.3 S1); penurunan HTTPS ke
 * HTTP ditolak. Situs custom LAN tetap bisa dibuat/dibuka di
 * profil, hanya ikonnya gagal aman ke fallback ikon bahasa.
 * HTML maks 512KB, manifest maks 256KB, file ikon maks 512KB,
 * timeout connect/read 5 detik, ikon disimpan maks 192px. Gagal
 * ambil ikon tidak menggagalkan profil. Log Debug hanya host,
 * tanpa query.
 *
 * Sisa risiko yang diketahui: pemeriksaan DNS dilakukan sebelum
 * connect, HttpURLConnection me-resolve ulang saat connect, jadi
 * DNS rebinding yang berubah di antara dua resolusi (TOCTOU) tidak
 * tertutup penuh tanpa pinning IP + verifikasi TLS manual.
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
        val originHost = hostOf(origin)
        if (originHost == null || !isPublicHost(originHost)) {
            // Situs LAN/localhost tetap bisa dibuka di profil, tapi
            // ikonnya tidak diambil (anti SSRF ke jaringan lokal).
            AppLog.log(
                context, AppLog.Category.PROFIL,
                "Ikon situs custom ditolak: host " +
                    "${AppLog.hostOnly(profile.url)} bukan host publik " +
                    "(privat/LAN/localhost), fallback ikon bahasa",
            )
            return false
        }
        val requireHttps = origin.startsWith("https://")
        val candidates = mutableListOf<Candidate>()
        val page = fetchBytes(
            origin, MAX_HTML_BYTES,
            relatedToHost = originHost, requireHttps = requireHttps,
        )
        if (page != null) {
            val html = String(page.bytes, Charsets.UTF_8)
            candidates += parseHtmlIcons(html, page.finalUrl)
            // Manifest icons (biasanya paling besar & bersih).
            val manifestUrl = parseManifestUrl(html, page.finalUrl)
            if (manifestUrl != null) {
                val manifest = fetchBytes(
                    manifestUrl, MAX_MANIFEST_BYTES,
                    relatedToHost = originHost,
                    requireHttps = requireHttps,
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
            val bitmap = downloadIcon(
                candidate.url, originHost, requireHttps,
            ) ?: continue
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

    private fun downloadIcon(
        url: String,
        relatedToHost: String?,
        requireHttps: Boolean,
    ): Bitmap? {
        val fetched = fetchBytes(
            url, MAX_ICON_BYTES,
            relatedToHost = relatedToHost, requireHttps = requireHttps,
        ) ?: return null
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
     * GET tanpa cookie, redirect manual maks [MAX_REDIRECTS].
     * Setiap hop (URL awal + semua redirect) wajib: http/https tanpa
     * userinfo, host terkait [relatedToHost] (domain user sendiri),
     * host publik (bukan privat/LAN/localhost/link-local/loopback,
     * termasuk hasil DNS), dan tidak turun dari HTTPS ke HTTP bila
     * [requireHttps]. Satu hop melanggar = seluruh fetch gagal aman.
     */
    private fun fetchBytes(
        startUrl: String,
        maxBytes: Int,
        relatedToHost: String?,
        requireHttps: Boolean,
    ): Fetched? {
        var current = startUrl
        repeat(MAX_REDIRECTS + 1) {
            if (!isHttpUrl(current)) return null
            if (requireHttps && !current.startsWith("https://")) {
                return null // penurunan HTTPS -> HTTP ditolak
            }
            val hopHost = hostOf(current) ?: return null
            if (relatedToHost != null &&
                !isRelatedHost(relatedToHost, hopHost)
            ) {
                return null
            }
            if (!isPublicHost(hopHost)) return null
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

    /**
     * Host boleh di-fetch untuk ikon hanya bila publik: bukan
     * localhost/nama LAN, bukan IP privat/loopback/link-local/
     * CGNAT/multicast/reserved, dan SEMUA hasil resolusi DNS-nya
     * publik. Gagal resolve = ditolak (gagal aman).
     */
    private fun isPublicHost(host: String): Boolean {
        val lower = host.lowercase().trim().trimEnd('.')
        if (lower.isEmpty()) return false
        if (lower == "localhost" || lower.endsWith(".localhost") ||
            lower.endsWith(".local") || lower.endsWith(".internal") ||
            lower.endsWith(".lan") || lower.endsWith(".home.arpa") ||
            lower.endsWith(".intranet") || lower.endsWith(".corp") ||
            lower.endsWith(".home")
        ) {
            return false
        }
        // Literal IP (termasuk bentuk aneh yang dipahami resolver,
        // mis. desimal tunggal) diperiksa tanpa DNS publik.
        parseIpLiteral(lower)?.let { return isPublicAddress(it) }
        val addresses = try {
            InetAddress.getAllByName(lower)
        } catch (_: Exception) {
            return false
        }
        if (addresses.isEmpty()) return false
        return addresses.all { isPublicAddress(it.address) }
    }

    /** Byte alamat IP literal, atau null bila host adalah nama DNS. */
    private fun parseIpLiteral(host: String): ByteArray? {
        // IPv6 literal (URI.host tanpa kurung siku).
        if (host.contains(':')) {
            return try {
                InetAddress.getByName(host).address
            } catch (_: Exception) {
                byteArrayOf(0) // literal rusak: perlakukan non-publik
            }
        }
        // IPv4 dotted desimal.
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { part ->
                part.isNotEmpty() && part.all { it.isDigit() }
            }
        ) {
            val bytes = ByteArray(4)
            for ((index, part) in parts.withIndex()) {
                val value = part.toIntOrNull() ?: return byteArrayOf(0)
                if (value !in 0..255) return byteArrayOf(0)
                bytes[index] = value.toByte()
            }
            return bytes
        }
        // Bentuk numerik lain (desimal tunggal, hex, oktal) yang
        // dipahami resolver sebagai IP: serahkan ke InetAddress,
        // jangan perlakukan sebagai nama DNS publik.
        val numericish = host.all { it.isDigit() } ||
            host.startsWith("0x") ||
            (parts.size in 1..3 && parts.all { part ->
                part.isNotEmpty() && part.all { it.isDigit() }
            })
        if (numericish) {
            return try {
                InetAddress.getByName(host).address
            } catch (_: Exception) {
                byteArrayOf(0)
            }
        }
        return null
    }

    private fun isPublicAddress(bytes: ByteArray): Boolean {
        return when (bytes.size) {
            4 -> isPublicIpv4(bytes)
            16 -> isPublicIpv6(bytes)
            else -> false
        }
    }

    private fun isPublicIpv4(b: ByteArray): Boolean {
        val a = b[0].toInt() and 0xFF
        val c = b[1].toInt() and 0xFF
        return when {
            a == 0 -> false // 0.0.0.0/8 "this host"
            a == 10 -> false // privat
            a == 100 && c in 64..127 -> false // CGNAT 100.64/10
            a == 127 -> false // loopback
            a == 169 && c == 254 -> false // link-local
            a == 172 && c in 16..31 -> false // privat
            a == 192 && c == 0 -> false // blok khusus 192.0.0.0/16
            a == 192 && c == 88 -> false // 6to4 relay anycast lama
            a == 192 && c == 168 -> false // privat LAN
            a == 198 && c in 18..19 -> false // benchmark 198.18/15
            a == 198 && c == 51 -> false // blok dokumentasi 198.51.0.0/16
            a == 203 && c == 0 -> false // blok dokumentasi 203.0.0.0/16
            a >= 224 -> false // multicast + reserved + broadcast
            else -> true
        }
    }

    private fun isPublicIpv6(b: ByteArray): Boolean {
        val first = b[0].toInt() and 0xFF
        val second = b[1].toInt() and 0xFF
        // :: (unspecified) dan ::1 (loopback)
        if (b.all { it.toInt() == 0 }) return false
        if (b.dropLast(1).all { it.toInt() == 0 } &&
            b[15].toInt() == 1
        ) {
            return false
        }
        // IPv4-mapped ::ffff:a.b.c.d: nilai alamat IPv4-nya.
        if (b.take(10).all { it.toInt() == 0 } &&
            (b[10].toInt() and 0xFF) == 0xFF &&
            (b[11].toInt() and 0xFF) == 0xFF
        ) {
            return isPublicIpv4(b.copyOfRange(12, 16))
        }
        return when {
            first == 0xFE && (second and 0xC0) == 0x80 -> false // fe80::/10 link-local
            (first and 0xFE) == 0xFC -> false // fc00::/7 unique-local
            first == 0xFF -> false // multicast
            first == 0x20 && second == 0x01 &&
                (b[2].toInt() and 0xFF) == 0x0D &&
                (b[3].toInt() and 0xFF) == 0xB8 -> false // dokumentasi
            first == 0x01 && second == 0x00 -> false // 100::/64 discard
            else -> true
        }
    }

    private fun isRelatedHost(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val left = a.removePrefix("www.")
        val right = b.removePrefix("www.")
        return left == right ||
            left.endsWith(".$right") || right.endsWith(".$left")
    }
}

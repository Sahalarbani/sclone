package com.arbdevai.webclone

import java.net.URI

/**
 * Logika murni tanpa Android (audit v0.5.3 S9/S14/S18): folder
 * layanan, validasi/normalisasi URL profil, versi update, host
 * privat ikon custom, nama berkas aman, dan redaksi teks sensitif.
 * Dipisah dari Activity supaya bisa di-unit-test di JVM
 * (app/src/test) dan jalan di CI tanpa emulator.
 */

/** Satu folder layanan di home: layanan bawaan atau satu domain custom. */
data class ServiceFolder(
    val key: String,
    val category: ServiceCategory,
    val service: Service?,
    val displayName: String,
    val domain: String,
    /** Akun terurut lastOpenedAt terbaru -> nama -> slot. */
    val accounts: List<Profile>,
)

object PureLogic {

    // ---------------------------------------------------------------
    // Folder layanan (home 0.5.2)
    // ---------------------------------------------------------------

    /** Urutan akun di folder/hasil pencarian: terbaru, nama, slot. */
    fun sortedAccounts(accounts: List<Profile>): List<Profile> =
        accounts.sortedWith(
            compareByDescending<Profile> { it.lastOpenedAt }
                .thenBy { it.name.lowercase() }
                .thenBy { it.slot },
        )

    fun folderKeyOf(profile: Profile): String {
        val builtin = Services.byKey(profile.serviceKey)
            ?.takeIf { it.key != Services.CUSTOM_KEY }
        return if (builtin != null) {
            "svc:${builtin.key}"
        } else {
            "custom:${hostOf(profile.url)}"
        }
    }

    fun folderDisplayNameOf(profile: Profile): String {
        val builtin = Services.byKey(profile.serviceKey)
            ?.takeIf { it.key != Services.CUSTOM_KEY }
        return builtin?.name ?: customDisplayName(hostOf(profile.url))
    }

    /**
     * Kelompokkan profil jadi folder: layanan bawaan per serviceKey,
     * situs custom (dan serviceKey tak dikenal) per host/domain
     * supaya custom berbeda tidak tercampur. www. dan tanpa www.
     * dianggap domain yang sama. [customLabel] label kategori custom
     * untuk folder tanpa host yang terbaca.
     */
    fun foldersOf(all: List<Profile>, customLabel: String): List<ServiceFolder> =
        all.groupBy { folderKeyOf(it) }.map { (key, accounts) ->
            val first = accounts.first()
            val builtin = Services.byKey(first.serviceKey)
                ?.takeIf { it.key != Services.CUSTOM_KEY }
            val host = hostOf(first.url)
            ServiceFolder(
                key = key,
                category = builtin?.category ?: ServiceCategory.CUSTOM,
                service = builtin ?: Services.CUSTOM,
                displayName = builtin?.name ?: customDisplayName(host),
                domain = builtin?.let { domainOf(it.url) }
                    ?: host.ifBlank { customLabel },
                accounts = sortedAccounts(accounts),
            )
        }

    /** Host huruf kecil tanpa www., atau "" bila tidak terbaca. */
    fun hostOf(url: String): String {
        val trimmed = url.trim()
        try {
            URI(trimmed).host?.let {
                return it.lowercase().removePrefix("www.")
            }
        } catch (_: Exception) {
            // Jatuh ke parse manual di bawah.
        }
        // Parse manual: URI.host null untuk host tak baku (mis.
        // mengandung underscore); ambil otoritas apa adanya.
        val afterScheme = trimmed.substringAfter("://", trimmed)
        val authority = afterScheme
            .substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@')
        val host = if (authority.startsWith("[")) {
            authority.substringBefore(']').removePrefix("[")
        } else {
            authority.substringBefore(':')
        }
        return host.lowercase().removePrefix("www.")
    }

    /** Host untuk tampilan; URL utuh bila host tidak terbaca. */
    fun domainOf(url: String): String = hostOf(url).ifBlank { url }

    /**
     * Nama folder custom dari domain: label utama domain, mis.
     * "mail.example.co.id" -> "Example", "my-site.com" -> "My Site".
     * Domain persisnya tetap tampil sebagai subjudul kartu/header.
     */
    fun customDisplayName(host: String): String {
        if (host.isBlank()) return Services.CUSTOM.name
        val labels = host.split('.').filter { it.isNotBlank() }
        if (labels.isEmpty()) return Services.CUSTOM.name
        val secondLevel = setOf("co", "com", "net", "org", "ac", "go", "sch", "or")
        val main = when {
            labels.size >= 3 &&
                labels[labels.size - 1].length == 2 &&
                labels[labels.size - 2] in secondLevel ->
                labels[labels.size - 3]
            labels.size >= 2 -> labels[labels.size - 2]
            else -> labels[0]
        }
        return main.replace('-', ' ').replace('_', ' ')
            .split(' ').filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { it.uppercase() }
            }
            .ifBlank { Services.CUSTOM.name }
    }

    // ---------------------------------------------------------------
    // Validasi buat/edit profil (audit S14)
    // ---------------------------------------------------------------

    const val MAX_PROFILE_NAME = 60

    /** Tambahkan https:// bila skema belum ditulis user. */
    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "https://"
        val lower = trimmed.lowercase()
        return if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    sealed class ProfileInput {
        data class Valid(val name: String, val url: String) : ProfileInput()
        data class Invalid(val message: String) : ProfileInput()
    }

    /**
     * Validasi nama + URL sebelum dialog ditutup/disimpan. URL hanya
     * http/https dengan host yang masuk akal (domain, IP, atau nama
     * host LAN satu label); skema lain, spasi, kredensial tertanam
     * (userinfo), dan port rusak ditolak dengan pesan jelas.
     */
    fun validateProfileInput(rawName: String, rawUrl: String): ProfileInput {
        val name = rawName.trim()
        if (name.isEmpty()) {
            return ProfileInput.Invalid("Nama profil tidak boleh kosong.")
        }
        if (name.length > MAX_PROFILE_NAME) {
            return ProfileInput.Invalid(
                "Nama profil terlalu panjang (maks $MAX_PROFILE_NAME karakter)."
            )
        }
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            return ProfileInput.Invalid("URL tidak boleh kosong.")
        }
        if (trimmedUrl.any { it.isWhitespace() }) {
            return ProfileInput.Invalid("URL tidak boleh mengandung spasi.")
        }
        val schemeMatch = Regex("^([A-Za-z][A-Za-z0-9+.-]*):(.*)$")
            .matchEntire(trimmedUrl)
        // "host:port" bukan skema: awalan mengandung titik (domain)
        // atau sisa sesudah titik dua diawali angka (port). Sisanya
        // (javascript:, data:, file:, ftp://) adalah skema.
        val afterColon = schemeMatch?.groupValues?.get(2) ?: ""
        val hasScheme = schemeMatch != null &&
            !trimmedUrl.substringBefore(':').contains('.') &&
            afterColon.firstOrNull()?.isDigit() != true
        if (hasScheme) {
            val scheme = schemeMatch!!.groupValues[1].lowercase()
            if (scheme != "http" && scheme != "https") {
                return ProfileInput.Invalid(
                    "URL harus diawali http:// atau https:// " +
                        "(skema \"$scheme\" tidak didukung)."
                )
            }
        }
        val url = normalizeUrl(trimmedUrl)
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return ProfileInput.Invalid("URL tidak valid, periksa lagi tulisannya.")
        }
        if (uri.userInfo != null) {
            return ProfileInput.Invalid(
                "URL tidak boleh mengandung nama pengguna/kata sandi. " +
                    "Hapus bagian sebelum tanda @."
            )
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return ProfileInput.Invalid("Port pada URL tidak valid (1-65535).")
        }
        val host = hostOf(url)
        if (host.isBlank() || !isPlausibleHost(host)) {
            return ProfileInput.Invalid(
                "Alamat situs tidak terbaca. Contoh yang benar: " +
                    "https://chatgpt.com atau http://192.168.1.1"
            )
        }
        return ProfileInput.Valid(name, url)
    }

    /** Domain/IP/nama LAN yang masuk akal; menolak sisa ketikan acak. */
    fun isPlausibleHost(host: String): Boolean {
        if (host.length > 253) return false
        if (host.contains(':')) {
            // Literal IPv6 (tanpa kurung siku di sini).
            return host.all { it.isLetterOrDigit() || it == ':' || it == '.' }
        }
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 }) return false
        val labelOk = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?$")
        if (!labels.all { labelOk.matches(it) }) return false
        // IPv4 harus empat oktet 0-255; angka acak bertitik ditolak.
        if (labels.all { label -> label.all { it.isDigit() } }) {
            return labels.size == 4 &&
                labels.all { (it.toIntOrNull() ?: 256) in 0..255 }
        }
        // TLD tidak boleh satu huruf (sisa ketikan "https://a.b").
        if (labels.size >= 2 && labels.last().length < 2) return false
        return true
    }

    /**
     * URL aman untuk pemulihan sesudah proses mati (kontinuitas
     * verifikasi): hanya skema+host+path, query/fragment SELALU
     * dibuang, dan path yang segmennya mirip token (panjang/acak)
     * dipotong jadi origin saja. Metadata aplikasi sendiri tidak
     * pernah menyimpan token/query; state navigasi lengkap hanya
     * dipegang state Gecko (savedInstanceState) itu sendiri.
     * Return null untuk skema selain http/https.
     */
    fun safeResumeUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val origin = "$scheme://$host$port"
        val path = uri.path ?: return "$origin/"
        if (path.isBlank() || path == "/") return "$origin/"
        val segments = path.split('/').filter { it.isNotEmpty() }
        val tokenLike = segments.any { segment ->
            segment.length > 40 ||
                (segment.length >= 24 &&
                    segment.all { ch -> ch.isLetterOrDigit() || ch in "-_" } &&
                    segment.any { ch -> ch.isDigit() } &&
                    segment.any { ch -> ch.isLetter() })
        }
        return if (tokenLike) "$origin/" else origin + path
    }

    // ---------------------------------------------------------------
    // Versi update
    // ---------------------------------------------------------------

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

    /** Banding numerik semver: >0 bila a lebih baru dari b. */
    fun compareVersions(a: String, b: String): Int {
        val pa = parseVersion(a) ?: return -1
        val pb = parseVersion(b) ?: return 1
        for (i in 0 until 3) {
            if (pa[i] != pb[i]) return pa[i] - pb[i]
        }
        return 0
    }

    // ---------------------------------------------------------------
    // Host privat (ikon custom anti-SSRF, audit S1)
    // ---------------------------------------------------------------

    fun isPublicAddress(bytes: ByteArray): Boolean {
        return when (bytes.size) {
            4 -> isPublicIpv4(bytes)
            16 -> isPublicIpv6(bytes)
            else -> false
        }
    }

    fun isPublicIpv4(b: ByteArray): Boolean {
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

    fun isPublicIpv6(b: ByteArray): Boolean {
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

    fun isRelatedHost(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val left = a.removePrefix("www.")
        val right = b.removePrefix("www.")
        return left == right ||
            left.endsWith(".$right") || right.endsWith(".$left")
    }

    // ---------------------------------------------------------------
    // Lifecycle GeckoSession (crash 2026-12-14 02:07/02:35)
    // ---------------------------------------------------------------

    /**
     * Sesi yang diserahkan ke Gecko (hasil onNewSession) atau yang
     * akan di-open aplikasi HARUS instance baru yang belum terbuka.
     * Gecko membuka sesi popup sendiri dan melempar AssertionError
     * "Must use an unopened GeckoSession instance" bila sesi sudah
     * terbuka; exception itu membunuh proses lewat GeckoResult.
     * Sesi yang sudah pernah dibuka/ditutup tidak boleh dipakai
     * ulang: selalu buat instance baru per pembukaan.
     */
    fun canHandToGecko(isOpen: Boolean): Boolean = !isOpen

    /** Keadaan lifecycle sesi untuk guard transisi. */
    enum class SessionState { NEW, OPEN, CLOSED }

    /**
     * Transisi sah: NEW -> OPEN (open sekali), NEW/OPEN -> CLOSED.
     * OPEN -> OPEN dan CLOSED -> apa pun (pakai ulang sesudah
     * ditutup) tidak sah.
     */
    fun canTransition(from: SessionState, to: SessionState): Boolean =
        when (from) {
            SessionState.NEW ->
                to == SessionState.OPEN || to == SessionState.CLOSED
            SessionState.OPEN -> to == SessionState.CLOSED
            SessionState.CLOSED -> false
        }

    // ---------------------------------------------------------------
    // Nama berkas aman (download/upload, audit S7)
    // ---------------------------------------------------------------

    /**
     * Nama berkas aman dari nama tak tepercaya (Content-Disposition,
     * display name upload): buang path, karakter aneh, titik awal
     * (berkas tersembunyi), batasi panjang sambil menjaga ekstensi.
     */
    fun sanitizeFileName(raw: String?, fallback: String): String {
        val base = (raw ?: "")
            .substringAfterLast('/').substringAfterLast('\\')
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_', ' ')
        if (base.isBlank()) return fallback
        val maxLen = 120
        if (base.length <= maxLen) return base
        val dot = base.lastIndexOf('.')
        val ext = if (dot > 0 && base.length - dot <= 16) {
            base.substring(dot)
        } else {
            ""
        }
        return base.take(maxLen - ext.length).trim('.', '_') + ext
    }

    // ---------------------------------------------------------------
    // Redaksi teks sensitif (crash log, audit S8)
    // ---------------------------------------------------------------

    /**
     * Bersihkan teks bebas (pesan exception) sebelum masuk log:
     * URL dipotong jadi skema+host, rangkaian token panjang
     * disamarkan. Bukan jaminan mutlak, tapi query/token tidak
     * boleh ikut tercatat apa adanya.
     */
    fun redactSensitive(text: String): String {
        var out = Regex("""https?://[^\s"'<>]+""").replace(text) { match ->
            val host = hostOf(match.value)
            val scheme = match.value.substringBefore("://")
            if (host.isBlank()) "[url]" else "$scheme://$host/[…]"
        }
        // Token panjang (base64/hex/JWT-ish) disamarkan.
        out = Regex("""[A-Za-z0-9_\-]{32,}""").replace(out, "[token]")
        return out
    }

    /** Ringkasan stack trace satu baris, terpotong aman untuk log. */
    fun stackSummary(error: Throwable, maxFrames: Int = 12): String {
        val frames = error.stackTrace.take(maxFrames).joinToString(" <- ") {
            "${it.className.substringAfterLast('.')}.${it.methodName}" +
                if (it.lineNumber > 0) ":${it.lineNumber}" else ""
        }
        val cause = error.cause?.let {
            " penyebab: ${it.javaClass.simpleName}"
        } ?: ""
        return redactSensitive(frames + cause)
    }
}

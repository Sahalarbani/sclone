package com.arbdevai.webclone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test logika murni (audit v0.5.3 S9), jalan di CI tanpa emulator. */
class PureLogicTest {

    private fun profile(
        name: String,
        serviceKey: String,
        url: String,
        slot: Int,
        lastOpenedAt: Long = 0L,
    ) = Profile(
        id = "id-$slot",
        name = name,
        serviceKey = serviceKey,
        url = url,
        slot = slot,
        lastOpenedAt = lastOpenedAt,
    )

    // --- Folder grouping ---

    @Test
    fun foldersGroupBuiltinByServiceAndCustomByDomain() {
        val folders = PureLogic.foldersOf(
            listOf(
                profile("A", "chatgpt", "https://chatgpt.com", 1),
                profile("B", "chatgpt", "https://chatgpt.com", 2),
                profile("C", "custom", "https://mail.example.co.id", 3),
                profile("D", "custom", "https://www.example.co.id", 4),
                profile("E", "custom", "https://lain.com", 5),
            ),
            customLabel = "Custom",
        )
        assertEquals(4, folders.size)
        val chatgpt = folders.first { it.key == "svc:chatgpt" }
        assertEquals(2, chatgpt.accounts.size)
        assertEquals(ServiceCategory.AI, chatgpt.category)
        val example = folders.first { it.key == "custom:mail.example.co.id" }
        assertEquals(1, example.accounts.size)
        assertEquals("Example", example.displayName)
        val www = folders.first { it.key == "custom:example.co.id" }
        assertEquals("Example", www.displayName)
        val lain = folders.first { it.key == "custom:lain.com" }
        assertEquals(1, lain.accounts.size)
    }

    @Test
    fun sortedAccountsNewestFirstThenNameThenSlot() {
        val sorted = PureLogic.sortedAccounts(
            listOf(
                profile("b", "chatgpt", "https://chatgpt.com", 2, 100),
                profile("a", "chatgpt", "https://chatgpt.com", 3, 100),
                profile("c", "chatgpt", "https://chatgpt.com", 1, 200),
            ),
        )
        assertEquals(listOf("c", "a", "b"), sorted.map { it.name })
    }

    @Test
    fun hostOfStripsWwwAndPort() {
        assertEquals("chatgpt.com", PureLogic.hostOf("https://www.chatgpt.com/x?y=1"))
        assertEquals("192.168.1.1", PureLogic.hostOf("http://192.168.1.1:8080/"))
        assertEquals("", PureLogic.hostOf("https://"))
        assertEquals("Example", PureLogic.customDisplayName("mail.example.co.id"))
        assertEquals("My Site", PureLogic.customDisplayName("my-site.com"))
    }

    // --- Validasi profil ---

    @Test
    fun validInputsAccepted() {
        val ok = PureLogic.validateProfileInput("Akun 1", "chatgpt.com")
        assertTrue(ok is PureLogic.ProfileInput.Valid)
        assertEquals(
            "https://chatgpt.com",
            (ok as PureLogic.ProfileInput.Valid).url,
        )
        assertTrue(
            PureLogic.validateProfileInput("Router", "http://192.168.1.1")
                is PureLogic.ProfileInput.Valid
        )
        assertTrue(
            PureLogic.validateProfileInput("Lokal", "localhost:8080")
                is PureLogic.ProfileInput.Valid
        )
    }

    @Test
    fun invalidInputsRejected() {
        fun invalid(name: String, url: String) =
            PureLogic.validateProfileInput(name, url) is
                PureLogic.ProfileInput.Invalid
        assertTrue(invalid("", "https://chatgpt.com"))
        assertTrue(invalid("x".repeat(61), "https://chatgpt.com"))
        assertTrue(invalid("A", ""))
        assertTrue(invalid("A", "https://"))
        assertTrue(invalid("A", "javascript:alert(1)"))
        assertTrue(invalid("A", "file:///etc/passwd"))
        assertTrue(invalid("A", "ftp://example.com"))
        assertTrue(invalid("A", "https://exa mple.com"))
        assertTrue(invalid("A", "https://user:pass@example.com"))
        assertTrue(invalid("A", "https://999.999.999.999"))
        assertTrue(invalid("A", "https://example.com:99999"))
    }

    @Test
    fun normalizeUrlAddsHttps() {
        assertEquals("https://example.com", PureLogic.normalizeUrl("example.com"))
        assertEquals(
            "http://192.168.1.1",
            PureLogic.normalizeUrl("http://192.168.1.1"),
        )
    }

    // --- Pemulihan verifikasi sesudah proses mati ---

    @Test
    fun safeResumeUrlDropsQueryAndTokenPath() {
        assertEquals(
            "https://accounts.google.com/signin/challenge",
            PureLogic.safeResumeUrl(
                "https://accounts.google.com/signin/challenge" +
                    "?token=rahasia&next=/home#frag"
            ),
        )
        assertEquals(
            "https://example.com/",
            PureLogic.safeResumeUrl(
                "https://example.com/magic/" +
                    "abcdefghijklmnopqrstuvwxyz0123456789ABCD"
            ),
        )
        assertNull(PureLogic.safeResumeUrl("about:blank"))
        assertNull(PureLogic.safeResumeUrl(null))
    }

    // --- Versi update ---

    @Test
    fun versionCompareNumeric() {
        assertTrue(PureLogic.compareVersions("0.5.5", "0.5.4") > 0)
        assertTrue(PureLogic.compareVersions("0.5.4", "0.5.5") < 0)
        assertEquals(0, PureLogic.compareVersions("v0.5.5-gecko", "0.5.5"))
        assertTrue(PureLogic.compareVersions("0.10.0", "0.9.9") > 0)
        assertNull(PureLogic.parseVersion("bukan-versi"))
        assertNull(PureLogic.parseVersion(null))
    }

    // --- Host privat ---

    @Test
    fun privateIpv4RejectedPublicAccepted() {
        fun ip(a: Int, b: Int, c: Int, d: Int) =
            byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte())
        assertFalse(PureLogic.isPublicIpv4(ip(192, 168, 1, 1)))
        assertFalse(PureLogic.isPublicIpv4(ip(10, 0, 0, 1)))
        assertFalse(PureLogic.isPublicIpv4(ip(127, 0, 0, 1)))
        assertFalse(PureLogic.isPublicIpv4(ip(172, 16, 0, 1)))
        assertFalse(PureLogic.isPublicIpv4(ip(169, 254, 1, 1)))
        assertFalse(PureLogic.isPublicIpv4(ip(100, 64, 0, 1)))
        assertTrue(PureLogic.isPublicIpv4(ip(8, 8, 8, 8)))
        assertTrue(PureLogic.isPublicIpv4(ip(1, 1, 1, 1)))
    }

    @Test
    fun privateIpv6Rejected() {
        val loopback = ByteArray(16).also { it[15] = 1 }
        assertFalse(PureLogic.isPublicIpv6(loopback))
        val linkLocal = ByteArray(16).also {
            it[0] = 0xFE.toByte(); it[1] = 0x80.toByte()
        }
        assertFalse(PureLogic.isPublicIpv6(linkLocal))
        val mappedPrivate = ByteArray(16).also {
            it[10] = 0xFF.toByte(); it[11] = 0xFF.toByte()
            it[12] = 192.toByte(); it[13] = 168.toByte()
            it[14] = 1; it[15] = 1
        }
        assertFalse(PureLogic.isPublicIpv6(mappedPrivate))
    }

    @Test
    fun relatedHost() {
        assertTrue(PureLogic.isRelatedHost("www.example.com", "example.com"))
        assertTrue(PureLogic.isRelatedHost("cdn.example.com", "example.com"))
        assertFalse(PureLogic.isRelatedHost("example.com", "lain.com"))
        assertFalse(PureLogic.isRelatedHost(null, "example.com"))
    }

    // --- Lifecycle sesi (regresi crash popup 2026-12-14) ---

    @Test
    fun sessionHandedToGeckoMustBeUnopened() {
        // Popup lama dibuka manual sebelum dikembalikan ke Gecko
        // -> AssertionError membunuh proses. Guard menolaknya.
        assertTrue(PureLogic.canHandToGecko(isOpen = false))
        assertFalse(PureLogic.canHandToGecko(isOpen = true))
    }

    @Test
    fun sessionLifecycleTransitions() {
        val new = PureLogic.SessionState.NEW
        val open = PureLogic.SessionState.OPEN
        val closed = PureLogic.SessionState.CLOSED
        assertTrue(PureLogic.canTransition(new, open))
        assertTrue(PureLogic.canTransition(new, closed))
        assertTrue(PureLogic.canTransition(open, closed))
        assertFalse(PureLogic.canTransition(open, open))
        assertFalse(PureLogic.canTransition(closed, open))
        assertFalse(PureLogic.canTransition(closed, closed))
    }

    // --- Nama berkas + redaksi ---

    @Test
    fun sanitizeFileNameStripsPathAndDanger() {
        assertEquals(
            "passwd",
            PureLogic.sanitizeFileName("../../etc/passwd", "fallback"),
        )
        assertEquals(
            "laporan_akhir.pdf",
            PureLogic.sanitizeFileName("laporan akhir.pdf", "fallback"),
        )
        assertEquals(
            "fallback",
            PureLogic.sanitizeFileName("...", "fallback"),
        )
        val long = PureLogic.sanitizeFileName("a".repeat(200) + ".pdf", "f")
        assertTrue(long.length <= 120)
        assertTrue(long.endsWith(".pdf"))
    }

    @Test
    fun redactSensitiveHidesQueryAndTokens() {
        val out = PureLogic.redactSensitive(
            "gagal https://example.com/path?token=rahasia123 " +
                "Bearer abcdefghijklmnopqrstuvwxyz0123456789"
        )
        assertFalse(out.contains("rahasia123"))
        assertFalse(out.contains("abcdefghijklmnopqrstuvwxyz0123456789"))
        assertTrue(out.contains("example.com"))
    }
}

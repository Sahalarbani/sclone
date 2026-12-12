package com.arbdevai.webclone

/**
 * Daftar layanan v1. Disusun dari layanan yang didukung aplikasi web-clone
 * yang dibedah sebelumnya — hanya nama + URL-nya, tanpa kode/asset dari
 * aplikasi itu. Ikon di UI berupa tile huruf + warna, bukan logo layanan.
 */
data class Service(
    val key: String,
    val name: String,
    val url: String,
    /** Warna tile huruf, format #RRGGBB. */
    val colorHex: String,
    val letter: String,
)

object Services {
    const val CUSTOM_KEY = "custom"

    val AI = listOf(
        Service("chatgpt", "ChatGPT", "https://chatgpt.com", "#10A37F", "C"),
        Service("claude", "Claude", "https://claude.ai", "#D97757", "C"),
        Service("gemini", "Gemini", "https://gemini.google.com", "#4285F4", "G"),
        Service("muse", "Muse AI", "https://muse.ai", "#7C3AED", "M"),
        Service("flow", "Flow", "https://flow.google", "#0F9D58", "F"),
        Service("elevenlabs", "ElevenLabs", "https://elevenlabs.io", "#1F2937", "E"),
        Service("suno", "Suno", "https://suno.com", "#F59E0B", "S"),
        Service("manus", "Manus", "https://cue.im", "#0EA5E9", "M"),
        Service("dola", "Dola", "https://www.dola.com/", "#EC4899", "D"),
    )

    val SOCIAL = listOf(
        Service("instagram", "Instagram", "https://www.instagram.com", "#E1306C", "I"),
        Service("facebook", "Facebook", "https://www.facebook.com", "#1877F2", "F"),
        Service("tiktok", "TikTok", "https://www.tiktok.com", "#111111", "T"),
        Service("youtube", "YouTube", "https://www.youtube.com", "#FF0000", "Y"),
        Service("x", "X", "https://x.com", "#111111", "X"),
        Service("threads", "Threads", "https://www.threads.net", "#111111", "T"),
    )

    val CUSTOM = Service(CUSTOM_KEY, "Situs custom", "https://", "#64748B", "?")

    val ALL: List<Service> = AI + SOCIAL + CUSTOM

    fun byKey(key: String): Service? = ALL.firstOrNull { it.key == key }
}

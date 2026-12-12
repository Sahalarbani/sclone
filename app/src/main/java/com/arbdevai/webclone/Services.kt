package com.arbdevai.webclone

/**
 * Daftar layanan. Logo bawaan adalah logo asli berwarna dari situs
 * resmi tiap layanan (ikon apple-touch/manifest/favicon yang situs itu
 * sendiri sajikan), dibundel offline sebagai PNG 144px di
 * `res/drawable-nodpi/`; Muse AI sebagai vector drawable gradasi dari
 * SVG berlisensi public domain bersumber muse.ai. Logo hanya menandai
 * layanan tujuan profil (nominatif), bukan endorsement. Sumber persis
 * per layanan + lisensi: docs/ICONS.md.
 */
enum class ServiceCategory { AI, SOCIAL, CUSTOM }

data class Service(
    val key: String,
    val name: String,
    val url: String,
    /** Warna brand, format #RRGGBB (tile simbol fallback). */
    val colorHex: String,
    val letter: String,
    /** Logo asli berwarna (atau simbol untuk Situs custom). */
    val iconRes: Int,
    /** true = logo asli berwarna mengisi tile; false = simbol. */
    val isBrandIcon: Boolean,
    val category: ServiceCategory,
)

object Services {
    const val CUSTOM_KEY = "custom"

    val AI = listOf(
        Service("chatgpt", "ChatGPT", "https://chatgpt.com", "#000000", "C",
            R.drawable.ic_brand_chatgpt, true, ServiceCategory.AI),
        Service("claude", "Claude", "https://claude.ai", "#D97757", "C",
            R.drawable.ic_brand_claude, true, ServiceCategory.AI),
        Service("gemini", "Gemini", "https://gemini.google.com", "#4285F4", "G",
            R.drawable.ic_brand_gemini, true, ServiceCategory.AI),
        Service("muse", "Muse AI", "https://muse.ai", "#0064E0", "M",
            R.drawable.ic_brand_muse, true, ServiceCategory.AI),
        Service("flow", "Flow", "https://flow.google", "#111111", "F",
            R.drawable.ic_brand_flow, true, ServiceCategory.AI),
        Service("elevenlabs", "ElevenLabs", "https://elevenlabs.io", "#1F2937", "E",
            R.drawable.ic_brand_elevenlabs, true, ServiceCategory.AI),
        Service("suno", "Suno", "https://suno.com", "#F59E0B", "S",
            R.drawable.ic_brand_suno, true, ServiceCategory.AI),
        Service("manus", "Manus", "https://cue.im", "#0EA5E9", "M",
            R.drawable.ic_brand_manus, true, ServiceCategory.AI),
        Service("dola", "Dola", "https://www.dola.com/", "#8B5CF6", "D",
            R.drawable.ic_brand_dola, true, ServiceCategory.AI),
    )

    val SOCIAL = listOf(
        Service("instagram", "Instagram", "https://www.instagram.com", "#E1306C", "I",
            R.drawable.ic_brand_instagram, true, ServiceCategory.SOCIAL),
        Service("facebook", "Facebook", "https://www.facebook.com", "#1877F2", "F",
            R.drawable.ic_brand_facebook, true, ServiceCategory.SOCIAL),
        Service("tiktok", "TikTok", "https://www.tiktok.com", "#111111", "T",
            R.drawable.ic_brand_tiktok, true, ServiceCategory.SOCIAL),
        Service("youtube", "YouTube", "https://www.youtube.com", "#FF0000", "Y",
            R.drawable.ic_brand_youtube, true, ServiceCategory.SOCIAL),
        Service("x", "X", "https://x.com", "#111111", "X",
            R.drawable.ic_brand_x, true, ServiceCategory.SOCIAL),
        Service("threads", "Threads", "https://www.threads.net", "#111111", "T",
            R.drawable.ic_brand_threads, true, ServiceCategory.SOCIAL),
    )

    val CUSTOM = Service(CUSTOM_KEY, "Situs custom", "https://", "#64748B", "?",
        R.drawable.ic_language, false, ServiceCategory.CUSTOM)

    val ALL: List<Service> = AI + SOCIAL + CUSTOM

    fun byKey(key: String): Service? = ALL.firstOrNull { it.key == key }
}

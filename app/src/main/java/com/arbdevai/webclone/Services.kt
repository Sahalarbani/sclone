package com.arbdevai.webclone

/**
 * Daftar layanan. Ikon brand asli dibundel offline sebagai vector drawable
 * dari Simple Icons (CC0 1.0) untuk layanan yang tersedia di sana; layanan
 * tanpa brand icon di Simple Icons memakai tile warna brand + ikon simbol
 * Material Symbols (Apache-2.0). Rincian + lisensi: docs/ICONS.md.
 */
enum class ServiceCategory { AI, SOCIAL, CUSTOM }

data class Service(
    val key: String,
    val name: String,
    val url: String,
    /** Warna brand/tile, format #RRGGBB. */
    val colorHex: String,
    val letter: String,
    /** Vector drawable ikon (brand asli atau simbol), dibundel offline. */
    val iconRes: Int,
    /** true = logo brand asli; false = ikon simbol di tile warna brand. */
    val isBrandIcon: Boolean,
    val category: ServiceCategory,
)

object Services {
    const val CUSTOM_KEY = "custom"

    val AI = listOf(
        // ChatGPT/OpenAI tidak ada di Simple Icons (404, dihapus dari
        // katalog) -> tile simbol forum, bukan logo palsu.
        Service("chatgpt", "ChatGPT", "https://chatgpt.com", "#10A37F", "C",
            R.drawable.ic_forum, false, ServiceCategory.AI),
        Service("claude", "Claude", "https://claude.ai", "#D97757", "C",
            R.drawable.ic_brand_claude, true, ServiceCategory.AI),
        Service("gemini", "Gemini", "https://gemini.google.com", "#4285F4", "G",
            R.drawable.ic_brand_gemini, true, ServiceCategory.AI),
        // Muse AI: tidak ada brand icon di Simple Icons.
        Service("muse", "Muse AI", "https://muse.ai", "#7C3AED", "M",
            R.drawable.ic_auto_awesome, false, ServiceCategory.AI),
        // Flow (Google): tidak ada brand icon tersendiri di Simple Icons.
        Service("flow", "Flow", "https://flow.google", "#0F9D58", "F",
            R.drawable.ic_movie, false, ServiceCategory.AI),
        Service("elevenlabs", "ElevenLabs", "https://elevenlabs.io", "#1F2937", "E",
            R.drawable.ic_brand_elevenlabs, true, ServiceCategory.AI),
        Service("suno", "Suno", "https://suno.com", "#F59E0B", "S",
            R.drawable.ic_brand_suno, true, ServiceCategory.AI),
        // Manus: tidak ada di Simple Icons (404).
        Service("manus", "Manus", "https://cue.im", "#0EA5E9", "M",
            R.drawable.ic_smart_toy, false, ServiceCategory.AI),
        // Dola: tidak ada di Simple Icons (404).
        Service("dola", "Dola", "https://www.dola.com/", "#EC4899", "D",
            R.drawable.ic_chat_bubble, false, ServiceCategory.AI),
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

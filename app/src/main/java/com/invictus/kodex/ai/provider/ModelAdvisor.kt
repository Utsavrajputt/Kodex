package com.invictus.kodex.ai.provider

/** What the saved key can use. Gemini keys are probed (see [GeminiProvider.probeTier]); Claude/OpenAI keys are always paid. */
enum class KeyTier { FREE, PAID, UNKNOWN }

/** Picks the model that works best for the key: newest stable fast model on a free key, newest stable top model on a paid one. */
object ModelAdvisor {
    data class Pick(val model: AiModel, val tier: KeyTier, val reason: String)

    private val NOT_CHAT = listOf("embed", "tts", "image", "audio", "live", "whisper", "aqa", "robotics", "computer-use", "moderation", "guard", "rerank", "imagen", "veo")
    private val UNSTABLE = listOf("preview", "exp", "thinking", "beta")
    private val PRO = Regex("(^|[-_.])pro([-_.]|$)")
    private val VERSION = Regex("""(\d+)(?:[.-](\d{1,2})(?!\d))?""")

    /** 3.8 for "gemini-3.8-flash", 4.5 for "claude-sonnet-4-5-2025…", 0 when the id has no number. */
    fun version(id: String): Double {
        val m = VERSION.find(id) ?: return 0.0
        val major = m.groupValues[1].toDoubleOrNull() ?: return 0.0
        val minor = m.groupValues[2].toDoubleOrNull() ?: 0.0
        return if (major > 100) 0.0 else major + minor / 100.0
    }

    fun isStable(id: String): Boolean = UNSTABLE.none { it in id.lowercase() }

    fun isPro(id: String): Boolean = PRO.containsMatchIn(id.lowercase())

    fun recommend(providerId: String, models: List<AiModel>, tier: KeyTier): Pick? {
        val usable = models.filter { m -> NOT_CHAT.none { it in m.id.lowercase() } }
        if (usable.isEmpty()) return null
        fun newest(pred: (String) -> Boolean): AiModel? =
            usable.filter { pred(it.id.lowercase()) }
                .maxWithOrNull(compareBy<AiModel>({ isStable(it.id) }, { version(it.id) }, { it.created }))
        val paid = tier == KeyTier.PAID
        val pick: AiModel? = when (providerId) {
            "gemini" ->
                if (paid) newest { isPro(it) } ?: newest { "flash" in it && "lite" !in it }
                else newest { "flash" in it && "lite" !in it } ?: newest { "flash" in it }
            "claude" ->
                if (paid) newest { "sonnet" in it } ?: newest { "opus" in it }
                else newest { "haiku" in it } ?: newest { "sonnet" in it }
            "openai" ->
                if (paid) newest { it.startsWith("gpt") && "mini" !in it && "nano" !in it && "codex" !in it }
                else newest { "mini" in it && it.startsWith("gpt") }
            else ->
                if (paid) newest { ModelInfo.tier(it) == ModelTier.BALANCED || ModelInfo.tier(it) == ModelTier.POWERFUL }
                else newest { ModelInfo.tier(it) == ModelTier.FAST }
        }
        val chosen = pick ?: newest { true } ?: usable.first()
        val reason = when {
            paid -> "Strongest current model your paid key can use"
            tier == KeyTier.FREE -> "Newest fast model: best answers within free-tier limits"
            else -> "Newest fast model: safe on any key"
        }
        return Pick(chosen, tier, reason)
    }

    /** Provider-level default when nothing was detected or chosen. */
    fun defaultTier(providerId: String): KeyTier = when (providerId) {
        "claude", "openai" -> KeyTier.PAID
        else -> KeyTier.UNKNOWN
    }
}

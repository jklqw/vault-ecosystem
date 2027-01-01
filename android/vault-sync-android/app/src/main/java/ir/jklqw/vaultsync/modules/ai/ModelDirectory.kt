package ir.jklqw.vaultsync.modules.ai

/**
 * Unified searchable directory of chat model names.
 * Models appear directly alongside regular contacts when searching (e.g. typing "gemini"
 * shows all gemini-* models without any separate "Agent" tab or section).
 */
data class ChatModelEntry(
    val id: String,
    val displayName: String,
    val description: String
)

object ModelDirectory {

    val builtInModels: List<ChatModelEntry> = listOf(
        // Gemini family
        ChatModelEntry("gemini-2.5-pro", "gemini-2.5-pro", "Most capable reasoning model"),
        ChatModelEntry("gemini-2.5-flash", "gemini-2.5-flash", "Fast multimodal assistant"),
        ChatModelEntry("gemini-2.5-flash-lite", "gemini-2.5-flash-lite", "Ultra-fast lightweight model"),
        ChatModelEntry("gemini-2.0-flash", "gemini-2.0-flash", "Balanced speed & quality"),
        ChatModelEntry("gemini-2.0-flash-lite", "gemini-2.0-flash-lite", "Low-latency replies"),
        ChatModelEntry("gemini-1.5-pro", "gemini-1.5-pro", "Long-context analysis"),
        ChatModelEntry("gemini-1.5-flash", "gemini-1.5-flash", "Fast everyday chat"),
        // OpenAI family
        ChatModelEntry("gpt-4.1", "gpt-4.1", "Flagship general model"),
        ChatModelEntry("gpt-4.1-mini", "gpt-4.1-mini", "Fast & efficient"),
        ChatModelEntry("gpt-4o", "gpt-4o", "Multimodal text, image & voice"),
        ChatModelEntry("gpt-4o-mini", "gpt-4o-mini", "Lightweight multimodal"),
        ChatModelEntry("o3-mini", "o3-mini", "Fast reasoning"),
        ChatModelEntry("o4-mini", "o4-mini", "Reasoning & coding"),
        // Claude family
        ChatModelEntry("claude-opus-4", "claude-opus-4", "Deep writing & reasoning"),
        ChatModelEntry("claude-sonnet-4", "claude-sonnet-4", "Balanced coding & chat"),
        ChatModelEntry("claude-3.5-haiku", "claude-3.5-haiku", "Quick responses"),
        // Open-weight families
        ChatModelEntry("deepseek-r1", "deepseek-r1", "Open reasoning model"),
        ChatModelEntry("deepseek-v3", "deepseek-v3", "Fast open chat model"),
        ChatModelEntry("llama-4-maverick", "llama-4-maverick", "Multimodal open model"),
        ChatModelEntry("llama-3.3-70b", "llama-3.3-70b", "Strong open-weight chat"),
        ChatModelEntry("mistral-large", "mistral-large", "Multilingual general model"),
        ChatModelEntry("qwen-2.5-72b", "qwen-2.5-72b", "Multilingual & coding")
    )

    /**
     * Returns models whose ID starts with or contains [query], prioritizing prefix matches.
     * Also includes [configuredDefaultModel] if it isn't already in the built-in list.
     */
    fun search(query: String, configuredDefaultModel: String = ""): List<ChatModelEntry> {
        val all = buildList {
            val custom = configuredDefaultModel.trim()
            if (custom.isNotEmpty() &&
                custom != "ecosystem-default" &&
                builtInModels.none { it.id.equals(custom, ignoreCase = true) }
            ) {
                add(ChatModelEntry(custom, custom, "Configured server model"))
            }
            addAll(builtInModels)
        }
        val q = query.trim().lowercase()
        if (q.isEmpty()) return all.take(8)
        val prefix = all.filter { it.id.lowercase().startsWith(q) }
        val contains = all.filter {
            !it.id.lowercase().startsWith(q) &&
                (it.id.lowercase().contains(q) || it.description.lowercase().contains(q))
        }
        return prefix + contains
    }

    fun isLikelyPhoneNumber(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.length < 3) return false
        return trimmed.all { it.isDigit() || it in "+- ()*" } && trimmed.any { it.isDigit() }
    }
}

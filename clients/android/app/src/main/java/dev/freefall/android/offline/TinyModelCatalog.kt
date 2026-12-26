package dev.freefall.android.offline

/** Curated metadata for an ultra-small offline task-execution model (or optional heavier vision pick). */
data class TinyModelPreset(
    val id: String,
    val name: String,
    val sizeMb: Int,
    val medianLatencyMs: Int?,
    val ramTier: String,
    val ollamaTag: String,
    val hfRepoUrl: String,
    val specialty: String,
    val languages: String,
    val isGated: Boolean = false,
    val isHeavyVision: Boolean = false,
) {
    val sizeLabel: String
        get() = if (sizeMb >= 1000) {
            String.format(java.util.Locale.US, "%.2f GB", sizeMb / 1024.0)
        } else {
            "$sizeMb MB"
        }

    val latencyLabel: String?
        get() = medianLatencyMs?.let { "~$it ms" }
}

/**
 * Curated offline task-execution model catalog ordered smallest-first so 4–6 GB RAM phones
 * pick fast <500 MB tool-calling models before heavier vision models.
 */
object TinyModelCatalog {
    val presets: List<TinyModelPreset> = listOf(
        TinyModelPreset(
            id = "lfm2-350m-tool",
            name = "LFM2 350M Tool",
            sizeMb = 229,
            medianLatencyMs = 301,
            ramTier = "3–4 GB RAM",
            ollamaTag = "lfm2:350m",
            hfRepoUrl = "https://huggingface.co/LiquidAI/LFM2-350M-GGUF",
            specialty = "Fastest text-to-tool action extraction",
            languages = "English + structured JSON",
        ),
        TinyModelPreset(
            id = "udgam-384m-chat",
            name = "Udgam 384M Chat",
            sizeMb = 237,
            medianLatencyMs = null,
            ramTier = "3–4 GB RAM",
            ollamaTag = "udgam:384m",
            hfRepoUrl = "https://huggingface.co/udgamlabs/Udgam-384M-Chat-GGUF",
            specialty = "App actions, JSON commands, and shell helpers",
            languages = "English",
        ),
        TinyModelPreset(
            id = "functiongemma-270m",
            name = "FunctionGemma 270M",
            sizeMb = 253,
            medianLatencyMs = 371,
            ramTier = "3–4 GB RAM",
            ollamaTag = "functiongemma:270m",
            hfRepoUrl = "https://huggingface.co/google/functiongemma-270m-it",
            specialty = "Google tool-calling specialist (gated repo — HF token required)",
            languages = "English",
            isGated = true,
        ),
        TinyModelPreset(
            id = "gemma3-270m",
            name = "Gemma 3 270M",
            sizeMb = 292,
            medianLatencyMs = null,
            ramTier = "3–4 GB RAM",
            ollamaTag = "gemma3:270m",
            hfRepoUrl = "https://huggingface.co/unsloth/gemma-3-270m-it-GGUF",
            specialty = "Ultra-light everyday chat & simple commands",
            languages = "Multilingual",
        ),
        TinyModelPreset(
            id = "qwen2.5-0.5b-instruct",
            name = "Qwen2.5 0.5B Instruct",
            sizeMb = 398,
            medianLatencyMs = null,
            ramTier = "4 GB RAM",
            ollamaTag = "qwen2.5:0.5b",
            hfRepoUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            specialty = "Universal GGUF compatibility across PocketPal & llama.cpp",
            languages = "Multilingual",
        ),
        TinyModelPreset(
            id = "qwen3-0.6b",
            name = "Qwen3 0.6B",
            sizeMb = 440,
            medianLatencyMs = 490,
            ramTier = "4 GB RAM",
            ollamaTag = "qwen3:0.6b",
            hfRepoUrl = "https://huggingface.co/Qwen/Qwen3-0.6B-GGUF",
            specialty = "88% BFCL irrelevance check; best tiny all-rounder",
            languages = "Hindi, Hinglish & 100+ languages",
        ),
        TinyModelPreset(
            id = "gemma4-e2b-vision",
            name = "Gemma 4 E2B (Vision)",
            sizeMb = 2642,
            medianLatencyMs = null,
            ramTier = "6–8 GB+ RAM only",
            ollamaTag = "gemma4:e2b",
            hfRepoUrl = "https://huggingface.co/google/gemma-4-E2B-it",
            specialty = "Optional multimodal text + image + audio agent model",
            languages = "Multilingual",
            isGated = false,
            isHeavyVision = true,
        ),
    )

    val tinyTaskModels: List<TinyModelPreset>
        get() = presets.filterNot { it.isHeavyVision }

    val heavyVisionModels: List<TinyModelPreset>
        get() = presets.filter { it.isHeavyVision }

    fun byId(id: String): TinyModelPreset? = presets.firstOrNull { it.id == id }
}

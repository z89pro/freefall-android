package dev.freefall.android.creator

enum class StyleSuite(val label: String) {
    FILM("Film"),
    ANIMATION("Animation"),
}

data class StyleItem(
    val slug: String,
    val name: String,
    val suite: StyleSuite,
    val category: String,
    val tagline: String,
    val description: String,
    val uses: List<String>,
    val number: String = "",
    val demoFilm: String = "",
    val durationSec: Double = 0.0,
    val nameCn: String = "",
)

/**
 * Offline catalog of 116 visual styles: 100 Lemo-Opuscar film styles + 16 animation styles.
 */
class StyleCatalog(val styles: List<StyleItem>) {
    val totalCount: Int get() = styles.size
    val filmCount: Int get() = styles.count { it.suite == StyleSuite.FILM }
    val animationCount: Int get() = styles.count { it.suite == StyleSuite.ANIMATION }

    fun categories(suite: StyleSuite? = null): List<String> =
        styles
            .asSequence()
            .filter { suite == null || it.suite == suite }
            .map { it.category }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .toList()

    fun filter(
        query: String = "",
        suite: StyleSuite? = null,
        category: String? = null,
    ): List<StyleItem> {
        val q = query.trim().lowercase()
        return styles.filter { item ->
            val suiteOk = suite == null || item.suite == suite
            val catOk = category.isNullOrBlank() || item.category == category
            val queryOk = q.isEmpty() ||
                item.name.lowercase().contains(q) ||
                item.slug.lowercase().contains(q) ||
                item.category.lowercase().contains(q) ||
                item.tagline.lowercase().contains(q) ||
                item.description.lowercase().contains(q) ||
                item.uses.any { it.lowercase().contains(q) } ||
                item.demoFilm.lowercase().contains(q) ||
                item.nameCn.contains(q)
            suiteOk && catOk && queryOk
        }
    }

    fun bySlug(slug: String): StyleItem? = styles.firstOrNull { it.slug == slug }

    fun buildPrompt(style: StyleItem, topic: String): String {
        val cleanTopic = topic.trim().ifEmpty { "<your topic here>" }
        val usesLine = if (style.uses.isNotEmpty()) style.uses.joinToString(", ") else "short-form explainer"
        val suiteHint = when (style.suite) {
            StyleSuite.FILM -> "Lemo-Opuscar film style #${style.number.ifEmpty { "custom" }} (${style.slug})"
            StyleSuite.ANIMATION -> "Animation skill /${style.slug}"
        }
        return buildString {
            appendLine("Create a ${style.name} short video about: $cleanTopic")
            appendLine()
            appendLine("Style: $suiteHint — ${style.category}")
            if (style.tagline.isNotBlank()) {
                appendLine("Visual reference: ${style.tagline}")
            }
            if (style.demoFilm.isNotBlank()) {
                appendLine("Benchmark film: \"${style.demoFilm}\"")
            }
            appendLine("Best for: $usesLine")
            appendLine()
            append("Script a punchy 2-second spoken hook + short on-screen caption (6 words max), 3-to-4 second visual beats, and a clean closing loop. Rendering runs on a host Freefall brain.")
        }
    }

    companion object {
        fun fromJson(stylesIndexJson: String, animationStylesJson: String): StyleCatalog {
            val filmItems = CreatorJson.decodeFromString<List<RawFilmStyle>>(stylesIndexJson)
                .map { raw ->
                    StyleItem(
                        slug = raw.slug,
                        name = raw.en,
                        suite = StyleSuite.FILM,
                        category = raw.category.ifBlank { "Film" },
                        tagline = raw.line,
                        description = if (raw.film.isNotBlank()) "${raw.film} — ${raw.line}" else raw.line,
                        uses = raw.uses,
                        number = raw.num,
                        demoFilm = raw.film,
                        durationSec = raw.dur,
                        nameCn = raw.cn,
                    )
                }
                .sortedWith(compareBy({ it.number.isEmpty() }, { it.number.toIntOrNull() ?: Int.MAX_VALUE }, { it.name }))

            val animItems = CreatorJson.decodeFromString<List<RawAnimationStyle>>(animationStylesJson)
                .map { raw ->
                    StyleItem(
                        slug = raw.slug,
                        name = raw.name,
                        suite = StyleSuite.ANIMATION,
                        category = raw.category.ifBlank { "Animation" },
                        tagline = raw.line,
                        description = raw.description.ifBlank { raw.line },
                        uses = raw.uses,
                    )
                }
                .sortedBy { it.name }

            return StyleCatalog(filmItems + animItems)
        }
    }
}

package dev.freefall.android.creator

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared lenient JSON parser for bundled offline Creator Studio assets. */
internal val CreatorJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/** Converts Python-style `\UXXXXXXXX` escapes to Java regex `\x{XXXXXXXX}` syntax. */
internal fun normalizeRegexForJvm(pattern: String): String =
    pattern.replace(Regex("""\\U([0-9a-fA-F]{8})""")) { m ->
        val hex = m.groupValues[1].trimStart('0').ifEmpty { "0" }
        "\\x{$hex}"
    }

@Serializable
data class HookFormula(
    val id: Int,
    val name: String,
    val template: String = "",
    val example: String = "",
    @SerialName("on_screen") val onScreen: String = "",
    @SerialName("best_for") val bestFor: String = "",
    val trap: String = "",
    @SerialName("match") val pattern: String = "",
)

@Serializable
data class HooksCatalog(
    val version: String = "1.0",
    val note: String = "",
    val rules: List<String> = emptyList(),
    val hooks: List<HookFormula> = emptyList(),
    @SerialName("classify_order") val classifyOrder: List<Int> = emptyList(),
) {
    companion object {
        val EMPTY = HooksCatalog()
    }
}

@Serializable
data class InvisibleRule(
    val cp: String,
    val name: String,
    val action: String = "delete",
)

@Serializable
data class TypographicRule(
    val from: String,
    val name: String,
    val to: String,
)

@Serializable
data class LexRule(
    val find: String,
    val replace: String = "",
    val family: String = "",
)

@Serializable
data class StructureRule(
    val id: String,
    val regex: String,
    val name: String,
    val fix: String = "",
)

@Serializable
data class SlopLexicon(
    val version: String = "1.0",
    val note: String = "",
    val invisible: List<InvisibleRule> = emptyList(),
    val typographic: List<TypographicRule> = emptyList(),
    val words: List<LexRule> = emptyList(),
    val phrases: List<LexRule> = emptyList(),
    val structures: List<StructureRule> = emptyList(),
) {
    companion object {
        val EMPTY = SlopLexicon()
    }
}

@Serializable
internal data class RawRubricItem(
    val id: String,
    val points: Int,
    @SerialName("full_marks") val fullMarks: String,
    @SerialName("common_fail") val commonFail: String,
)

@Serializable
internal data class RawRubricFile(
    val version: String = "1.0",
    val total: Int = 100,
    val note: String = "",
    val items: List<RawRubricItem> = emptyList(),
)

@Serializable
internal data class RawFilmStyle(
    val slug: String,
    val num: String = "",
    val en: String,
    val cn: String = "",
    val category: String = "",
    val film: String = "",
    val line: String = "",
    val uses: List<String> = emptyList(),
    val dur: Double = 0.0,
)

@Serializable
internal data class RawAnimationStyle(
    val slug: String,
    val name: String,
    val category: String = "Animation",
    val line: String = "",
    val description: String = "",
    val uses: List<String> = emptyList(),
)

/** Helper for reading bundled creator assets from Android's `assets/creator/` folder. */
object CreatorAssets {
    const val DIR = "creator"
    const val STYLES_INDEX = "$DIR/styles_index.json"
    const val ANIMATION_STYLES = "$DIR/animation_styles.json"
    const val SLOP = "$DIR/slop.json"
    const val HOOKS = "$DIR/hooks.json"
    const val RUBRIC = "$DIR/rubric.json"

    fun readAssetText(context: Context, assetPath: String): String =
        context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
}

internal object CreatorTextUtils {
    private val WORD_RE = Regex("""[A-Za-z0-9$%'’-]+""")
    private val PROPER_RE = Regex("""\b[A-Z][a-z]{2,}\b""")
    private val CONCRETE_NUM_RE = Regex("""\$\s?\d|\b\d[\d,.]*\b""")

    fun clamp(value: Double): Double = value.coerceIn(0.0, 100.0)

    fun scale(value: Double, human: Double, machine: Double): Double {
        if (kotlin.math.abs(human - machine) < 1e-9) return 50.0
        return clamp((value - machine) / (human - machine) * 100.0)
    }

    fun round1(value: Double): Double = kotlin.math.round(value * 10.0) / 10.0

    fun round2(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0

    fun mean(values: List<Double>): Double =
        if (values.isEmpty()) 0.0 else values.sum() / values.size

    fun pstdev(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val m = mean(values)
        val variance = values.sumOf { (it - m) * (it - m) } / values.size
        return kotlin.math.sqrt(variance)
    }

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val n = sorted.size
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
    }

    fun stripThousandsCommas(text: String): String {
        val sb = StringBuilder(text.length)
        for (i in text.indices) {
            val ch = text[i]
            val isThousands = ch == ',' &&
                i > 0 && i + 1 < text.length &&
                text[i - 1].isDigit() && text[i + 1].isDigit()
            if (!isThousands) sb.append(ch)
        }
        return sb.toString()
    }

    fun splitWords(text: String): List<String> =
        WORD_RE.findAll(stripThousandsCommas(text)).map { it.value }.toList()

    fun findProperNonStart(text: String): List<String> =
        PROPER_RE.findAll(text).filter { it.range.first > 0 }.map { it.value }.toList()

    fun findProperMidSentence(text: String): List<String> {
        val out = mutableListOf<String>()
        for (line in text.split('\n')) {
            for (m in PROPER_RE.findAll(line)) {
                val start = m.range.first
                if (start == 0) continue
                val prefix = line.substring(0, start)
                val trimmed = prefix.trimEnd()
                if (trimmed.length < prefix.length && trimmed.isNotEmpty() &&
                    trimmed.last() in charArrayOf('.', '!', '?')
                ) {
                    continue
                }
                out.add(m.value)
            }
        }
        return out
    }

    fun countConcreteMarkers(text: String): Int {
        var count = CONCRETE_NUM_RE.findAll(text).count()
        for (line in text.split('\n')) {
            for (m in PROPER_RE.findAll(line)) {
                if (m.range.first > 0) count++
            }
        }
        return count
    }

    fun buildPhraseRegex(find: String): Regex {
        val escaped = Regex.escape(find).replace(Regex("""\\Q|\\E| """), " ")
        val parts = find.trim().split(Regex("""\s+""")).joinToString("""\s+""") { Regex.escape(it) }
        if (escaped.isEmpty() && parts.isEmpty()) return Regex("""(?!)""")
        return Regex("""(?i)\b$parts\b""")
    }

    fun formatIntCommas(value: Long): String = "%,d".format(java.util.Locale.US, value)

    fun formatTokenCommas(token: String): String {
        val parsed = if (token.isNotEmpty() && token.all { it.isDigit() }) token.toLongOrNull() else null
        return if (parsed != null && parsed >= 1000L) formatIntCommas(parsed) else token
    }
}

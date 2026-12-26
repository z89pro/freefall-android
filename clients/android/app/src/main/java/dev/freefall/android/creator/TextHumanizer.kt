package dev.freefall.android.creator

import dev.freefall.android.creator.CreatorTextUtils.buildPhraseRegex
import dev.freefall.android.creator.CreatorTextUtils.clamp
import dev.freefall.android.creator.CreatorTextUtils.findProperMidSentence
import dev.freefall.android.creator.CreatorTextUtils.mean
import dev.freefall.android.creator.CreatorTextUtils.pstdev
import dev.freefall.android.creator.CreatorTextUtils.round1
import dev.freefall.android.creator.CreatorTextUtils.scale
import java.util.Locale

enum class HumanVerdict { PASS, REVIEW, FLAGGED }

data class ArtifactHit(
    val category: String,
    val find: String,
    val replacement: String,
    val count: Int,
    val detail: String = "",
)

data class HumanCheck(
    val name: String,
    val score: Double,
    val detail: String,
)

data class HumanReport(
    val score: Double,
    val verdict: HumanVerdict,
    val slopDensityPer100: Double,
    val matchedTerms: List<String>,
    val checks: List<HumanCheck>,
    val weakestSignal: String?,
)

data class HumanizeResult(
    val cleanedText: String,
    val artifactsRemoved: Int,
    val hits: List<ArtifactHit>,
    val structuralFlags: List<ArtifactHit>,
    val reportBefore: HumanReport,
    val reportAfter: HumanReport,
)

/**
 * Pure Kotlin port of `humanize.rs` + `detect.rs` — strips invisible/zero-width chars,
 * normalizes smart quotes/dashes, replaces AI slop terms from `slop.json`, and scores humanness.
 */
class TextHumanizer(private val lexicon: SlopLexicon = SlopLexicon.EMPTY) {
    private data class CompiledLex(val rule: LexRule, val regex: Regex)
    private data class CompiledStructure(val rule: StructureRule, val regex: Regex)

    private val sortedLexRules: List<CompiledLex> =
        (lexicon.phrases + lexicon.words)
            .sortedByDescending { it.find.length }
            .map { CompiledLex(it, buildPhraseRegex(it.find)) }

    private val compiledStructures: List<CompiledStructure> =
        lexicon.structures.mapNotNull { rule ->
            runCatching {
                val normalized = normalizeRegexForJvm(rule.regex)
                CompiledStructure(rule, Regex("(?m)$normalized"))
            }.getOrNull()
        }

    private val parsedInvisible: List<Triple<InvisibleRule, Int, Int>> =
        lexicon.invisible.mapNotNull { rule ->
            val range = parseCodePointRange(rule.cp) ?: return@mapNotNull null
            Triple(rule, range.first, range.second)
        }

    fun humanize(raw: String): HumanizeResult {
        val before = detect(raw)
        val (stashed, urls) = protectUrls(raw)
        val hits = mutableListOf<ArtifactHit>()

        val t1 = passInvisible(stashed, hits)
        val t2 = passTypographic(t1, hits)
        val t3 = passLexical(t2, hits)
        val t4 = restoreCapitals(raw, t3)
        val structural = scanStructures(t4)
        val cleaned = restoreUrls(t4, urls).trim()
        val after = detect(cleaned)
        val removed = hits.sumOf { it.count }

        return HumanizeResult(
            cleanedText = cleaned,
            artifactsRemoved = removed,
            hits = hits,
            structuralFlags = structural,
            reportBefore = before,
            reportAfter = after,
        )
    }

    fun detect(text: String): HumanReport {
        val sentLens = SENT_RE.findAll(text)
            .map { it.value.trim().split(WHITESPACE_RE).count { tok -> tok.isNotEmpty() } }
            .filter { it > 2 }
            .map { it.toDouble() }
            .toList()

        // BURSTINESS
        val (burstScore, burstDetail) = if (sentLens.size < 4) {
            50.0 to "too short to judge"
        } else {
            val m = mean(sentLens)
            val cv = if (m > 0.0) pstdev(sentLens) / m else 0.0
            scale(cv, 0.70, 0.22) to String.format(
                Locale.US,
                "variation %.2f across %d sentences (want 0.55+)",
                cv,
                sentLens.size,
            )
        }

        // SPECIFICITY
        val words = WORD_RE.findAll(text).map { it.value }.toList()
        val (specScore, specDetail) = if (words.size < 25) {
            50.0 to "too short to judge"
        } else {
            val per100 = 100.0 / words.size
            val nums = NUM_RE.findAll(text).count()
            val props = findProperMidSentence(text).toSet()
            val hitCount = nums + props.size
            val density = hitCount * per100
            scale(density, 6.0, 0.5) to String.format(
                Locale.US,
                "%d concrete markers, %.1f per 100 words (want 4+)",
                hitCount,
                density,
            )
        }

        // SLOP DENSITY
        val matchedTerms = mutableListOf<String>()
        var slopHits = 0
        val (slopScore, slopDensity, slopDetail) = if (words.isEmpty()) {
            Triple(50.0, 0.0, "empty")
        } else {
            for ((rule, regex) in sortedLexRules) {
                val n = regex.findAll(text).count()
                if (n > 0) {
                    slopHits += n
                    matchedTerms.add(rule.find)
                }
            }
            val density = slopHits * 100.0 / words.size
            val sortedTerms = matchedTerms.distinct().sorted()
            val sample = sortedTerms.take(4).joinToString(", ")
            val detail = buildString {
                append(String.format(Locale.US, "%d stock terms, %.1f per 100 words", slopHits, density))
                if (sample.isNotEmpty()) {
                    append(" ($sample")
                    if (sortedTerms.size > 4) append(", ...")
                    append(')')
                }
            }
            Triple(scale(density, 0.0, 4.0), round1(density), detail)
        }

        // FINGERPRINT
        var invisibleCount = 0
        var curlyCount = 0
        var nbspCount = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (Character.getType(cp) == Character.FORMAT.toInt()) invisibleCount++
            if (cp == '‘'.code || cp == '’'.code || cp == '“'.code || cp == '”'.code) curlyCount++
            if (cp == 0x00A0 || cp == 0x202F || cp == 0x2009) nbspCount++
            i += Character.charCount(cp)
        }
        val emCount = text.count { it == '—' }
        val ellipCount = text.count { it == '…' }
        val fpTotal = invisibleCount * 4 + emCount * 2 + curlyCount + ellipCount + nbspCount
        val per1k = fpTotal * 1000.0 / text.length.coerceAtLeast(1)
        val fpScore = scale(per1k, 0.0, 12.0)
        val fpDetail = "$invisibleCount invisible, $emCount em dash, $curlyCount curly quote, $ellipCount ellipsis, $nbspCount hard space"

        // VOICE
        val (voiceScore, voiceDetail) = if (words.size < 25) {
            50.0 to "too short to judge"
        } else {
            val per100 = 100.0 / words.size
            val contractions = CONTRACTION_RE.findAll(text).count() * per100
            val pronouns = PRONOUN_RE.findAll(text).count() * per100
            var tells = 0
            val tellIds = mutableListOf<String>()
            for ((rule, regex) in compiledStructures) {
                val n = regex.findAll(text).count()
                if (n > 0) {
                    tells += n
                    tellIds.add(rule.id)
                }
            }
            val bullets = BULLET_RE.findAll(text)
                .map { it.groupValues[1].trim().split(WHITESPACE_RE).size.toDouble() }
                .toList()
            val uniformBullets = bullets.size >= 3 && pstdev(bullets) < 1.6
            var sc = scale(contractions, 3.0, 0.0) * 0.35 +
                scale(pronouns, 8.0, 1.0) * 0.35 +
                clamp(100.0 - tells * 22.0) * 0.30
            if (uniformBullets) {
                sc -= 12.0
                tellIds.add("uniform-bullets")
            }
            val detail = buildString {
                append(
                    String.format(
                        Locale.US,
                        "%.1f contractions, %.1f personal pronouns per 100 words, %d structural tell(s)",
                        contractions,
                        pronouns,
                        tells,
                    ),
                )
                if (tellIds.isNotEmpty()) {
                    append(" [${tellIds.take(4).joinToString(", ")}]")
                }
            }
            clamp(sc) to detail
        }

        val checks = listOf(
            HumanCheck("BURSTINESS", round1(burstScore), burstDetail),
            HumanCheck("SPECIFICITY", round1(specScore), specDetail),
            HumanCheck("SLOP DENSITY", round1(slopScore), slopDetail),
            HumanCheck("FINGERPRINT", round1(fpScore), fpDetail),
            HumanCheck("VOICE", round1(voiceScore), voiceDetail),
        )
        val rawScores = listOf(burstScore, specScore, slopScore, fpScore, voiceScore)
        val minScore = rawScores.minOrNull() ?: 0.0
        val overall = clamp(mean(rawScores) * 0.6 + minScore * 0.4)
        val verdict = when {
            overall >= 70.0 && minScore >= 55.0 -> HumanVerdict.PASS
            overall >= 50.0 -> HumanVerdict.REVIEW
            else -> HumanVerdict.FLAGGED
        }
        val weakest = if (verdict != HumanVerdict.PASS) checks.minByOrNull { it.score }?.name else null

        return HumanReport(
            score = round1(overall),
            verdict = verdict,
            slopDensityPer100 = slopDensity,
            matchedTerms = matchedTerms.distinct().sorted(),
            checks = checks,
            weakestSignal = weakest,
        )
    }

    private fun protectUrls(text: String): Pair<String, List<String>> {
        val found = mutableListOf<String>()
        val replaced = URL_RE.replace(text) { m ->
            val idx = found.size
            found.add(m.value)
            "\u0000URL$idx\u0000"
        }
        return replaced to found
    }

    private fun restoreUrls(text: String, urls: List<String>): String {
        var out = text
        urls.forEachIndexed { idx, url ->
            out = out.replace("\u0000URL$idx\u0000", url)
        }
        return out
    }

    private fun passInvisible(input: String, hits: MutableList<ArtifactHit>): String {
        var text = input
        for ((rule, lo, hi) in parsedInvisible) {
            var count = 0
            val sb = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (cp in lo..hi) {
                    count++
                    if (rule.action != "delete") sb.append(' ')
                } else {
                    sb.appendCodePoint(cp)
                }
                i += Character.charCount(cp)
            }
            if (count > 0) {
                hits.add(ArtifactHit("invisible", "${rule.cp} ${rule.name}", rule.action, count))
                text = sb.toString()
            }
        }
        var stray = 0
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (Character.getType(cp) == Character.FORMAT.toInt()) {
                stray++
            } else {
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        if (stray > 0) {
            hits.add(ArtifactHit("invisible", "other invisible format chars", "delete", stray))
            text = sb.toString()
        }
        return text
    }

    private fun passTypographic(input: String, hits: MutableList<ArtifactHit>): String {
        var text = input
        for (rule in lexicon.typographic) {
            val count = countOccurrences(text, rule.from)
            if (count == 0) continue
            hits.add(
                ArtifactHit(
                    category = "typography",
                    find = "${rule.from} ${rule.name}",
                    replacement = rule.to.trim().ifEmpty { "(space)" },
                    count = count,
                ),
            )
            text = when (rule.from) {
                "—" -> EM_DASH_RE.replace(text, ", ")
                "–" -> text
                    .replace(EN_NUM_RE, "-$1")
                    .replace(EN_SP_RE, ", ")
                    .replace("–", "-")
                else -> text.replace(rule.from, rule.to)
            }
        }
        text = COMMA_PUNCT_RE.replace(text, "$1")
        text = COMMA_NL_RE.replace(text, "\n")
        return text
    }

    private fun passLexical(input: String, hits: MutableList<ArtifactHit>): String {
        var text = input
        for ((rule, regex) in sortedLexRules) {
            val count = regex.findAll(text).count()
            if (count == 0) continue
            hits.add(
                ArtifactHit(
                    category = "slop",
                    find = rule.find,
                    replacement = rule.replace.ifEmpty { "(deleted)" },
                    count = count,
                    detail = rule.family,
                ),
            )
            text = regex.replace(text) { m -> matchCase(m.value, rule.replace) }
        }
        text = MULTI_SPACE_RE.replace(text, " ")
        text = LEADING_PUNCT_RE.replace(text, "")
        text = LEADING_SINGLE_SPACE_RE.replace(text, "$1")
        text = SPACE_PUNCT_RE.replace(text, "$1")
        text = COMMA_PUNCT_RE.replace(text, "$1")
        text = text.replace("...", "\u0000ELL\u0000")
        text = MULTI_DOT_RE.replace(text, ".")
        text = BANG_DOT_RE.replace(text, "$1")
        text = text.replace("\u0000ELL\u0000", "...")
        text = BLANK_SPACE_LINE_RE.replace(text, "")
        text = MULTI_NL_RE.replace(text, "\n\n")
        text = SPLICE_RE.replace(text) { m ->
            val word = m.groupValues[1]
            ". ${word.replaceFirstChar { it.uppercase() }}, "
        }
        return text
    }

    private fun scanStructures(text: String): List<ArtifactHit> {
        val flags = mutableListOf<ArtifactHit>()
        for ((rule, regex) in compiledStructures) {
            val count = regex.findAll(text).count()
            if (count > 0) {
                flags.add(ArtifactHit("structure", rule.name, "rewrite", count, rule.fix))
            }
        }
        val lens = SENT_RE.findAll(text)
            .map { it.value.trim().split(WHITESPACE_RE).count { tok -> tok.isNotEmpty() } }
            .filter { it > 2 }
            .map { it.toDouble() }
            .toList()
        if (lens.size >= 4) {
            val m = mean(lens)
            val cv = if (m > 0.0) pstdev(lens) / m else 0.0
            if (cv < 0.35) {
                flags.add(
                    ArtifactHit(
                        category = "structure",
                        find = String.format(Locale.US, "Uniform sentence length (variation %.2f)", cv),
                        replacement = "vary",
                        count = lens.size,
                        detail = "Break one sentence in half. Let another run long.",
                    ),
                )
            }
        }
        return flags
    }

    private fun restoreCapitals(original: String, text: String): String {
        val starts = SENT_START_RE.findAll(original).mapNotNull { it.groupValues[1].firstOrNull() }.toList()
        if (starts.isEmpty() || starts.count { it.isUpperCase() } * 2 < starts.size) return text
        val sb = StringBuilder(text.length)
        var capNext = true
        for (ch in text) {
            if (capNext && ch in 'a'..'z') {
                sb.append(ch.uppercaseChar())
                capNext = false
            } else {
                sb.append(ch)
                if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') {
                    capNext = true
                } else if (!ch.isWhitespace()) {
                    capNext = false
                }
            }
        }
        return sb.toString()
    }

    private fun matchCase(src: String, repl: String): String {
        if (repl.isEmpty()) return ""
        val hasAlpha = src.any { it.isLetter() }
        if (hasAlpha && src.length > 1 && src.all { !it.isLetter() || it.isUpperCase() }) {
            return repl.uppercase(Locale.US)
        }
        if (src.firstOrNull()?.isUpperCase() == true) {
            return repl.replaceFirstChar { it.uppercase() }
        }
        return repl
    }

    private fun countOccurrences(text: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var idx = 0
        while (true) {
            val found = text.indexOf(needle, idx)
            if (found < 0) break
            count++
            idx = found + needle.length
        }
        return count
    }

    private fun parseCodePointRange(spec: String): Pair<Int, Int>? {
        return runCatching {
            if ('-' in spec) {
                val (a, b) = spec.split('-', limit = 2)
                a.removePrefix("U+").toInt(16) to b.removePrefix("U+").toInt(16)
            } else {
                val v = spec.removePrefix("U+").toInt(16)
                v to v
            }
        }.getOrNull()
    }

    companion object {
        private val URL_RE = Regex("""https?://\S+|www\.\S+|\S+@\S+\.\S+""")
        private val SENT_RE = Regex("""[^.!?\n]+[.!?]*""")
        private val WHITESPACE_RE = Regex("""\s+""")
        private val WORD_RE = Regex("""[A-Za-z']+""")
        private val NUM_RE = Regex("""\b\d[\d,.]*%?\b|\$\d""")
        private val CONTRACTION_RE = Regex("""(?i)\b\w+'(?:s|t|re|ve|ll|d|m)\b""")
        private val PRONOUN_RE = Regex("""(?i)\b(i|me|my|mine|we|us|our|you|your)\b""")
        private val BULLET_RE = Regex("""(?m)^\s*[-*•]\s+(.+)$""")
        private val EM_DASH_RE = Regex("""\s*—\s*""")
        private val EN_NUM_RE = Regex("""\s*–\s*(\d)""")
        private val EN_SP_RE = Regex("""\s+–\s+""")
        private val COMMA_PUNCT_RE = Regex(""",\s*([,.;:!?])""")
        private val COMMA_NL_RE = Regex(""",\s*\n""")
        private val MULTI_SPACE_RE = Regex("""[ \t]{2,}""")
        private val LEADING_PUNCT_RE = Regex("""(?m)^[ \t]*(?:[,.;:]+[ \t]*)+""")
        private val LEADING_SINGLE_SPACE_RE = Regex("""(?m)^[ \t](\S)""")
        private val SPACE_PUNCT_RE = Regex("""\s+([,.;:!?])""")
        private val MULTI_DOT_RE = Regex("""\.\s*\.+""")
        private val BANG_DOT_RE = Regex("""([!?])\s*\.""")
        private val BLANK_SPACE_LINE_RE = Regex("""(?m)^[ \t]+$""")
        private val MULTI_NL_RE = Regex("""\n{3,}""")
        private val SPLICE_RE = Regex(""",\s*(also|so|still|basically|in the end)\s*,\s*""")
        private val SENT_START_RE = Regex("""(?:^|[.!?]\s+|\n)\s*([A-Za-z])""")

        fun fromJson(slopJson: String): TextHumanizer =
            TextHumanizer(CreatorJson.decodeFromString(SlopLexicon.serializer(), slopJson))
    }
}

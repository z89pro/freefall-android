package dev.freefall.android.creator

import dev.freefall.android.creator.CreatorTextUtils.countConcreteMarkers
import java.util.Locale

enum class CheckStatus { PASS, WARN, FAIL }

enum class CaptionVerdict { READY, REVIEW, FIX }

data class CaptionCheck(
    val name: String,
    val status: CheckStatus,
    val detail: String,
)

data class CaptionReport(
    val characters: Int,
    val limit: Int,
    val truncateAt: Int,
    val visiblePreview: String,
    val truncated: Boolean,
    val firstLineChars: Int,
    val hashtags: List<String>,
    val mentions: List<String>,
    val links: List<String>,
    val emojiCount: Int,
    val asks: List<String>,
    val checks: List<CaptionCheck>,
    val verdict: CaptionVerdict,
    val issues: List<String>,
)

/**
 * Pure Kotlin port of `caption.rs` — Instagram caption truncation preview, 5-tag cap, CTA, and keyword linting.
 */
object CaptionLinter {
    const val CHAR_LIMIT: Int = 2200
    const val DEFAULT_TRUNCATE_AT: Int = 125
    const val HASHTAG_CAP: Int = 5

    private val FILLER_TAGS = setOf(
        "#viral", "#fyp", "#explore", "#explorepage", "#foryou", "#foryoupage",
        "#trending", "#instagood", "#love", "#follow", "#like4like", "#reels",
        "#reelsinstagram", "#viralreels", "#instadaily",
    )

    private val TAG_RE = Regex("""(?:^|\s)(#[A-Za-z0-9_]+)""")
    private val MENTION_RE = Regex("""(?:^|\s)(@[A-Za-z0-9_.]+)""")
    private val LINK_RE = Regex("""(?i)https?://\S+|\bwww\.\S+|\b[a-z0-9-]+\.(?:com|co|io|net|org|ai|app)/\S*""")
    private val EMOJI_RE = Regex("""[\x{1F300}-\x{1FAFF}\x{2600}-\x{27BF}\x{2190}-\x{21FF}\uFE0F]""")

    private val ASK_SPECS = listOf(
        Regex("""(?i)\bcomment (?:the word |")?[A-Z0-9]{2,}\b""") to "comment a keyword",
        Regex("""(?i)\b(?:dm|message) me\b""") to "DM me",
        Regex("""(?i)\bsave (?:this|it)\b""") to "save this",
        Regex("""(?i)\bshare (?:this|it)\b""") to "share this",
        Regex("""(?i)\bfollow (?:me|for)\b""") to "follow",
        Regex("""(?i)\blink in (?:my )?bio\b""") to "link in bio",
        Regex("""(?i)\b(?:swipe|tap) (?:through|left|right|for|to)\b""") to "swipe or tap",
        Regex("""(?i)\btell me\b|\bwhat would you\b|\bwhich one\b""") to "answer a question",
    )

    fun lint(
        text: String,
        truncateAt: Int = DEFAULT_TRUNCATE_AT,
        keywords: List<String> = emptyList(),
    ): CaptionReport {
        val stripped = text.trim()
        val cut = truncateAt.coerceIn(40, 500)
        val charCount = stripped.codePointCount(0, stripped.length)
        val firstLine = stripped.lineSequence().firstOrNull()?.trim().orEmpty()
        val firstLineChars = firstLine.codePointCount(0, firstLine.length)

        val tags = TAG_RE.findAll(stripped).map { it.groupValues[1] }.toList()
        val mentions = MENTION_RE.findAll(stripped).map { it.groupValues[1] }.toList()
        val links = LINK_RE.findAll(stripped).map { it.value }.toList()
        val emojiCount = EMOJI_RE.findAll(stripped).count()

        val preview = if (charCount > cut) {
            val endOffset = stripped.offsetByCodePoints(0, cut)
            stripped.substring(0, endOffset)
        } else {
            stripped
        }
        val truncated = charCount > cut

        val asks = ASK_SPECS.filter { (re, _) -> re.containsMatchIn(stripped) }.map { it.second }
        val filler = tags.filter { it.lowercase() in FILLER_TAGS }
        val cleanKeywords = keywords.map { it.trim() }.filter { it.isNotEmpty() }

        val checks = mutableListOf<CaptionCheck>()
        fun add(name: String, status: CheckStatus, detail: String) {
            checks.add(CaptionCheck(name, status, detail))
        }

        // LENGTH
        if (charCount > CHAR_LIMIT) {
            add("LENGTH", CheckStatus.FAIL, "$charCount / $CHAR_LIMIT chars (${charCount - CHAR_LIMIT} over limit)")
        } else {
            add("LENGTH", CheckStatus.PASS, "$charCount / $CHAR_LIMIT characters")
        }

        // FIRST LINE
        when {
            firstLine.isEmpty() ->
                add("FIRST LINE", CheckStatus.FAIL, "Caption opens on a blank line.")
            firstLine.startsWith('#') || firstLine.startsWith('@') ->
                add("FIRST LINE", CheckStatus.FAIL, "Opens on a hashtag or mention instead of a hook sentence.")
            firstLineChars > cut ->
                add("FIRST LINE", CheckStatus.WARN, "$firstLineChars chars, cut at $cut mid-thought.")
            else ->
                add("FIRST LINE", CheckStatus.PASS, "$firstLineChars chars, lands whole before the fold.")
        }

        // HOOK IS CONCRETE
        val concrete = countConcreteMarkers(preview)
        add(
            "HOOK IS CONCRETE",
            if (concrete > 0) CheckStatus.PASS else CheckStatus.WARN,
            if (concrete > 0) "$concrete concrete marker(s) in the visible window."
            else "0 numbers or names before the fold.",
        )

        // HASHTAGS
        when {
            tags.size > HASHTAG_CAP ->
                add("HASHTAGS", CheckStatus.FAIL, "${tags.size} tags — over Instagram's cap of $HASHTAG_CAP.")
            tags.size == HASHTAG_CAP && filler.isNotEmpty() ->
                add("HASHTAGS", CheckStatus.WARN, "${tags.size} tags at cap, ${filler.size} generic.")
            filler.isNotEmpty() ->
                add("HASHTAGS", CheckStatus.WARN, "${tags.size} tags, ${filler.size} generic (${filler.take(3).joinToString(", ")}).")
            else ->
                add("HASHTAGS", CheckStatus.PASS, if (tags.isEmpty()) "0 tags" else "${tags.size} tag(s): ${tags.joinToString(" ")}")
        }

        // TAG PLACEMENT
        val tagInPreview = tags.any { tag ->
            Regex("""(?:^|\s)${Regex.escape(tag)}\b""").containsMatchIn(preview)
        }
        add(
            "TAG PLACEMENT",
            if (tagInPreview) CheckStatus.WARN else CheckStatus.PASS,
            when {
                tags.isEmpty() -> "No tags to place."
                tagInPreview -> "Hashtag appears inside the first $cut chars."
                else -> "Tags are below the fold."
            },
        )

        // LINKS
        add(
            "LINKS",
            if (links.isEmpty()) CheckStatus.PASS else CheckStatus.WARN,
            if (links.isEmpty()) "No dead links in body."
            else "${links.size} unclickable link(s) in caption. Move to bio or DM.",
        )

        // ONE ASK (CTA)
        when (asks.size) {
            1 -> add("ONE ASK", CheckStatus.PASS, "One call to action: ${asks.first()}")
            0 -> add("ONE ASK", CheckStatus.WARN, "No call to action detected.")
            else -> add("ONE ASK", CheckStatus.WARN, "${asks.size} asks (${asks.joinToString(", ")}). Pick one.")
        }

        // EMOJI
        val density = emojiCount * 100.0 / charCount.coerceAtLeast(1)
        add(
            "EMOJI",
            if (density > 4.0) CheckStatus.WARN else CheckStatus.PASS,
            String.format(
                Locale.US,
                "%d emoji, %.1f per 100 chars%s",
                emojiCount,
                density,
                if (density > 4.0) " - reads as decoration" else "",
            ),
        )

        // KEYWORDS
        if (cleanKeywords.isNotEmpty()) {
            val lowFull = stripped.lowercase()
            val lowPreview = preview.lowercase()
            val found = cleanKeywords.filter { lowFull.contains(it.lowercase()) }
            val missing = cleanKeywords.filterNot { lowFull.contains(it.lowercase()) }
            val inPreview = found.count { lowPreview.contains(it.lowercase()) }
            val status = when {
                missing.isEmpty() -> CheckStatus.PASS
                found.isNotEmpty() -> CheckStatus.WARN
                else -> CheckStatus.FAIL
            }
            val detail = buildString {
                append("${found.size}/${cleanKeywords.size} present")
                if (found.isNotEmpty()) append(", $inPreview in visible window")
                if (missing.isNotEmpty()) append(". Missing: ${missing.joinToString(", ")}")
            }
            add("SEARCH TERMS", status, detail)
        }

        val fails = checks.count { it.status == CheckStatus.FAIL }
        val warns = checks.count { it.status == CheckStatus.WARN }
        val verdict = when {
            fails > 0 -> CaptionVerdict.FIX
            warns > 0 -> CaptionVerdict.REVIEW
            else -> CaptionVerdict.READY
        }
        val issues = checks.filter { it.status != CheckStatus.PASS }.map { "${it.name}: ${it.detail}" }

        return CaptionReport(
            characters = charCount,
            limit = CHAR_LIMIT,
            truncateAt = cut,
            visiblePreview = preview,
            truncated = truncated,
            firstLineChars = firstLineChars,
            hashtags = tags,
            mentions = mentions,
            links = links,
            emojiCount = emojiCount,
            asks = asks,
            checks = checks,
            verdict = verdict,
            issues = issues,
        )
    }
}

package dev.freefall.android.creator

import dev.freefall.android.creator.CreatorTextUtils.clamp
import dev.freefall.android.creator.CreatorTextUtils.findProperNonStart
import dev.freefall.android.creator.CreatorTextUtils.mean
import dev.freefall.android.creator.CreatorTextUtils.round1
import dev.freefall.android.creator.CreatorTextUtils.splitWords

enum class HookVerdict { STRONG, OK, WEAK }

data class HookCheckResult(
    val name: String,
    val score: Double,
    val detail: String,
)

data class HookMatch(
    val id: Int,
    val name: String,
    val template: String,
    val example: String,
    val onScreen: String,
    val bestFor: String,
    val trap: String,
)

data class HookReport(
    val hook: String,
    val score: Double,
    val verdict: HookVerdict,
    val checks: List<HookCheckResult>,
    val dealbreakers: List<String>,
    val matchedFormulas: List<HookMatch>,
    val weakestFactor: String?,
    val wordCount: Int,
    val charCount: Int,
    val estimatedSeconds: Double,
)

/**
 * Pure Kotlin port of `hookscore.rs` enhanced with live formula matching from `hooks.json`.
 */
class HookScorer(private val catalog: HooksCatalog = HooksCatalog.EMPTY) {
    private data class CompiledHook(val formula: HookFormula, val regex: Regex)

    private val compiledFormulas: List<CompiledHook> = run {
        val byId = catalog.hooks.associateBy { it.id }
        val order = catalog.classifyOrder.ifEmpty { catalog.hooks.map { it.id } }
        order.mapNotNull { id ->
            val f = byId[id] ?: return@mapNotNull null
            if (f.pattern.isBlank()) return@mapNotNull null
            runCatching {
                CompiledHook(f, Regex("(?i)" + normalizeRegexForJvm(f.pattern)))
            }.getOrNull()
        }
    }

    fun allFormulas(): List<HookFormula> = catalog.hooks

    fun rules(): List<String> = catalog.rules

    fun matchFormulas(text: String): List<HookMatch> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        return compiledFormulas
            .filter { it.regex.containsMatchIn(trimmed) }
            .map { (f, _) ->
                HookMatch(
                    id = f.id,
                    name = f.name,
                    template = f.template,
                    example = f.example,
                    onScreen = f.onScreen,
                    bestFor = f.bestFor,
                    trap = f.trap,
                )
            }
    }

    fun score(text: String): HookReport {
        val trimmed = text.trim()
        val words = splitWords(trimmed)
        val low = words.map { it.lowercase().trim('\'', '’') }

        // LENGTH
        val n = words.size
        val secs = round1(n / 2.75)
        val chars = trimmed.length
        var lenScore = when {
            n in 5..12 -> 100.0
            n < 5 -> clamp(100.0 - (5 - n) * 20.0)
            else -> clamp(100.0 - (n - 12) * 11.0)
        }
        if (chars > 60) lenScore -= 12.0
        lenScore = clamp(lenScore)
        val lenDetail = "$n words, $chars chars, ~${"%.1f".format(java.util.Locale.US, secs)}s spoken (want 5-12 words)"

        // SPECIFICITY
        val nums = NUM_RE.findAll(trimmed).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val propers = findProperNonStart(trimmed).toSortedSet()
        val spoken = low.filter { it in SPOKEN_NUMBERS || it in MONEY_WORDS }
        val specHits = nums.size + propers.size + spoken.size
        val specScore = if (specHits == 0) 15.0 else clamp(45.0 + specHits * 30.0)
        val foundParts = (nums.take(2) + propers.take(2) + spoken.take(2))
        val specDetail = if (foundParts.isEmpty()) {
            "0 concrete marker(s) - no number, no name, nothing checkable"
        } else {
            "$specHits concrete marker(s): ${foundParts.joinToString(", ")}"
        }

        // STAKES
        val stakeMarkers = low.filter { it in STAKES }.toSortedSet().toMutableList()
        if (PRICE_RE.containsMatchIn(trimmed)) stakeMarkers.add("a price")
        val stakesScore = when (stakeMarkers.size) {
            0 -> 20.0
            1 -> 70.0
            else -> 100.0
        }
        val stakesDetail = if (stakeMarkers.isEmpty()) {
            "0 tension marker(s) - nothing is at stake in this line"
        } else {
            "${stakeMarkers.size} tension marker(s): ${stakeMarkers.take(4).joinToString(", ")}"
        }

        // FRONTLOAD
        val (flScore, flDetail) = if (words.isEmpty()) {
            0.0 to "empty"
        } else {
            val opener = low.take(2).joinToString(" ")
            var penalty = 0.0
            var hitOpener: String? = null
            for (weak in WEAK_OPENERS) {
                if (opener.startsWith(weak) || low[0] == weak) {
                    penalty = 30.0
                    hitOpener = weak
                    break
                }
            }
            var payloadIdx: Int? = null
            for (i in low.indices) {
                val tok = low[i]
                val isNumStart = NUM_RE.find(words[i])?.range?.first == 0
                val isProp = i > 0 && findProperNonStart(" ${words[i]}").isNotEmpty()
                if (tok in STAKES || tok in SPOKEN_NUMBERS || tok in MONEY_WORDS || isNumStart || isProp) {
                    payloadIdx = i
                    break
                }
            }
            val (base, whereStr) = when {
                payloadIdx == null -> 30.0 to "no payload word anywhere in the line"
                payloadIdx <= 3 -> 100.0 to "payload at word ${payloadIdx + 1}"
                payloadIdx <= 6 -> 70.0 to "payload at word ${payloadIdx + 1}, could move forward"
                else -> 40.0 to "payload at word ${payloadIdx + 1}, too late"
            }
            val detail = if (hitOpener != null) "$whereStr; weak opener \"$hitOpener\"" else whereStr
            clamp(base - penalty) to detail
        }

        // ADDRESS
        val lowerFull = trimmed.lowercase()
        val (addrScore, addrDetail) = when {
            YOU_RE.containsMatchIn(lowerFull) -> 100.0 to "speaks to the viewer"
            low.isNotEmpty() && low[0] in IMPERATIVES -> 90.0 to "imperative opener (\"${low[0]}\")"
            FIRST_RE.containsMatchIn(lowerFull) -> 70.0 to "first person, no viewer named"
            else -> 35.0 to "third person, nobody in the room"
        }

        // DEALBREAKERS
        val flags = DEALBREAKERS.filter { (re, _) -> re.containsMatchIn(trimmed) }.map { it.second }

        val checks = listOf(
            HookCheckResult("LENGTH", round1(lenScore), lenDetail),
            HookCheckResult("SPECIFICITY", round1(specScore), specDetail),
            HookCheckResult("STAKES", round1(stakesScore), stakesDetail),
            HookCheckResult("FRONTLOAD", round1(flScore), flDetail),
            HookCheckResult("ADDRESS", round1(addrScore), addrDetail),
        )
        val rawScores = listOf(lenScore, specScore, stakesScore, flScore, addrScore)
        val minScore = rawScores.minOrNull() ?: 0.0
        val overall = clamp(mean(rawScores) * 0.6 + minScore * 0.4 - flags.size * 15.0)
        val verdict = when {
            overall >= 70.0 && minScore >= 55.0 && flags.isEmpty() -> HookVerdict.STRONG
            overall >= 50.0 -> HookVerdict.OK
            else -> HookVerdict.WEAK
        }
        val weakest = if (verdict != HookVerdict.STRONG) {
            checks.minByOrNull { it.score }?.name
        } else {
            null
        }

        return HookReport(
            hook = trimmed,
            score = round1(overall),
            verdict = verdict,
            checks = checks,
            dealbreakers = flags,
            matchedFormulas = matchFormulas(trimmed),
            weakestFactor = weakest,
            wordCount = n,
            charCount = chars,
            estimatedSeconds = secs,
        )
    }

    fun rank(lines: List<String>): List<HookReport> =
        lines.map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { score(it) }
            .sortedByDescending { it.score }

    companion object {
        private val NUM_RE = Regex(
            """(?i)\$\s?\d[\d,]*(?:\.\d+)?|\b\d[\d,]*(?:\.\d+)?\s?(?:%|k\b|x\b|hrs?\b|hours?\b|mins?\b|minutes?\b|days?\b|weeks?\b|months?\b|years?\b)?""",
        )
        private val PRICE_RE = Regex("""\$\s?\d""")
        private val YOU_RE = Regex("""\b(you|your|you're|youre|yourself)\b""")
        private val FIRST_RE = Regex("""\b(i|my|me|we|our)\b""")

        private val SPOKEN_NUMBERS = setOf(
            "zero", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
            "twelve", "fifteen", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty",
            "ninety", "hundred", "thousand", "million", "billion", "dozen", "half", "twice", "triple",
        )
        private val MONEY_WORDS = setOf(
            "dollars", "dollar", "bucks", "grand", "percent", "cents", "millionaire", "billionaire",
            "revenue", "profit", "salary", "rent",
        )
        private val STAKES = setOf(
            "stop", "never", "wrong", "mistake", "mistakes", "lost", "lose", "losing", "cost", "costs",
            "broke", "broken", "failed", "failure", "fail", "nobody", "no", "not", "don't", "dont",
            "doesn't", "didn't", "can't", "won't", "quit", "quitting", "fired", "deleted", "delete",
            "killed", "kills", "kill", "replaced", "replaces", "cut", "beat", "free", "paid", "charged",
            "hired", "saved", "first", "banned", "illegal", "worst", "hate", "hated", "wasted", "waste",
            "scam", "lie", "lied", "lying", "truth", "secret", "hidden", "stole", "stolen", "before",
            "until", "instead", "but", "except", "unless", "problem", "risk", "danger", "warning",
            "regret", "wish", "should", "shouldn't", "still", "already", "only", "without", "versus",
            "vs", "actually",
        )
        private val WEAK_OPENERS = listOf(
            "so", "ok", "okay", "hey", "hi", "hello", "guys", "yo", "alright", "welcome", "today",
            "basically", "honestly", "look", "listen", "um", "just", "let", "lets", "let's", "i wanted",
            "i want", "one of", "have you", "did you", "do you", "are you", "in this", "in today",
            "the thing", "a lot", "there is", "there are", "this is", "it is", "as a", "when it",
            "if you've", "you know",
        )
        private val IMPERATIVES = setOf(
            "stop", "steal", "copy", "delete", "try", "watch", "read", "save", "use", "build", "make",
            "write", "send", "take", "start", "quit", "never", "always", "don't", "dont", "do", "put",
            "run", "check",
        )
        private val DEALBREAKERS = listOf(
            Regex("""(?i)^\s*(?:stop scrolling|don'?t scroll)""") to
                "Opens with \"stop scrolling\". Asking for attention proves you have not earned it.",
            Regex("""(?i)\b(?:in (?:this|today'?s) (?:video|reel)|i'?m going to show you|i'?ll show you how)\b""") to
                "Video preamble. Delete it and open on the payoff.",
            Regex("""(?i)^\s*(?:hey |hi |what'?s up |welcome )""") to
                "Greeting. Nobody came to the feed to be greeted.",
            Regex("""(?:^|\s)#\w+""") to
                "Hashtag in the hook. Hashtags belong at the bottom of the caption, if anywhere.",
            Regex("""[\x{1F300}-\x{1FAFF}\x{2600}-\x{27BF}]""") to
                "Emoji in the hook. On-screen text at hook size has room for words or for an emoji, not both.",
        )

        fun fromJson(hooksJson: String): HookScorer =
            HookScorer(CreatorJson.decodeFromString(HooksCatalog.serializer(), hooksJson))
    }
}

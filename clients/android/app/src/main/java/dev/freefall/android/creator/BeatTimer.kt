package dev.freefall.android.creator

import dev.freefall.android.creator.CreatorTextUtils.countConcreteMarkers
import dev.freefall.android.creator.CreatorTextUtils.formatTokenCommas
import dev.freefall.android.creator.CreatorTextUtils.round2
import dev.freefall.android.creator.CreatorTextUtils.splitWords
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

data class BeatRow(
    val number: Int,
    val startSeconds: Double,
    val durationSeconds: Double,
    val timecode: String,
    val words: Int,
    val text: String,
    val concreteCount: Int,
    val label: String,
    val flags: List<String>,
)

data class BeatsReport(
    val wpm: Double,
    val targetSeconds: Double?,
    val totalSeconds: Double,
    val totalWords: Int,
    val targetDeltaSeconds: Double?,
    val beats: List<BeatRow>,
    val notes: List<String>,
)

/**
 * Pure Kotlin port of `beats.rs` — splits scripts into spoken beats with pacing markers and loop checks.
 */
object BeatTimer {
    const val DEFAULT_WPM: Double = 165.0
    private const val HOOK_WINDOW: Double = 3.0
    private const val MAX_BEAT: Double = 4.0
    private const val ABSTRACT_RUN: Int = 3

    private val SENT_RE = Regex("""[^.!?]+[.!?]*""")
    private val STOPWORDS = setOf(
        "the", "a", "an", "and", "or", "but", "if", "of", "to", "in", "on", "for", "with", "that",
        "this", "it", "is", "are", "was", "were", "be", "been", "you", "your", "i", "my", "me", "we",
        "our", "they", "them", "he", "she", "so", "just", "not", "no", "do", "did", "does", "have",
        "has", "had", "will", "can", "at", "as", "by", "from", "out", "up", "off", "one", "all",
    )

    fun formatTimecode(seconds: Double): String {
        val safe = seconds.coerceAtLeast(0.0)
        val m = floor(safe / 60.0).toLong()
        val s = safe - m * 60.0
        return String.format(Locale.US, "%d:%04.1f", m, s)
    }

    fun analyze(
        raw: String,
        wpm: Double = DEFAULT_WPM,
        targetSeconds: Double? = null,
    ): BeatsReport {
        val safeWpm = wpm.coerceIn(60.0, 320.0)
        val wps = safeWpm / 60.0
        val beatTexts = splitBeats(raw, wps)
        if (beatTexts.isEmpty()) {
            return BeatsReport(
                wpm = safeWpm,
                targetSeconds = targetSeconds,
                totalSeconds = 0.0,
                totalWords = 0,
                targetDeltaSeconds = targetSeconds?.let { -it },
                beats = emptyList(),
                notes = listOf("Paste a script to compute spoken duration and beat markers."),
            )
        }

        val mutableRows = mutableListOf<MutableBeatRow>()
        var clock = 0.0
        var totalWords = 0
        beatTexts.forEachIndexed { idx, text ->
            val count = splitWords(text).size
            val dur = count / wps
            totalWords += count
            mutableRows.add(
                MutableBeatRow(
                    number = idx + 1,
                    start = round2(clock),
                    dur = round2(dur),
                    words = count,
                    text = text,
                    concrete = countConcreteMarkers(text),
                ),
            )
            clock += dur
        }
        val total = clock

        for (r in mutableRows) {
            if (r.number == 1 || r.start + r.dur <= HOOK_WINDOW) {
                r.label = "HOOK"
            }
        }
        mutableRows.lastOrNull()?.let { last ->
            last.label = if (last.label != "HOOK") "CTA" else "HOOK/CTA"
        }
        val half = total / 2.0
        for (r in mutableRows) {
            if (r.label.isEmpty() && r.start <= half && half < r.start + r.dur) {
                r.label = "MID"
            }
        }

        val notes = mutableListOf<String>()
        val first = mutableRows.first()
        if (first.dur > HOOK_WINDOW) {
            val durStr = String.format(Locale.US, "%.1f", first.dur)
            first.flags.add("hook runs ${durStr}s, past the 3s mark")
            notes.add(
                "Beat 1 takes ${durStr}s to say. Cut it to ${(HOOK_WINDOW * wps).toInt()} words or fewer.",
            )
        }
        if (first.concrete == 0) {
            notes.add("Beat 1 has no number or name. Add something concrete before second 3.")
        }

        val longBeats = mutableListOf<String>()
        for (r in mutableRows) {
            if (r.dur > MAX_BEAT) {
                r.flags.add("${String.format(Locale.US, "%.1f", r.dur)}s on one beat")
                longBeats.add(r.number.toString())
            }
        }
        if (longBeats.isNotEmpty()) {
            notes.add("Beat(s) ${longBeats.joinToString(", ")} run past 4s. Split the line or cut visuals inside it.")
        }

        var run = 0
        var runStart: Int? = null
        for (r in mutableRows) {
            if (r.concrete == 0) {
                run++
                if (runStart == null) runStart = r.number
                if (run == ABSTRACT_RUN) {
                    notes.add("Beats $runStart-${r.number} have nothing concrete in them. Add a number, name, or price.")
                }
            } else {
                run = 0
                runStart = null
            }
        }

        val firstWords = splitWords(first.text).map { it.lowercase() }.filterNot { it in STOPWORDS }.toSet()
        val lastWords = splitWords(mutableRows.last().text).map { it.lowercase() }.filterNot { it in STOPWORDS }.toSet()
        val loopWords = firstWords.intersect(lastWords).sorted().take(3).map { formatTokenCommas(it) }
        if (loopWords.isNotEmpty()) {
            notes.add("Loops: the last beat repeats \"${loopWords.joinToString(", ")}\" from the hook.")
        } else {
            notes.add("No loop. Echo one keyword from beat 1 in the last beat to earn replays.")
        }

        val delta = targetSeconds?.let { round2(total - it) }
        if (targetSeconds != null && delta != null) {
            val totalStr = String.format(Locale.US, "%.1f", total)
            val targetStr = String.format(Locale.US, "%.0f", targetSeconds)
            when {
                abs(delta) <= targetSeconds * 0.1 ->
                    notes.add("Length is on target (${totalStr}s vs ${targetStr}s).")
                delta > 0.0 ->
                    notes.add("${String.format(Locale.US, "%.1f", delta)}s over target. Cut ~${(delta * wps).toInt()} words.")
                else ->
                    notes.add("${String.format(Locale.US, "%.1f", -delta)}s under target. Add ~${(-delta * wps).toInt()} words or shoot it tight.")
            }
        }

        return BeatsReport(
            wpm = safeWpm,
            targetSeconds = targetSeconds,
            totalSeconds = round2(total),
            totalWords = totalWords,
            targetDeltaSeconds = delta,
            beats = mutableRows.map { r ->
                BeatRow(
                    number = r.number,
                    startSeconds = r.start,
                    durationSeconds = r.dur,
                    timecode = formatTimecode(r.start),
                    words = r.words,
                    text = r.text,
                    concreteCount = r.concrete,
                    label = r.label,
                    flags = r.flags.toList(),
                )
            },
            notes = notes,
        )
    }

    private fun splitBeats(raw: String, wps: Double): List<String> {
        val beats = mutableListOf<String>()
        for (rawLine in raw.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (splitWords(line).size / wps <= MAX_BEAT * 1.5) {
                beats.add(line)
                continue
            }
            var buf = ""
            for (m in SENT_RE.findAll(line)) {
                val part = m.value.trim()
                if (part.isEmpty()) continue
                val candidate = if (buf.isEmpty()) part else "$buf $part"
                if (buf.isNotEmpty() && splitWords(candidate).size / wps > MAX_BEAT) {
                    beats.add(buf)
                    buf = part
                } else {
                    buf = candidate
                }
            }
            if (buf.isNotEmpty()) beats.add(buf)
        }
        return beats
    }

    private data class MutableBeatRow(
        val number: Int,
        val start: Double,
        val dur: Double,
        val words: Int,
        val text: String,
        val concrete: Int,
        var label: String = "",
        val flags: MutableList<String> = mutableListOf(),
    )
}

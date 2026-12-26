package dev.freefall.android.creator

import dev.freefall.android.creator.CreatorTextUtils.median
import dev.freefall.android.creator.CreatorTextUtils.round1
import dev.freefall.android.creator.CreatorTextUtils.round2

data class SwipeRow(
    val rank: Int,
    val label: String,
    val views: Long,
    val baseline: Long,
    val outlierMultiple: Double?,
    val hook: String,
    val hookScore: Double,
    val hookVerdict: HookVerdict,
    val formulaName: String,
)

data class SwipeReport(
    val totalItems: Int,
    val rows: List<SwipeRow>,
    val topFormulas: List<Pair<String, Int>>,
    val medianTopHookScore: Double?,
    val medianBottomHookScore: Double?,
    val unclassifiedCount: Int,
)

/**
 * Parses TSV (`label\tviews\tbaseline`, `account\tfollowers\tviews\thook`, or header TSV)
 * or simple newline hooks, and ranks outliers by multiple over baseline.
 */
class SwipeRanker(private val hookScorer: HookScorer = HookScorer()) {
    fun rank(raw: String): SwipeReport {
        val lines = raw.lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() && !it.trimStart().startsWith('#') }
            .toList()
        if (lines.isEmpty()) {
            return SwipeReport(
                totalItems = 0,
                rows = emptyList(),
                topFormulas = emptyList(),
                medianTopHookScore = null,
                medianBottomHookScore = null,
                unclassifiedCount = 0,
            )
        }

        val firstCells = lines.first().split('\t').map { it.trim().lowercase() }
        val hasHeader = firstCells.size >= 2 &&
            (firstCells.contains("views") || firstCells.contains("baseline") || firstCells.contains("hook"))
        val body = if (hasHeader) lines.drop(1) else lines

        val parsed = body.mapNotNull { line ->
            val cells = line.split('\t').map { it.trim() }
            if (hasHeader) {
                parseWithHeader(firstCells, cells)
            } else {
                parseHeuristic(cells)
            }
        }

        val sorted = parsed.sortedWith(
            compareByDescending<SwipeRow> { it.outlierMultiple ?: -1.0 }
                .thenByDescending { it.views }
                .thenByDescending { it.hookScore },
        ).mapIndexed { index, row -> row.copy(rank = index + 1) }

        if (sorted.isEmpty()) {
            return SwipeReport(
                totalItems = 0,
                rows = emptyList(),
                topFormulas = emptyList(),
                medianTopHookScore = null,
                medianBottomHookScore = null,
                unclassifiedCount = 0,
            )
        }

        val third = (sorted.size / 3).coerceAtLeast(1)
        val top = sorted.take(third)
        val bottom = sorted.takeLast(third)
        val topFormulas = top.groupingBy { it.formulaName }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }

        return SwipeReport(
            totalItems = sorted.size,
            rows = sorted,
            topFormulas = topFormulas,
            medianTopHookScore = median(top.map { it.hookScore })?.let(::round1),
            medianBottomHookScore = median(bottom.map { it.hookScore })?.let(::round1),
            unclassifiedCount = sorted.count { it.formulaName == "unclassified" },
        )
    }

    private fun parseWithHeader(header: List<String>, cells: List<String>): SwipeRow? {
        fun get(vararg names: String): String {
            for (name in names) {
                val idx = header.indexOf(name)
                if (idx >= 0 && idx < cells.size) return cells[idx]
            }
            return ""
        }
        val views = parseCount(get("views")) ?: 0L
        val baseline = parseCount(get("median"))
            ?: parseCount(get("baseline"))
            ?: parseCount(get("followers"))
            ?: 0L
        val label = get("label", "account", "title").ifBlank { get("hook").take(36) }
        val hook = get("hook").ifBlank { label }
        if (hook.isBlank() && views == 0L) return null
        return buildRow(label = label, views = views, baseline = baseline, hook = hook)
    }

    private fun parseHeuristic(cells: List<String>): SwipeRow? {
        if (cells.isEmpty() || cells.all { it.isBlank() }) return null
        return when {
            cells.size >= 4 -> {
                val account = cells[0]
                val followers = parseCount(cells[1]) ?: 0L
                val views = parseCount(cells[2]) ?: 0L
                val hook = cells.drop(3).joinToString(" ").trim()
                buildRow(label = account.ifBlank { hook.take(36) }, views = views, baseline = followers, hook = hook)
            }
            cells.size == 3 -> {
                val c1 = parseCount(cells[1])
                val c2 = parseCount(cells[2])
                if (c1 != null && c2 != null) {
                    // Format: label \t views \t baseline
                    buildRow(label = cells[0], views = c1, baseline = c2, hook = cells[0])
                } else {
                    // Format: label \t views \t hook
                    buildRow(label = cells[0], views = c1 ?: 0L, baseline = 0L, hook = cells[2])
                }
            }
            cells.size == 2 -> {
                val v = parseCount(cells[1]) ?: 0L
                buildRow(label = cells[0], views = v, baseline = 0L, hook = cells[0])
            }
            else -> {
                val line = cells[0]
                buildRow(label = line, views = 0L, baseline = 0L, hook = line)
            }
        }
    }

    private fun buildRow(label: String, views: Long, baseline: Long, hook: String): SwipeRow {
        val hookReport = hookScorer.score(hook)
        val formula = hookReport.matchedFormulas.firstOrNull()?.name ?: "unclassified"
        val multiple = if (baseline > 0L && views > 0L) round2(views.toDouble() / baseline.toDouble()) else null
        return SwipeRow(
            rank = 0,
            label = label,
            views = views,
            baseline = baseline,
            outlierMultiple = multiple,
            hook = hook,
            hookScore = hookReport.score,
            hookVerdict = hookReport.verdict,
            formulaName = formula,
        )
    }

    private fun parseCount(raw: String): Long? {
        val cleaned = raw.trim().lowercase().replace(",", "")
        if (cleaned.isEmpty()) return null
        val mult = when {
            cleaned.endsWith("m") -> 1_000_000.0
            cleaned.endsWith("k") -> 1_000.0
            else -> 1.0
        }
        val numPart = cleaned.trimEnd('k', 'm')
        val doubleVal = numPart.toDoubleOrNull()
        if (doubleVal != null) return (doubleVal * mult).toLong()
        val digits = cleaned.filter { it.isDigit() }
        return digits.toLongOrNull()
    }
}

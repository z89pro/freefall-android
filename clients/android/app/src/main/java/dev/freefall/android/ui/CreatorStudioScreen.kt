package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.freefall.android.creator.CaptionVerdict
import dev.freefall.android.creator.CheckStatus
import dev.freefall.android.creator.CreatorStudio
import dev.freefall.android.creator.HookVerdict
import dev.freefall.android.creator.HumanVerdict
import dev.freefall.android.ui.theme.FreefallColors
import kotlin.math.roundToInt

private enum class CreatorToolTab(val label: String) {
    HOOK("Hook"),
    CAPTION("Caption"),
    HUMANIZE("Humanize"),
    BEATS("Beats"),
    SWIPE("Swipe"),
    AUDIT("Audit"),
}

/**
 * 100% offline Creator Studio tab powered by `dev.freefall.android.creator.*`.
 */
@Composable
fun CreatorStudioScreen(
    studio: CreatorStudio,
    onSendToAgent: (String) -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current

    var activeTool by remember { mutableStateOf(CreatorToolTab.HOOK) }
    var copiedBanner by remember { mutableStateOf<String?>(null) }

    var hookInput by remember { mutableStateOf("I tested 4 Android AI apps in 48 hours — only 1 worked without a laptop.") }
    var captionInput by remember {
        mutableStateOf(
            "Stop paying for cloud agents just to scroll your phone.\n\nThis offline Android setup scores hooks, checks captions, and runs local commands in 0 extra MB.\n\nSave this and comment SETUP for the checklist.\n#android #ai #creator #workflow",
        )
    }
    var humanizeInput by remember {
        mutableStateOf(
            "In today\u2019s fast-paced digital landscape, leveraging cutting-edge AI tools is a game-changer\u2014unlocking seamless workflows and elevating your content to the next level.",
        )
    }
    var beatsInput by remember {
        mutableStateOf(
            "I cut my video editing time from 4 hours to 35 minutes.\nMost people blame the app, not the script.\nWrite every spoken beat under 4 seconds with one visual change.\nWhen the screen moves every 3 seconds, watch time jumps 2.1x.\nTry it on your next Reel and compare retention at 3 seconds.",
        )
    }
    var swipeInput by remember {
        mutableStateOf(
            "hook_test_a\t84000\t12000\tI replaced my laptop for 3 days with a 6GB RAM phone\n" +
                "hook_test_b\t19000\t12000\tBest productivity tips for busy creators in 2026\n" +
                "hook_test_c\t112000\t12000\tStop using 5 hashtags if your first line says nothing",
        )
    }
    var auditChecked by remember { mutableStateOf(setOf("name_field", "bio_first_line", "handle", "photo")) }

    fun copyText(text: String, label: String) {
        clipboard.setText(AnnotatedString(text))
        copiedBanner = "Copied $label"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface),
    ) {
        // Header band
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.skyBrush)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Creator Studio",
                        style = MaterialTheme.typography.headlineSmall,
                        color = if (palette.isDark) Color.White else palette.ink,
                    )
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface.copy(alpha = 0.78f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = palette.ok,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "100% offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ok,
                            )
                        }
                    }
                }
                Text(
                    text = "Scoring, linting & profile audits run offline on your phone. Heavy video rendering runs on a host Freefall brain.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (palette.isDark) Color.White.copy(alpha = 0.85f) else palette.ink2,
                )
            }
        }

        // Segmented tool chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CreatorToolTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTool == tab,
                    onClick = {
                        activeTool = tab
                        copiedBanner = null
                    },
                    label = { Text(tab.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.cardOn,
                        selectedLabelColor = palette.accentText,
                    ),
                )
            }
        }

        if (!copiedBanner.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.ok.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
            ) {
                Text(
                    text = copiedBanner.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.ok,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (activeTool) {
                CreatorToolTab.HOOK -> {
                    item {
                        val report = remember(hookInput) { studio.hookScorer.score(hookInput) }
                        val verdictColor = when (report.verdict) {
                            HookVerdict.STRONG -> palette.ok
                            HookVerdict.OK -> palette.warn
                            HookVerdict.WEAK -> palette.danger
                        }
                        ToolInputCard(
                            label = "Opening hook (spoken first 3 seconds)",
                            value = hookInput,
                            onValueChange = { hookInput = it },
                            minLines = 3,
                            onLoadSample = {
                                hookInput = "3 settings I turned off to double my Android battery in 10 minutes."
                            },
                            onCopy = { copyText(hookInput, "hook") },
                            onSend = { onSendToAgent("Improve this Reel hook (current score ${report.score.roundToInt()}/100): $hookInput") },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        ScoreHeroCard(
                            title = "Hook Score",
                            scoreText = "${report.score.roundToInt()}/100",
                            verdict = report.verdict.name,
                            verdictColor = verdictColor,
                            subtitle = "${report.wordCount} words · ~${report.estimatedSeconds}s spoken" +
                                (report.weakestFactor?.let { " · Weakest: $it" } ?: ""),
                        )
                        if (report.dealbreakers.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.dangerContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("Dealbreakers", style = MaterialTheme.typography.labelLarge, color = palette.danger)
                                    report.dealbreakers.forEach { d ->
                                        Text("• $d", style = MaterialTheme.typography.bodySmall, color = palette.danger)
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        FactorCard(
                            title = "Factor Breakdown",
                            rows = report.checks.map { Triple(it.name, "${it.score.roundToInt()}", it.detail) },
                        )
                        if (report.matchedFormulas.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("Matched Formulas (hooks.json)", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                                    report.matchedFormulas.take(3).forEach { match ->
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "#${match.id} ${match.name}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = palette.accentText,
                                            )
                                            Text(
                                                text = match.template,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.ink,
                                            )
                                            if (match.bestFor.isNotBlank()) {
                                                Text(
                                                    text = "Best for: ${match.bestFor}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.ink2,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                CreatorToolTab.CAPTION -> {
                    item {
                        val report = remember(captionInput) { studio.captionLinter.lint(captionInput) }
                        val verdictColor = when (report.verdict) {
                            CaptionVerdict.READY -> palette.ok
                            CaptionVerdict.REVIEW -> palette.warn
                            CaptionVerdict.FIX -> palette.danger
                        }
                        ToolInputCard(
                            label = "Instagram caption",
                            value = captionInput,
                            onValueChange = { captionInput = it },
                            minLines = 5,
                            onLoadSample = {
                                captionInput = "Most Reels lose 60% of viewers before second 2.\n\nKeep line 1 under 125 chars and cap hashtags at 5.\n\nComment CHECK for the template.\n#reels #creator #copywriting"
                            },
                            onCopy = { copyText(captionInput, "caption") },
                            onSend = { onSendToAgent("Polish this caption (verdict ${report.verdict.name}, ${report.hashtags.size} tags): $captionInput") },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        ScoreHeroCard(
                            title = "Caption Lint",
                            scoreText = "${report.characters}/${report.limit}",
                            verdict = report.verdict.name,
                            verdictColor = verdictColor,
                            subtitle = "Line 1: ${report.firstLineChars} chars · ${report.hashtags.size}/5 hashtags · ${report.asks.size} CTA",
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        // 125-char truncation preview box
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.cardOn,
                            border = BorderStroke(1.dp, palette.action.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "125-char \"...more\" preview",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accentText,
                                    )
                                    Text(
                                        text = if (report.truncated) "Truncated" else "Fits fully",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (report.truncated) palette.warn else palette.ok,
                                    )
                                }
                                Text(
                                    text = report.visiblePreview + if (report.truncated) "… more" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.ink,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Checks", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                                report.checks.forEach { chk ->
                                    val c = when (chk.status) {
                                        CheckStatus.PASS -> palette.ok
                                        CheckStatus.WARN -> palette.warn
                                        CheckStatus.FAIL -> palette.danger
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(chk.name, style = MaterialTheme.typography.labelLarge, color = palette.ink)
                                            Text(chk.detail, style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                                        }
                                        Text(
                                            text = chk.status.name,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = c,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (report.issues.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.warn.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("Actionable Fixes", style = MaterialTheme.typography.labelLarge, color = palette.warn)
                                    report.issues.forEach { issue ->
                                        Text("• $issue", style = MaterialTheme.typography.bodySmall, color = palette.ink)
                                    }
                                }
                            }
                        }
                    }
                }

                CreatorToolTab.HUMANIZE -> {
                    item {
                        val result = remember(humanizeInput) { studio.humanizer.humanize(humanizeInput) }
                        val after = result.reportAfter
                        val verdictColor = when (after.verdict) {
                            HumanVerdict.PASS -> palette.ok
                            HumanVerdict.REVIEW -> palette.warn
                            HumanVerdict.FLAGGED -> palette.danger
                        }
                        ToolInputCard(
                            label = "Draft text (strips AI slop & invisible chars)",
                            value = humanizeInput,
                            onValueChange = { humanizeInput = it },
                            minLines = 4,
                            onLoadSample = {
                                humanizeInput = "Unlock seamless synergy\u200B in today\u2019s evolving landscape\u2014delve into this transformative, game-changing framework."
                            },
                            onCopy = { copyText(result.cleanedText, "humanized text") },
                            onSend = { onSendToAgent("Rewrite this naturally in short punchy lines: ${result.cleanedText}") },
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { copyText(result.cleanedText, "humanized text") },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.action,
                                contentColor = palette.actionText,
                            ),
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Humanize & Copy (${result.artifactsRemoved} cleaned)")
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        ScoreHeroCard(
                            title = "Human Score",
                            scoreText = "${result.reportBefore.score.roundToInt()} → ${after.score.roundToInt()}",
                            verdict = after.verdict.name,
                            verdictColor = verdictColor,
                            subtitle = "Slop density: ${after.slopDensityPer100}/100 words · ${result.artifactsRemoved} artifacts removed",
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("Cleaned Output", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                                Text(result.cleanedText, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
                            }
                        }
                        if (result.reportBefore.matchedTerms.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("Detected Slop Terms", style = MaterialTheme.typography.labelLarge, color = palette.warn)
                                    Text(
                                        text = result.reportBefore.matchedTerms.joinToString(", "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.ink2,
                                    )
                                }
                            }
                        }
                    }
                }

                CreatorToolTab.BEATS -> {
                    item {
                        val report = remember(beatsInput) { studio.beatTimer.analyze(beatsInput, wpm = 165.0, targetSeconds = 30.0) }
                        ToolInputCard(
                            label = "Script lines (one beat per line, 165 WPM)",
                            value = beatsInput,
                            onValueChange = { beatsInput = it },
                            minLines = 5,
                            onLoadSample = {
                                beatsInput = "Stop wasting 3 hours writing captions.\nUse this 4-step phone script instead.\nBeat 1 hooks with a concrete number.\nBeat 2 shows the exact mistake.\nBeat 3 gives the 10-second fix.\nBeat 4 loops right back to line 1."
                            },
                            onCopy = {
                                val formatted = report.beats.joinToString("\n") { "${it.timecode}  ${it.text}" }
                                copyText(formatted, "timed beats")
                            },
                            onSend = { onSendToAgent("Tighten this script into punchy 3-second beats:\n$beatsInput") },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        ScoreHeroCard(
                            title = "Total Duration",
                            scoreText = "${report.totalSeconds}s",
                            verdict = if (report.totalSeconds <= 30.0) "READY" else "REVIEW",
                            verdictColor = if (report.totalSeconds <= 30.0) palette.ok else palette.warn,
                            subtitle = "${report.totalWords} words · ${report.beats.size} beats · Target delta: ${report.targetDeltaSeconds ?: 0.0}s",
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("Beat Timeline", style = MaterialTheme.typography.titleSmall, color = palette.ink)
                                report.beats.forEach { beat ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = palette.cardOn,
                                        ) {
                                            Text(
                                                text = beat.timecode,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = palette.accentText,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(beat.text, style = MaterialTheme.typography.bodySmall, color = palette.ink)
                                            Text(
                                                text = "${beat.label} · ${beat.words}w · ${beat.durationSeconds}s" +
                                                    if (beat.flags.isNotEmpty()) " · ${beat.flags.joinToString()}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (beat.flags.isNotEmpty()) palette.warn else palette.ink2,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                CreatorToolTab.SWIPE -> {
                    item {
                        val report = remember(swipeInput) { studio.swipeRanker.rank(swipeInput) }
                        ToolInputCard(
                            label = "Swipe items (label\\tviews\\tbaseline[\\thook] or plain hooks)",
                            value = swipeInput,
                            onValueChange = { swipeInput = it },
                            minLines = 4,
                            onLoadSample = {
                                swipeInput = "reel_a\t92000\t10000\t3 Android tricks I stopped hiding\n" +
                                    "reel_b\t14000\t10000\tMorning routine vlog\n" +
                                    "reel_c\t155000\t10000\tI deleted every paid app for 1 week"
                            },
                            onCopy = {
                                val text = report.rows.joinToString("\n") {
                                    "#${it.rank} ${it.outlierMultiple?.let { m -> "${m}x" } ?: "-"} ${it.label} (hook ${it.hookScore.roundToInt()})"
                                }
                                copyText(text, "ranked swipe table")
                            },
                            onSend = {
                                val top = report.rows.firstOrNull()
                                onSendToAgent("Analyze why this outlier worked and draft 3 variations: ${top?.hook ?: swipeInput}")
                            },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        ScoreHeroCard(
                            title = "Outliers Ranked",
                            scoreText = "${report.totalItems}",
                            verdict = if (report.totalItems > 0) "READY" else "REVIEW",
                            verdictColor = palette.ok,
                            subtitle = "Top median hook: ${report.medianTopHookScore?.roundToInt() ?: "-"} · Bottom: ${report.medianBottomHookScore?.roundToInt() ?: "-"}",
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            report.rows.forEach { row ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.card,
                                    border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = palette.cardOn,
                                        ) {
                                            Text(
                                                text = row.outlierMultiple?.let { "${it}x" } ?: "#${row.rank}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = palette.accentText,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = row.hook.ifBlank { row.label },
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                                color = palette.ink,
                                            )
                                            Text(
                                                text = "${row.views} views (base ${row.baseline}) · Hook ${row.hookScore.roundToInt()} · ${row.formulaName}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.ink2,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                CreatorToolTab.AUDIT -> {
                    item {
                        val score = studio.profileRubric.scoreFor(auditChecked)
                        val grade = studio.profileRubric.gradeFor(score)
                        val gradeColor = when {
                            score >= 85 -> palette.ok
                            score >= 65 -> palette.ok
                            score >= 45 -> palette.warn
                            else -> palette.danger
                        }
                        ScoreHeroCard(
                            title = "Profile Audit Rubric",
                            scoreText = "$score/${studio.profileRubric.totalPoints}",
                            verdict = grade.uppercase(),
                            verdictColor = gradeColor,
                            subtitle = "${auditChecked.size}/${studio.profileRubric.items.size} checkpoints met",
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (score.toFloat() / studio.profileRubric.totalPoints.coerceAtLeast(1)).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = gradeColor,
                            trackColor = palette.line.copy(alpha = 0.4f),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        studio.profileRubric.sections.forEach { section ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(section.title, style = MaterialTheme.typography.titleSmall, color = palette.ink)
                                        Text("${section.maxPoints} pts", style = MaterialTheme.typography.labelMedium, color = palette.accentText)
                                    }
                                    section.items.forEach { item ->
                                        val checked = item.id in auditChecked
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    auditChecked = if (checked) auditChecked - item.id else auditChecked + item.id
                                                }
                                                .padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                                contentDescription = null,
                                                tint = if (checked) palette.ok else palette.ink2,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "${item.title} (+${item.points})",
                                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = palette.ink,
                                                )
                                                Text(
                                                    text = item.fullMarks,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.ink2,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val missing = studio.profileRubric.items
                                    .filter { it.id !in auditChecked }
                                    .joinToString(", ") { it.title }
                                onSendToAgent("Audit my Instagram profile (score $score/100). Missing: $missing")
                            },
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, palette.line),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.accentText)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Send Audit Gaps to Agent", color = palette.ink)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolInputCard(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    minLines: Int,
    onLoadSample: () -> Unit,
    onCopy: () -> Unit,
    onSend: () -> Unit,
) {
    val palette = FreefallColors.palette
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            minLines = minLines,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = palette.action,
                unfocusedBorderColor = palette.line,
                focusedContainerColor = palette.card,
                unfocusedContainerColor = palette.card,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onLoadSample,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.ink2)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Sample", color = palette.ink2, style = MaterialTheme.typography.labelMedium)
            }
            TextButton(
                onClick = onCopy,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.ink)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Copy", color = palette.ink, style = MaterialTheme.typography.labelMedium)
            }
            Spacer(modifier = Modifier.weight(1f))
            OutlinedButton(
                onClick = onSend,
                border = BorderStroke(1.dp, palette.action.copy(alpha = 0.5f)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.accentText)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Send to Agent", color = palette.accentText, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ScoreHeroCard(
    title: String,
    scoreText: String,
    verdict: String,
    verdictColor: Color,
    subtitle: String,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.card,
        border = BorderStroke(1.dp, verdictColor.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = palette.ink2)
                Text(
                    text = scoreText,
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.ink,
                )
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.ink2)
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = verdictColor.copy(alpha = 0.14f),
            ) {
                Text(
                    text = verdict,
                    style = MaterialTheme.typography.labelLarge,
                    color = verdictColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun FactorCard(
    title: String,
    rows: List<Triple<String, String, String>>,
) {
    val palette = FreefallColors.palette
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = palette.ink)
            rows.forEach { (name, score, detail) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.labelLarge, color = palette.ink)
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = palette.ink2)
                    }
                    Text(
                        text = score,
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accentText,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

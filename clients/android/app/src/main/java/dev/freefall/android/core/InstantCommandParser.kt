package dev.freefall.android.core

/**
 * Result of parsing an everyday phone command locally with zero network and 0 MB extra model RAM.
 */
data class InstantCommand(
    val commandLine: String,
    val action: AxAction,
    val summary: String,
    val targetElementNumber: Int? = null,
    val isReadScreen: Boolean = false,
)

/**
 * Deterministic <5 ms offline command parser supporting English and Hinglish everyday phone actions.
 * Always route returned [InstantCommand.commandLine] through [CommandGuard] before execution.
 */
object InstantCommandParser {
    private val TAP_NUM_RE = Regex("""^(?:tap|click|press|open|daba(?:o|ye)?)\s+#?(\d+)$""", RegexOption.IGNORE_CASE)
    private val TYPE_RE = Regex("""^(?:type|enter|write|likh(?:o)?)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val READ_RE = Regex("""^(?:read(?:\s+the)?\s+screen|what'?s\s+on(?:\s+the)?\s+screen|screen\s+padh(?:o)?|describe\s+screen)$""", RegexOption.IGNORE_CASE)

    fun parse(rawInput: String): InstantCommand? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase().replace(Regex("""[.!?]+$"""), "").trim()

        // Scroll actions
        when (lower) {
            "scroll down", "swipe down", "neeche scroll", "neeche jao", "niche jao", "niche scroll" ->
                return InstantCommand("scroll 0 600", AxAction.Scroll(0, 600), "Scroll down")
            "scroll up", "swipe up", "upar scroll", "upar jao", "oopar jao" ->
                return InstantCommand("scroll 0 -600", AxAction.Scroll(0, -600), "Scroll up")
            "scroll right", "swipe right" ->
                return InstantCommand("scroll 500 0", AxAction.Scroll(500, 0), "Scroll right")
            "scroll left", "swipe left" ->
                return InstantCommand("scroll -500 0", AxAction.Scroll(-500, 0), "Scroll left")
        }

        // System navigation
        when (lower) {
            "go back", "back", "peeche", "peeche jao", "piche", "piche jao", "wapas jao", "waapas jao" ->
                return InstantCommand("back", AxAction.Back, "Go back")
            "go home", "home", "home screen", "home pe jao", "home par jao" ->
                return InstantCommand("home", AxAction.Home, "Go home")
            "recent apps", "recents", "app switch", "switch app", "open recents", "recent dikhao" ->
                return InstantCommand("app_switch", AxAction.AppSwitch, "Open recent apps")
        }

        // Read screen
        if (READ_RE.matches(lower)) {
            return InstantCommand("highlight Screen elements", AxAction.Focus, "Read visible screen elements", isReadScreen = true)
        }

        // Tap / click #N
        TAP_NUM_RE.matchEntire(trimmed.trimEnd('.', '!', '?'))?.let { match ->
            val n = match.groupValues[1].toIntOrNull()
            if (n != null && n > 0) {
                return InstantCommand(
                    commandLine = "press #$n",
                    action = AxAction.Click,
                    summary = "Tap element #$n",
                    targetElementNumber = n,
                )
            }
        }

        // Open <app> (checked after TAP_NUM_RE so "open #3" taps element #3)
        val openMatch = Regex("""^(?:open|launch|start)\s+(.+)$""", RegexOption.IGNORE_CASE).matchEntire(trimmed.trimEnd('.', '!', '?'))
            ?: Regex("""^(.+?)\s+(?:kholo|khol\s+do|open\s+karo|chalao|chala\s+do)$""", RegexOption.IGNORE_CASE).matchEntire(trimmed.trimEnd('.', '!', '?'))
        openMatch?.let { match ->
            val rawName = match.groupValues[1].trim().trim('"', '\'')
            if (rawName.isNotEmpty() && !rawName.startsWith("#") && rawName.all { !it.isDigit() || rawName.any(Char::isLetter) }) {
                return InstantCommand(
                    commandLine = "open $rawName",
                    action = AxAction.OpenApp(rawName),
                    summary = "Open $rawName",
                )
            }
        }

        // Type <text>
        TYPE_RE.matchEntire(trimmed)?.let { match ->
            var text = match.groupValues[1].trim()
            if (text.length >= 2 &&
                ((text.startsWith("\"") && text.endsWith("\"")) || (text.startsWith("'") && text.endsWith("'")))
            ) {
                text = text.substring(1, text.length - 1)
            }
            if (text.isNotEmpty()) {
                val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"")
                return InstantCommand(
                    commandLine = "type \"$escaped\"",
                    action = AxAction.SetText(text),
                    summary = "Type \"$text\"",
                )
            }
        }

        return null
    }
}

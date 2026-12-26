package dev.freefall.android.core

import dev.freefall.android.protocol.Mode

/**
 * Decision produced by [CommandGuard] before any command line can touch the device.
 */
sealed class GuardDecision {
    /** Dry-run mode: record the planned line without posting any input. */
    data class PlanDryRun(val planned: List<String>) : GuardDecision()

    /** Drawing/overlay lines are allowed in every mode (including Guide) and never post input. */
    data object AllowOverlay : GuardDecision()

    /** Background mode: execute strictly via Android AccessibilityNodeInfo actions. */
    data object AllowAccessibility : GuardDecision()

    /** Drive mode (with explicit consent): gesture dispatch is permitted. */
    data object AllowGesture : GuardDecision()

    /** Command refused client-side; send this error code back to the brain. */
    data class Refuse(val errorCode: String, val reason: String) : GuardDecision()
}

/**
 * Default policy when no UI is available to answer a `confirm.request`.
 */
enum class ConfirmPolicy {
    DENY,
    APPROVE,
    ;

    companion object {
        val DEFAULT: ConfirmPolicy = DENY
    }
}

/**
 * Client-side safety gate mirroring `clients/core/src/safety.rs`.
 *
 * Invariants:
 * - `dry-run` plans only and never executes input.
 * - `guide` refuses every acting command client-side (defense in depth).
 * - `background` uses accessibility actions only and requires a bound target app.
 * - `drive` requires explicit user consent.
 * - Overlay drawing lines never post input and are permitted in all modes.
 */
object CommandGuard {
    private val OVERLAY_VERBS: Set<String> = setOf(
        "box", "highlight", "circle", "ellipse", "line", "arrow", "stroke",
        "step", "label", "card", "text", "pen", "marker", "erase", "clear",
        "answer", "point",
    )

    fun isOverlayCommand(line: String): Boolean {
        val verb = line.trim().substringBefore(' ').lowercase()
        return verb in OVERLAY_VERBS
    }

    fun checkCommand(
        sessionMode: Mode,
        cmdMode: Mode?,
        line: String,
        driveConsent: Boolean,
        targetBound: Boolean,
    ): GuardDecision {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            return GuardDecision.Refuse("bad_command", "empty command line")
        }
        if (isOverlayCommand(trimmed)) {
            return GuardDecision.AllowOverlay
        }
        if (cmdMode != null && cmdMode != sessionMode) {
            return GuardDecision.Refuse(
                errorCode = "bad_command",
                reason = "mode ${cmdMode.wireName} in a ${sessionMode.wireName} session",
            )
        }
        return when (sessionMode) {
            Mode.DRY_RUN -> GuardDecision.PlanDryRun(planned = listOf(trimmed))
            Mode.GUIDE -> GuardDecision.Refuse(
                errorCode = "bad_command",
                reason = "guide mode never acts",
            )
            Mode.BACKGROUND -> {
                if (!targetBound) {
                    GuardDecision.Refuse(
                        errorCode = "no_target_app",
                        reason = "background mode requires a bound target app package",
                    )
                } else {
                    GuardDecision.AllowAccessibility
                }
            }
            Mode.DRIVE -> {
                if (!driveConsent) {
                    GuardDecision.Refuse(
                        errorCode = "bad_command",
                        reason = "drive mode requires explicit user consent",
                    )
                } else {
                    GuardDecision.AllowGesture
                }
            }
        }
    }
}

/**
 * Latching kill switch for emergency stop (button tap or double-press within window).
 */
class KillSwitch(private val doublePressWindowMs: Long = 1000L) {
    private var lastTriggerPressMs: Long? = null
    var stoppedReason: String? = null
        private set

    val isStopped: Boolean
        get() = stoppedReason != null

    fun onDoublePressCandidate(nowMs: Long, reason: String = "Stopped by double-press"): Boolean {
        val prev = lastTriggerPressMs
        if (prev != null && nowMs - prev in 0..doublePressWindowMs) {
            trigger(reason)
            lastTriggerPressMs = null
            return true
        }
        lastTriggerPressMs = nowMs
        return false
    }

    fun trigger(reason: String) {
        if (stoppedReason == null) {
            stoppedReason = reason
        }
    }

    fun reset() {
        stoppedReason = null
        lastTriggerPressMs = null
    }
}

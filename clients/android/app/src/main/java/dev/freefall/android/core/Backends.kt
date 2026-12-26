package dev.freefall.android.core

import dev.freefall.android.protocol.AxElement
import dev.freefall.android.protocol.Mode

/**
 * Display snapshot reported in `session.create`.
 */
data class DisplaySnapshot(
    val id: Long = 1L,
    val widthPx: Int,
    val heightPx: Int,
    val density: Double = 1.0,
) {
    val widthPt: Double
        get() = if (density > 0.0) widthPx / density else widthPx.toDouble()

    val heightPt: Double
        get() = if (density > 0.0) heightPx / density else heightPx.toDouble()
}

/**
 * Encoded JPEG screen frame produced by a [ScreenCaptureBackend].
 */
data class CapturedFrame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val capturedAtSec: Double,
    val changedRect: List<Int>? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedFrame) return false
        return width == other.width &&
            height == other.height &&
            capturedAtSec == other.capturedAtSec &&
            changedRect == other.changedRect &&
            jpeg.contentEquals(other.jpeg)
    }

    override fun hashCode(): Int {
        var result = jpeg.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + capturedAtSec.hashCode()
        result = 31 * result + (changedRect?.hashCode() ?: 0)
        return result
    }
}

/**
 * OS-neutral actions supported by the Android Accessibility backend.
 */
sealed class AxAction {
    data object Click : AxAction()
    data object Focus : AxAction()
    data class SetText(val text: String) : AxAction()
    data class Scroll(val dx: Int, val dy: Int) : AxAction()
    data object Back : AxAction()
    data object Home : AxAction()
    data object AppSwitch : AxAction()
    data class OpenApp(val appName: String) : AxAction()
    data class TapAt(val x: Float, val y: Float) : AxAction()
}

/**
 * Result of executing an [AxAction] via accessibility APIs or gestures.
 */
data class AxActionResult(
    val ok: Boolean,
    val via: String,
    val error: String? = null,
)

/**
 * Abstraction over Android's `AccessibilityService` for tree reads and actions.
 */
interface AccessibilityBackend {
    val isAvailable: Boolean
    fun frontmostPackage(): String?
    fun frontmostLabel(): String?
    fun readTree(frameWidth: Int, frameHeight: Int, targetPackage: String?): List<RawAxNode>
    fun performAccessibilityAction(
        element: AxElement?,
        action: AxAction,
        targetPackage: String?,
    ): AxActionResult

    fun performGesture(
        action: AxAction,
        mode: Mode,
        driveConsent: Boolean,
    ): AxActionResult
}

/**
 * Abstraction over Android's `MediaProjection` screen capture pipeline.
 */
interface ScreenCaptureBackend {
    val isCapturing: Boolean
    fun displayInfo(): DisplaySnapshot
    suspend fun start(settings: AgentSettings, onFrame: (CapturedFrame) -> Unit)
    fun stop()
}

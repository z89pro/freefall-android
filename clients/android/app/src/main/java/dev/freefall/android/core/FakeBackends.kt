package dev.freefall.android.core

import dev.freefall.android.protocol.AxElement
import dev.freefall.android.protocol.Mode

/**
 * In-memory fake accessibility backend for offline demos and JVM unit tests.
 * Includes a password node with a secret descendant so privacy filtering can be verified.
 */
class FakeAccessibilityBackend(
    var packageName: String = "dev.freefall.demo",
    var appLabel: String = "Freefall Demo",
    var nodes: List<RawAxNode> = defaultDemoTree(packageName),
) : AccessibilityBackend {
    val performedActions: MutableList<Pair<AxElement?, AxAction>> = mutableListOf()
    val performedGestures: MutableList<AxAction> = mutableListOf()

    override val isAvailable: Boolean = true

    override fun frontmostPackage(): String = packageName

    override fun frontmostLabel(): String = appLabel

    override fun readTree(frameWidth: Int, frameHeight: Int, targetPackage: String?): List<RawAxNode> =
        if (targetPackage != null && targetPackage != packageName) emptyList() else nodes

    override fun performAccessibilityAction(
        element: AxElement?,
        action: AxAction,
        targetPackage: String?,
    ): AxActionResult {
        if (targetPackage != null && targetPackage != packageName) {
            return AxActionResult(ok = false, via = "ax-press", error = "off_target_window")
        }
        performedActions.add(element to action)
        val via = when (action) {
            AxAction.Click -> "ax-press"
            AxAction.Focus -> "ax-focus"
            is AxAction.SetText -> "ax-insert"
            is AxAction.OpenApp -> "app-launch"
            else -> "ax-press"
        }
        return AxActionResult(ok = true, via = via)
    }

    override fun performGesture(
        action: AxAction,
        mode: Mode,
        driveConsent: Boolean,
    ): AxActionResult {
        if (mode != Mode.DRIVE) {
            return AxActionResult(ok = false, via = "noop", error = "bad_command: gestures require drive mode")
        }
        if (!driveConsent) {
            return AxActionResult(ok = false, via = "noop", error = "bad_command: drive needs consent")
        }
        performedGestures.add(action)
        return AxActionResult(ok = true, via = "hid-events")
    }

    companion object {
        fun defaultDemoTree(pkg: String = "dev.freefall.demo"): List<RawAxNode> = listOf(
            RawAxNode(
                role = "group",
                packageName = pkg,
                x = 0,
                y = 0,
                w = 1080,
                h = 2400,
                children = listOf(
                    RawAxNode(
                        role = "text",
                        title = "Demo Inbox",
                        packageName = pkg,
                        x = 48,
                        y = 120,
                        w = 400,
                        h = 72,
                    ),
                    RawAxNode(
                        role = "field",
                        placeholder = "Search messages",
                        id = "search_input",
                        packageName = pkg,
                        x = 48,
                        y = 220,
                        w = 984,
                        h = 120,
                    ),
                    RawAxNode(
                        role = "field",
                        title = "Password",
                        value = "top-secret-password",
                        isPassword = true,
                        packageName = pkg,
                        x = 48,
                        y = 380,
                        w = 984,
                        h = 120,
                        children = listOf(
                            RawAxNode(
                                role = "text",
                                title = "secret-descendant",
                                packageName = pkg,
                                x = 60,
                                y = 400,
                                w = 300,
                                h = 40,
                            ),
                        ),
                    ),
                    RawAxNode(
                        role = "button",
                        title = "Send",
                        id = "send_btn",
                        packageName = pkg,
                        x = 760,
                        y = 560,
                        w = 272,
                        h = 112,
                    ),
                ),
            ),
        )
    }
}

/**
 * In-memory fake capture backend emitting a minimal valid JPEG byte header for offline demos and tests.
 */
class FakeScreenCaptureBackend(
    private val display: DisplaySnapshot = DisplaySnapshot(id = 1L, widthPx = 1080, heightPx = 2400, density = 2.75),
) : ScreenCaptureBackend {
    @Volatile
    override var isCapturing: Boolean = false
        private set

    var emittedFrames: Int = 0
        private set

    override fun displayInfo(): DisplaySnapshot = display

    override suspend fun start(settings: AgentSettings, onFrame: (CapturedFrame) -> Unit) {
        isCapturing = true
        val dims = FrameChangeGate.wholeFactorDownscale(display.widthPx, display.heightPx, settings.maxFrameWidth)
        emittedFrames++
        onFrame(
            CapturedFrame(
                jpeg = MINIMAL_JPEG,
                width = dims.width,
                height = dims.height,
                capturedAtSec = 0.0,
                changedRect = emptyList(),
            ),
        )
    }

    override fun stop() {
        isCapturing = false
    }

    companion object {
        /** Minimal JPEG SOI/EOI placeholder payload for offline tests and demos. */
        val MINIMAL_JPEG: ByteArray = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
            0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
            0xFF.toByte(), 0xD9.toByte(),
        )
    }
}

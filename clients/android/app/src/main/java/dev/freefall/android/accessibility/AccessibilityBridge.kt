package dev.freefall.android.accessibility

import dev.freefall.android.core.AccessibilityBackend
import dev.freefall.android.core.AxAction
import dev.freefall.android.core.AxActionResult
import dev.freefall.android.core.RawAxNode
import dev.freefall.android.protocol.AxElement
import dev.freefall.android.protocol.Mode

/**
 * Bridges [FreefallAccessibilityService] into the pure JVM [AccessibilityBackend] contract
 * with graceful fallback when the service is disabled.
 */
class AccessibilityBridge(
    private val serviceProvider: () -> FreefallAccessibilityService? = { FreefallAccessibilityService.instance },
) : AccessibilityBackend {

    override val isAvailable: Boolean
        get() = serviceProvider() != null

    override fun frontmostPackage(): String? = serviceProvider()?.currentPackageName()

    override fun frontmostLabel(): String? = serviceProvider()?.currentAppLabel()

    override fun readTree(
        frameWidth: Int,
        frameHeight: Int,
        targetPackage: String?,
    ): List<RawAxNode> {
        val service = serviceProvider() ?: return emptyList()
        return service.readFilteredTree(frameWidth, frameHeight, targetPackage)
    }

    override fun performAccessibilityAction(
        element: AxElement?,
        action: AxAction,
        targetPackage: String?,
    ): AxActionResult {
        val service = serviceProvider()
            ?: return AxActionResult(
                ok = false,
                via = "accessibility",
                error = "accessibility_service_disabled",
            )
        return service.executeAccessibilityAction(element, action, targetPackage)
    }

    override fun performGesture(
        action: AxAction,
        mode: Mode,
        driveConsent: Boolean,
    ): AxActionResult {
        if (mode == Mode.GUIDE) {
            return AxActionResult(ok = false, via = "guide", error = "guide_mode_refuses_actions")
        }
        if (mode != Mode.DRIVE) {
            return AxActionResult(ok = false, via = "gesture", error = "drive_mode_required")
        }
        if (!driveConsent) {
            return AxActionResult(ok = false, via = "gesture", error = "drive_consent_required")
        }
        val service = serviceProvider()
            ?: return AxActionResult(
                ok = false,
                via = "gesture",
                error = "accessibility_service_disabled",
            )
        return service.executeGesture(action, mode, driveConsent)
    }
}

package dev.freefall.android.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.freefall.android.core.AxAction
import dev.freefall.android.core.AxActionResult
import dev.freefall.android.core.AxPrivacyFilter
import dev.freefall.android.core.RawAxNode
import dev.freefall.android.protocol.AxElement
import dev.freefall.android.protocol.Mode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Android AccessibilityService implementation for Freefall.
 *
 * Privacy and safety invariants:
 * - Never reads values, text, descriptions, hints, or descendants of password/sensitive fields.
 * - Enforces optional Private mode package scoping (`targetPackage`).
 * - Background mode uses `AccessibilityNodeInfo.performAction` only (no coordinate gestures).
 * - Drive mode uses `dispatchGesture` ONLY when `mode == Mode.DRIVE && driveConsent`.
 * - Guide mode refuses every acting command client-side.
 */
class FreefallAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastPackageName: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()?.takeIf { it.isNotBlank() }
        if (pkg != null && pkg != packageName) {
            lastPackageName = pkg
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    fun currentPackageName(): String? {
        val rootPkg = safeRoot()?.packageName?.toString()?.takeIf { it.isNotBlank() }
        return rootPkg ?: lastPackageName
    }

    fun currentAppLabel(): String? {
        val pkg = currentPackageName() ?: return null
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    fun readFilteredTree(
        frameWidth: Int,
        frameHeight: Int,
        targetPackage: String?,
    ): List<RawAxNode> {
        val root = safeRoot() ?: return emptyList()
        val rootPkg = root.packageName?.toString()
        if (targetPackage != null && rootPkg != null && rootPkg != targetPackage) {
            return emptyList()
        }
        val dm = resources.displayMetrics
        val scaleX = if (dm.widthPixels > 0) frameWidth.toFloat() / dm.widthPixels else 1f
        val scaleY = if (dm.heightPixels > 0) frameHeight.toFloat() / dm.heightPixels else 1f
        val node = convertNode(
            node = root,
            scaleX = scaleX,
            scaleY = scaleY,
            targetPackage = targetPackage,
            depth = 0,
        )
        return listOfNotNull(node)
    }

    fun executeAccessibilityAction(
        element: AxElement?,
        action: AxAction,
        targetPackage: String?,
    ): AxActionResult {
        when (action) {
            AxAction.Back -> {
                val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                return AxActionResult(ok = ok, via = "ax-global", error = if (ok) null else "global_back_failed")
            }
            AxAction.Home -> {
                val ok = performGlobalAction(GLOBAL_ACTION_HOME)
                return AxActionResult(ok = ok, via = "ax-global", error = if (ok) null else "global_home_failed")
            }
            AxAction.AppSwitch -> {
                val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
                return AxActionResult(ok = ok, via = "ax-global", error = if (ok) null else "global_recents_failed")
            }
            is AxAction.OpenApp -> {
                return launchAppByName(action.appName)
            }
            is AxAction.TapAt -> {
                return AxActionResult(
                    ok = false,
                    via = "ax-refused",
                    error = "background_mode_disallows_coordinate_tap",
                )
            }
            else -> Unit
        }

        val root = safeRoot()
            ?: return AxActionResult(ok = false, via = "accessibility", error = "no_active_window")

        val activePkg = root.packageName?.toString()
        if (targetPackage != null && activePkg != null && activePkg != targetPackage) {
            return AxActionResult(ok = false, via = "accessibility", error = "off_target_window")
        }

        return when (action) {
            AxAction.Click -> {
                val target = findTargetNode(root, element, targetPackage)
                    ?: return AxActionResult(ok = false, via = "ax-press", error = "stale_target")
                if (isSensitiveNode(target)) {
                    return AxActionResult(ok = false, via = "ax-press", error = "secure_field_refused")
                }
                val clickable = findClickableAncestor(target) ?: target
                val ok = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                AxActionResult(ok = ok, via = "ax-press", error = if (ok) null else "ax_click_failed")
            }

            AxAction.Focus -> {
                val target = findTargetNode(root, element, targetPackage)
                    ?: return AxActionResult(ok = false, via = "ax-focus", error = "stale_target")
                if (isSensitiveNode(target)) {
                    return AxActionResult(ok = false, via = "ax-focus", error = "secure_field_refused")
                }
                val ok = target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                AxActionResult(ok = ok, via = "ax-focus", error = if (ok) null else "ax_focus_failed")
            }

            is AxAction.SetText -> {
                val target = findTargetNode(root, element, targetPackage)
                    ?: findFocusedEditableNode(root, targetPackage)
                    ?: return AxActionResult(ok = false, via = "ax-insert", error = "stale_target")
                // Hard privacy & safety invariant: never type into or read password nodes.
                if (isSensitiveNode(target)) {
                    return AxActionResult(ok = false, via = "ax-insert", error = "secure_field_refused")
                }
                if (!target.isEditable) {
                    return AxActionResult(ok = false, via = "ax-insert", error = "element_not_editable")
                }
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        action.text,
                    )
                }
                val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                AxActionResult(ok = ok, via = "ax-insert", error = if (ok) null else "ax_set_text_failed")
            }

            is AxAction.Scroll -> {
                val target = findTargetNode(root, element, targetPackage)?.let { findScrollableAncestor(it) }
                    ?: findFirstScrollable(root, targetPackage)
                    ?: return AxActionResult(ok = false, via = "ax-scroll", error = "no_scrollable_target")
                val forward = action.dy >= 0 && action.dx >= 0
                val scrollAction = if (forward) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                }
                val ok = target.performAction(scrollAction)
                AxActionResult(ok = ok, via = "ax-scroll", error = if (ok) null else "ax_scroll_failed")
            }

            AxAction.Back, AxAction.Home, AxAction.AppSwitch, is AxAction.OpenApp, is AxAction.TapAt -> {
                AxActionResult(ok = false, via = "accessibility", error = "bad_command")
            }
        }
    }

    private fun launchAppByName(rawName: String): AxActionResult {
        val query = rawName.trim().lowercase()
        if (query.isEmpty()) {
            return AxActionResult(ok = false, via = "app-launch", error = "empty_app_name")
        }
        if (query == "settings" || query == "setting") {
            return runCatching {
                val intent = android.content.Intent(android.provider.Settings.ACTION_SETTINGS).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                AxActionResult(ok = true, via = "app-launch")
            }.getOrElse {
                AxActionResult(ok = false, via = "app-launch", error = "settings_launch_failed")
            }
        }

        val pm = packageManager
        val mainIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        val candidates = pm.queryIntentActivities(mainIntent, 0).mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm).toString().trim()
            pkg to label
        }
        val match = candidates.firstOrNull { (_, label) -> label.equals(query, ignoreCase = true) }
            ?: candidates.firstOrNull { (_, label) -> label.lowercase().startsWith(query) }
            ?: candidates.firstOrNull { (_, label) -> label.lowercase().contains(query) }
            ?: candidates.firstOrNull { (pkg, _) -> pkg.lowercase().contains(query) }
            ?: return AxActionResult(ok = false, via = "app-launch", error = "App not found: $rawName")

        return runCatching {
            val launch = pm.getLaunchIntentForPackage(match.first)
                ?: return AxActionResult(ok = false, via = "app-launch", error = "Cannot launch: ${match.second}")
            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            AxActionResult(ok = true, via = "app-launch")
        }.getOrElse { e ->
            AxActionResult(ok = false, via = "app-launch", error = "Launch failed: ${e.message ?: match.second}")
        }
    }

    fun executeGesture(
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

        val dm = resources.displayMetrics
        val maxX = (dm.widthPixels - 1).coerceAtLeast(1).toFloat()
        val maxY = (dm.heightPixels - 1).coerceAtLeast(1).toFloat()

        val gesture = when (action) {
            is AxAction.TapAt -> {
                val x = action.x.coerceIn(0f, maxX)
                val y = action.y.coerceIn(0f, maxY)
                val path = Path().apply { moveTo(x, y) }
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                    .build()
            }
            is AxAction.Scroll -> {
                val startX = dm.widthPixels / 2f
                val startY = dm.heightPixels / 2f
                val endX = (startX - action.dx.toFloat()).coerceIn(1f, maxX)
                val endY = (startY - action.dy.toFloat()).coerceIn(1f, maxY)
                val path = Path().apply {
                    moveTo(startX, startY)
                    lineTo(endX, endY)
                }
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
                    .build()
            }
            else -> return executeAccessibilityAction(element = null, action = action, targetPackage = null)
        }

        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed.set(true)
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                completed.set(false)
                latch.countDown()
            }
        }
        val dispatched = dispatchGesture(gesture, callback, Handler(Looper.getMainLooper()))
        if (!dispatched) {
            return AxActionResult(ok = false, via = "gesture", error = "gesture_dispatch_rejected")
        }
        latch.await(1500L, TimeUnit.MILLISECONDS)
        val ok = completed.get()
        return AxActionResult(
            ok = ok,
            via = "gesture",
            error = if (ok) null else "gesture_cancelled_or_timeout",
        )
    }

    private fun safeRoot(): AccessibilityNodeInfo? = try {
        rootInActiveWindow
    } catch (_: Exception) {
        null
    }

    private fun convertNode(
        node: AccessibilityNodeInfo,
        scaleX: Float,
        scaleY: Float,
        targetPackage: String?,
        depth: Int,
    ): RawAxNode? {
        if (depth > MAX_TREE_DEPTH) return null
        // Hard privacy guarantee: never read fields OR descend into password nodes.
        if (isSensitiveNode(node)) return null

        val pkg = node.packageName?.toString()
        if (targetPackage != null && pkg != null && pkg != targetPackage) return null

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val x = (rect.left * scaleX).toInt()
        val y = (rect.top * scaleY).toInt()
        val w = (rect.width() * scaleX).toInt().coerceAtLeast(0)
        val h = (rect.height() * scaleY).toInt().coerceAtLeast(0)

        val role = AxPrivacyFilter.normalizeAndroidRole(
            className = node.className?.toString(),
            isEditable = node.isEditable,
            isClickable = node.isClickable,
            isCheckable = node.isCheckable,
        )

        val text = node.text?.toString()?.takeIf { it.isNotBlank() }
        val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val paneTitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            node.paneTitle?.toString()?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        val children = mutableListOf<RawAxNode>()
        val count = node.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
        for (i in 0 until count) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue
            // Skip password child immediately without invoking any text getters on it.
            if (!isSensitiveNode(child)) {
                convertNode(child, scaleX, scaleY, targetPackage, depth + 1)?.let(children::add)
            }
        }

        return RawAxNode(
            role = role,
            title = desc ?: paneTitle ?: if (!node.isEditable) text else null,
            label = if (desc != null && text != null && !node.isEditable) text else null,
            placeholder = hint,
            id = node.viewIdResourceName?.takeIf { it.isNotBlank() },
            value = if (node.isEditable) text else null,
            enabled = node.isEnabled,
            isPassword = false,
            packageName = pkg,
            x = x,
            y = y,
            w = w,
            h = h,
            dialog = paneTitle != null && role == "group",
            children = children,
        )
    }

    private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        return isPasswordInputType(node.inputType)
    }

    private fun findTargetNode(
        root: AccessibilityNodeInfo,
        element: AxElement?,
        targetPackage: String?,
    ): AccessibilityNodeInfo? {
        if (element == null) return null
        val dm = resources.displayMetrics
        val targetCx = element.x + element.w / 2
        val targetCy = element.y + element.h / 2

        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_TREE_DEPTH || isSensitiveNode(node)) return
            val pkg = node.packageName?.toString()
            if (targetPackage != null && pkg != null && pkg != targetPackage) return

            val viewId = node.viewIdResourceName
            if (!element.id.isNullOrBlank() && viewId == element.id) {
                bestNode = node
                bestScore = -1
                return
            }

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val cx = rect.centerX()
            val cy = rect.centerY()
            val dist = abs(cx - targetCx) + abs(cy - targetCy)
            if (rect.width() > 0 && rect.height() > 0 && dist < bestScore && dist < dm.widthPixels / 4) {
                bestScore = dist
                bestNode = node
            }

            val count = node.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                if (!isSensitiveNode(child)) {
                    visit(child, depth + 1)
                    if (bestScore == -1) return
                }
            }
        }

        visit(root, 0)
        return bestNode
    }

    private fun findFocusedEditableNode(
        root: AccessibilityNodeInfo,
        targetPackage: String?,
    ): AccessibilityNodeInfo? {
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        if (isSensitiveNode(focused)) return null
        val pkg = focused.packageName?.toString()
        if (targetPackage != null && pkg != null && pkg != targetPackage) return null
        return focused.takeIf { it.isEditable }
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 5) {
            if (isSensitiveNode(cur)) return null
            if (cur.isClickable) return cur
            cur = cur.parent
            hops++
        }
        return null
    }

    private fun findScrollableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 6) {
            if (isSensitiveNode(cur)) return null
            if (cur.isScrollable) return cur
            cur = cur.parent
            hops++
        }
        return null
    }

    private fun findFirstScrollable(
        root: AccessibilityNodeInfo,
        targetPackage: String?,
        depth: Int = 0,
    ): AccessibilityNodeInfo? {
        if (depth > MAX_TREE_DEPTH || isSensitiveNode(root)) return null
        val pkg = root.packageName?.toString()
        if (targetPackage != null && pkg != null && pkg != targetPackage) return null
        if (root.isScrollable) return root
        val count = root.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
        for (i in 0 until count) {
            val child = root.getChild(i) ?: continue
            if (!isSensitiveNode(child)) {
                findFirstScrollable(child, targetPackage, depth + 1)?.let { return it }
            }
        }
        return null
    }

    companion object {
        private const val MAX_TREE_DEPTH = 24
        private const val MAX_CHILDREN_PER_NODE = 64

        @Volatile
        var instance: FreefallAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isPasswordInputType(inputType: Int): Boolean {
            val klass = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (klass == InputType.TYPE_CLASS_TEXT) {
                return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            }
            if (klass == InputType.TYPE_CLASS_NUMBER) {
                return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            return false
        }
    }
}

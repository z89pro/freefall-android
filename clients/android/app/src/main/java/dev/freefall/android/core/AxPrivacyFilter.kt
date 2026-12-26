package dev.freefall.android.core

import dev.freefall.android.protocol.AxElement

/**
 * Platform-neutral accessibility node produced by Android's AccessibilityService or fakes.
 *
 * When [isPassword] is true, [AxPrivacyFilter] drops this node AND its entire subtree.
 */
data class RawAxNode(
    val role: String,
    val title: String? = null,
    val label: String? = null,
    val placeholder: String? = null,
    val id: String? = null,
    val value: String? = null,
    val enabled: Boolean = true,
    val isPassword: Boolean = false,
    val packageName: String? = null,
    val x: Int = 0,
    val y: Int = 0,
    val w: Int = 0,
    val h: Int = 0,
    val dialog: Boolean = false,
    val layer: String? = null,
    val children: List<RawAxNode> = emptyList(),
)

/** Filtered element table ready for `ax.elements` or `ax.result`. */
data class FilteredAxTable(
    val elements: List<AxElement>,
    val truncated: Boolean,
)

/**
 * Privacy filter mirroring `clients/core/src/privacy.rs`:
 * - Drops password/secure nodes AND all of their descendants.
 * - Drops nodes belonging to other packages when a target package is bound.
 * - Drops nodes whose center lies outside the frame bounds.
 * - Never leaks text from password nodes into dialog context.
 * - Orders enabled controls, disabled controls, then text/images in reading order, capped at 150.
 */
object AxPrivacyFilter {
    const val MAX_ELEMENTS: Int = 150
    const val DIALOG_LIMIT: Int = 200
    private const val MAX_DIALOG_NODES: Int = 80

    private val CONTROLS: Set<String> = setOf(
        "button", "field", "link", "tab", "menuitem", "cell", "row",
        "checkbox", "radio", "combobox", "slider", "document", "terminal", "switch",
    )
    private val CONTENT: Set<String> = setOf("text", "image")

    fun buildElementTable(
        roots: List<RawAxNode>,
        frameWidth: Int,
        frameHeight: Int,
        targetPackage: String? = null,
    ): FilteredAxTable {
        val found = mutableListOf<Triple<Int, RawAxNode, Pair<String?, String?>>>()

        fun walk(node: RawAxNode, dialogContext: String?, layerContext: String?) {
            // Hard privacy guarantee: never emit or descend into password/secure subtrees.
            if (node.isPassword) return
            if (targetPackage != null && node.packageName != null && node.packageName != targetPackage) {
                return
            }

            val cx = node.x + node.w / 2
            val cy = node.y + node.h / 2
            val inside = node.w > 0 && node.h > 0 &&
                cx >= 0 && cy >= 0 && cx < frameWidth && cy < frameHeight

            val group = when (node.role) {
                in CONTROLS -> if (node.enabled) 0 else 1
                in CONTENT -> 2
                else -> null
            }

            val effectiveLayer = node.layer ?: layerContext
            if (group != null && inside) {
                found.add(Triple(group, node, dialogContext to effectiveLayer))
            }

            val ownDialog = if (node.dialog) {
                dialogText(node, targetPackage).takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val innerDialog = ownDialog ?: dialogContext
            for (child in node.children) {
                walk(child, innerDialog, effectiveLayer)
            }
        }

        for (root in roots) {
            walk(root, null, null)
        }

        found.sortWith(compareBy({ it.first }, { it.second.y }, { it.second.x }))
        val truncated = found.size > MAX_ELEMENTS
        val elements = found.take(MAX_ELEMENTS).mapIndexed { index, (_, node, ctx) ->
            AxElement(
                n = index + 1,
                role = node.role,
                title = node.title?.takeIf { it.isNotBlank() },
                label = node.label?.takeIf { it.isNotBlank() },
                placeholder = node.placeholder?.takeIf { it.isNotBlank() },
                id = node.id?.takeIf { it.isNotBlank() },
                value = node.value?.takeIf { it.isNotBlank() },
                enabled = if (!node.enabled) false else null,
                dialog = ctx.first,
                layer = ctx.second,
                x = node.x,
                y = node.y,
                w = node.w,
                h = node.h,
            )
        }
        return FilteredAxTable(elements = elements, truncated = truncated)
    }

    /**
     * Collects bounded, deduplicated dialog text while skipping password subtrees
     * and out-of-target package nodes.
     */
    fun dialogText(dialogNode: RawAxNode, targetPackage: String? = null): String {
        if (dialogNode.isPassword) return ""
        val parts = mutableListOf<String>()
        val own = dialogNode.title?.takeIf { it.isNotBlank() } ?: dialogNode.label
        if (!own.isNullOrBlank()) parts.add(own)

        val stack = ArrayDeque<RawAxNode>()
        for (i in dialogNode.children.lastIndex downTo 0) {
            stack.addLast(dialogNode.children[i])
        }
        var seen = 0
        while (stack.isNotEmpty() && seen < MAX_DIALOG_NODES) {
            val n = stack.removeLast()
            seen++
            if (n.isPassword) continue
            if (targetPackage != null && n.packageName != null && n.packageName != targetPackage) continue
            if (n.role == "text") {
                val text = n.title?.takeIf { it.isNotBlank() } ?: n.value
                if (!text.isNullOrBlank()) parts.add(text)
            }
            for (i in n.children.lastIndex downTo 0) {
                stack.addLast(n.children[i])
            }
        }

        val deduped = mutableListOf<String>()
        for (p in parts) {
            val normalized = p.trim().split(Regex("\\s+")).joinToString(" ")
            if (normalized.isNotEmpty() && normalized !in deduped) {
                deduped.add(normalized)
            }
        }
        return deduped.joinToString(" ").take(DIALOG_LIMIT)
    }

    /**
     * Maps Android widget class names and flags into normalized Freefall AX roles.
     */
    fun normalizeAndroidRole(
        className: String?,
        isEditable: Boolean = false,
        isClickable: Boolean = false,
        isCheckable: Boolean = false,
    ): String {
        val cls = className?.lowercase().orEmpty()
        return when {
            isEditable || cls.endsWith("edittext") || cls.endsWith("autocomplete") -> "field"
            cls.endsWith("checkbox") -> "checkbox"
            cls.endsWith("radiobutton") -> "radio"
            cls.endsWith("switch") || cls.endsWith("togglebutton") -> "switch"
            cls.endsWith("seekbar") || cls.endsWith("slider") -> "slider"
            cls.endsWith("spinner") -> "combobox"
            cls.endsWith("imagebutton") || cls.endsWith("button") -> "button"
            cls.endsWith("imageview") -> if (isClickable) "button" else "image"
            cls.endsWith("textview") -> if (isClickable) "button" else "text"
            isCheckable -> "checkbox"
            isClickable -> "button"
            else -> "group"
        }
    }
}

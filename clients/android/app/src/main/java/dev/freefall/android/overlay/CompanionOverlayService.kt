package dev.freefall.android.overlay

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import dev.freefall.android.R
import dev.freefall.android.protocol.Mode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class OverlayPillState(
    val statusLabel: String = "Idle",
    val mode: Mode = Mode.DRY_RUN,
    val answerSnippet: String? = null,
    val highlightLabel: String? = null,
    val isActive: Boolean = false,
)

/**
 * Optional floating `TYPE_APPLICATION_OVERLAY` companion pill showing live status,
 * dry-run/target highlight, answer snippet, and a one-tap Stop button.
 */
class CompanionOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var pillView: View? = null
    private var statusDot: View? = null
    private var statusText: TextView? = null
    private var highlightText: TextView? = null
    private var snippetText: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            _isShowing.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        if (pillView == null) {
            attachOverlay()
            scope.launch {
                _pillState.collect { render(it) }
            }
        }
        _isShowing.value = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        removeOverlay()
        _isShowing.value = false
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlay() {
        val wm = windowManager ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            elevation = dp(8).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#EC17191F"))
                setStroke(dp(1), Color.parseColor("#4DFFFFFF"))
            }
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#C93C12"))
            }
        }
        statusDot = dot

        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
            minimumWidth = dp(140)
        }

        val title = TextView(this).apply {
            setTextColor(Color.parseColor("#F3F4F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statusText = title

        val highlight = TextView(this).apply {
            setTextColor(Color.parseColor("#FF9A78"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        highlightText = highlight

        val snippet = TextView(this).apply {
            setTextColor(Color.parseColor("#B4B9C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        snippetText = snippet

        textColumn.addView(title)
        textColumn.addView(highlight)
        textColumn.addView(snippet)

        val stopBtn = TextView(this).apply {
            text = getString(R.string.action_stop)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#C93C12"))
            }
            setOnClickListener {
                onStopRequested?.invoke("Stopped from floating pill")
            }
        }

        root.addView(dot)
        root.addView(textColumn)
        root.addView(stopBtn)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(root, params)
            pillView = root
        } catch (_: Exception) {
            _isShowing.value = false
            stopSelf()
        }
    }

    private fun render(state: OverlayPillState) {
        statusText?.text = "${state.mode.label} · ${state.statusLabel}"
        val dotColor = when {
            !state.isActive -> Color.parseColor("#8A909C")
            state.mode == Mode.DRY_RUN -> Color.parseColor("#FFBE5C")
            state.mode == Mode.GUIDE -> Color.parseColor("#6FA8FF")
            state.mode == Mode.DRIVE -> Color.parseColor("#C93C12")
            else -> Color.parseColor("#4FD39A")
        }
        (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

        val highlight = state.highlightLabel?.takeIf { it.isNotBlank() }
        highlightText?.apply {
            text = highlight.orEmpty()
            visibility = if (highlight != null) View.VISIBLE else View.GONE
        }

        val snippet = state.answerSnippet?.takeIf { it.isNotBlank() }
        snippetText?.apply {
            text = snippet.orEmpty()
            visibility = if (snippet != null) View.VISIBLE else View.GONE
        }
    }

    private fun removeOverlay() {
        val view = pillView ?: return
        pillView = null
        runCatching { windowManager?.removeView(view) }
    }

    companion object {
        const val ACTION_SHOW = "dev.freefall.android.overlay.SHOW"
        const val ACTION_STOP = "dev.freefall.android.overlay.STOP"

        private val _pillState = MutableStateFlow(OverlayPillState())
        val pillState: StateFlow<OverlayPillState> = _pillState.asStateFlow()

        private val _isShowing = MutableStateFlow(false)
        val isShowing: StateFlow<Boolean> = _isShowing.asStateFlow()

        @Volatile
        var onStopRequested: ((String) -> Unit)? = null

        fun update(state: OverlayPillState) {
            _pillState.value = state
        }

        fun show(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, CompanionOverlayService::class.java).apply {
                action = ACTION_SHOW
            }
            runCatching { context.startService(intent) }
        }

        fun hide(context: Context) {
            val intent = Intent(context, CompanionOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
            _isShowing.value = false
        }
    }
}

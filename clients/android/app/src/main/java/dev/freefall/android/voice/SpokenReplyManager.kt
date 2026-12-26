package dev.freefall.android.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.UUID

data class SpokenReplyState(
    val enabled: Boolean = false,
    val ready: Boolean = false,
    val speaking: Boolean = false,
)

/**
 * Opt-in TextToSpeech wrapper for spoken brain replies.
 * Disabled by default; lazily binds TTS only when enabled and stops immediately
 * on talk/stop or when toggled off.
 */
class SpokenReplyManager(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext

    private var tts: TextToSpeech? = null
    private var pendingUtterance: String? = null
    private var released = false

    private val _state = MutableStateFlow(SpokenReplyState(enabled = false))
    val state: StateFlow<SpokenReplyState> = _state.asStateFlow()

    val isEnabled: Boolean
        get() = _state.value.enabled

    fun setEnabled(enabled: Boolean) {
        if (released) return
        _state.update { it.copy(enabled = enabled) }
        if (!enabled) {
            pendingUtterance = null
            stop()
        } else if (tts == null) {
            ensureInitialized()
        }
    }

    fun speak(text: String) {
        if (released || !_state.value.enabled) return
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        if (tts == null) {
            pendingUtterance = cleaned
            ensureInitialized()
            return
        }
        if (!_state.value.ready) {
            pendingUtterance = cleaned
            return
        }
        enqueue(cleaned)
    }

    fun stop() {
        pendingUtterance = null
        try {
            tts?.stop()
        } catch (_: Exception) {
            // Best-effort interruption.
        }
        _state.update { it.copy(speaking = false) }
    }

    fun release() {
        released = true
        pendingUtterance = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
            // Best-effort cleanup.
        }
        tts = null
        _state.update { SpokenReplyState(enabled = false, ready = false, speaking = false) }
    }

    override fun onInit(status: Int) {
        if (released) return
        if (status != TextToSpeech.SUCCESS) {
            pendingUtterance = null
            _state.update { it.copy(ready = false, speaking = false) }
            return
        }
        val engine = tts ?: return
        val langResult = engine.setLanguage(Locale.getDefault())
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _state.update { it.copy(speaking = true) }
            }

            override fun onDone(utteranceId: String?) {
                _state.update { it.copy(speaking = false) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _state.update { it.copy(speaking = false) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                _state.update { it.copy(speaking = false) }
            }
        })
        _state.update { it.copy(ready = true) }
        val pending = pendingUtterance
        pendingUtterance = null
        if (pending != null && _state.value.enabled) {
            enqueue(pending)
        }
    }

    private fun ensureInitialized() {
        if (released || tts != null) return
        try {
            tts = TextToSpeech(appContext, this)
        } catch (_: Exception) {
            _state.update { it.copy(ready = false, speaking = false) }
        }
    }

    private fun enqueue(text: String) {
        val engine = tts ?: return
        val id = "freefall-${UUID.randomUUID()}"
        try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (_: Exception) {
            _state.update { it.copy(speaking = false) }
        }
    }
}

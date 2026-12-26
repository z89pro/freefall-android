package dev.freefall.android.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class VoiceInputState(
    val isAvailable: Boolean = false,
    val isListening: Boolean = false,
    val isContinuousLoopActive: Boolean = false,
    val languageTag: String = "en-IN",
    val partialTranscript: String = "",
    val finalTranscript: String = "",
    val rmsDb: Float = 0f,
    val errorMessage: String? = null,
)

/**
 * Push-to-talk and optional hands-free continuous loop speech recognizer wrapper
 * emitting partial and final transcripts. All SpeechRecognizer interactions are
 * marshaled onto the main thread.
 */
class VoiceInputManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var recognizer: SpeechRecognizer? = null
    private var onFinalCallback: ((String) -> Unit)? = null
    private var isStopping = false
    private var continuousLoopEnabled = false
    private var currentLanguageTag = "en-IN"
    private var restartRunnable: Runnable? = null

    private val _state = MutableStateFlow(
        VoiceInputState(isAvailable = SpeechRecognizer.isRecognitionAvailable(appContext))
    )
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    fun refreshAvailability() {
        val available = SpeechRecognizer.isRecognitionAvailable(appContext)
        _state.update { it.copy(isAvailable = available) }
    }

    fun configure(languageTag: String, continuousLoop: Boolean) {
        currentLanguageTag = languageTag.trim().ifEmpty { "en-IN" }
        continuousLoopEnabled = continuousLoop
        _state.update {
            it.copy(
                languageTag = currentLanguageTag,
                isContinuousLoopActive = continuousLoop && (it.isListening || onFinalCallback != null),
            )
        }
        if (!continuousLoop) {
            clearScheduledRestart()
        }
    }

    fun startListening(
        languageTag: String = currentLanguageTag,
        continuousLoop: Boolean = continuousLoopEnabled,
        onFinalTranscript: (String) -> Unit,
    ) {
        currentLanguageTag = languageTag.trim().ifEmpty { "en-IN" }
        continuousLoopEnabled = continuousLoop
        onFinalCallback = onFinalTranscript
        runOnMain {
            clearScheduledRestart()
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                onFinalCallback = null
                _state.update {
                    it.copy(
                        isAvailable = false,
                        isListening = false,
                        isContinuousLoopActive = false,
                        errorMessage = "Speech recognition is not available on this device.",
                    )
                }
                return@runOnMain
            }
            if (!hasRecordAudioPermission()) {
                onFinalCallback = null
                _state.update {
                    it.copy(
                        isListening = false,
                        isContinuousLoopActive = false,
                        errorMessage = "Microphone permission is required for push-to-talk.",
                    )
                }
                return@runOnMain
            }

            isStopping = false
            startRecognizerOnce()
        }
    }

    private fun startRecognizerOnce() {
        val sr = ensureRecognizer() ?: return
        try {
            sr.cancel()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                if (currentLanguageTag.equals("auto", ignoreCase = true)) {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                } else {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentLanguageTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, currentLanguageTag)
                }
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            _state.update {
                it.copy(
                    isAvailable = true,
                    isListening = true,
                    isContinuousLoopActive = continuousLoopEnabled,
                    languageTag = currentLanguageTag,
                    partialTranscript = "",
                    errorMessage = null,
                )
            }
            sr.startListening(intent)
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isListening = false,
                    isContinuousLoopActive = false,
                    errorMessage = e.message ?: "Unable to start speech recognition.",
                )
            }
        }
    }

    private fun scheduleLoopRestart(delayMs: Long = 350L) {
        clearScheduledRestart()
        if (isStopping || !continuousLoopEnabled || onFinalCallback == null || !hasRecordAudioPermission()) {
            return
        }
        val runnable = Runnable {
            if (!isStopping && continuousLoopEnabled && onFinalCallback != null) {
                startRecognizerOnce()
            }
        }
        restartRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun clearScheduledRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    fun stopListening() {
        isStopping = true
        continuousLoopEnabled = false
        clearScheduledRestart()
        onFinalCallback = null
        runOnMain {
            try {
                recognizer?.stopListening()
            } catch (_: Exception) {
                // Ignore recognizer state errors when tearing down.
            }
            _state.update {
                it.copy(
                    isListening = false,
                    isContinuousLoopActive = false,
                    rmsDb = 0f,
                )
            }
        }
    }

    fun cancel() {
        isStopping = true
        clearScheduledRestart()
        onFinalCallback = null
        runOnMain {
            try {
                recognizer?.cancel()
            } catch (_: Exception) {
                // Ignore recognizer state errors during cancel.
            }
            _state.update {
                it.copy(
                    isListening = false,
                    isContinuousLoopActive = false,
                    partialTranscript = "",
                    rmsDb = 0f,
                    errorMessage = null,
                )
            }
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun release() {
        isStopping = true
        continuousLoopEnabled = false
        clearScheduledRestart()
        onFinalCallback = null
        runOnMain {
            try {
                recognizer?.destroy()
            } catch (_: Exception) {
                // Best-effort cleanup.
            }
            recognizer = null
            _state.update {
                it.copy(
                    isListening = false,
                    isContinuousLoopActive = false,
                    partialTranscript = "",
                    rmsDb = 0f,
                )
            }
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        return try {
            SpeechRecognizer.createSpeechRecognizer(appContext).also { sr ->
                sr.setRecognitionListener(listener)
                recognizer = sr
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isAvailable = false,
                    isListening = false,
                    isContinuousLoopActive = false,
                    errorMessage = e.message ?: "Could not create SpeechRecognizer.",
                )
            }
            null
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _state.update { it.copy(isListening = true, errorMessage = null) }
        }

        override fun onBeginningOfSpeech() {
            _state.update { it.copy(isListening = true) }
        }

        override fun onRmsChanged(rmsdB: Float) {
            _state.update { it.copy(rmsDb = rmsdB) }
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _state.update { it.copy(isListening = false, rmsDb = 0f) }
        }

        override fun onError(error: Int) {
            val transientSilence = error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (!isStopping && continuousLoopEnabled && onFinalCallback != null && transientSilence) {
                _state.update { it.copy(isListening = false, rmsDb = 0f, errorMessage = null) }
                scheduleLoopRestart(450L)
                return
            }

            val suppressed = isStopping &&
                (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_NO_MATCH)
            val message = if (suppressed) null else errorMessageFor(error)
            val shouldStopLoop = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                error == SpeechRecognizer.ERROR_AUDIO
            if (shouldStopLoop) {
                onFinalCallback = null
            }
            _state.update {
                it.copy(
                    isListening = false,
                    isContinuousLoopActive = !isStopping && continuousLoopEnabled && !shouldStopLoop && onFinalCallback != null,
                    rmsDb = 0f,
                    errorMessage = message,
                )
            }
            isStopping = false
        }

        override fun onResults(results: Bundle?) {
            val transcript = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            val callback = onFinalCallback
            val keepLooping = !isStopping && continuousLoopEnabled && callback != null
            if (!keepLooping) {
                onFinalCallback = null
            }
            isStopping = false
            _state.update {
                it.copy(
                    isListening = false,
                    isContinuousLoopActive = keepLooping,
                    partialTranscript = "",
                    finalTranscript = transcript,
                    rmsDb = 0f,
                    errorMessage = null,
                )
            }
            if (transcript.isNotEmpty()) {
                callback?.invoke(transcript)
            }
            if (keepLooping) {
                scheduleLoopRestart(450L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotEmpty()) {
                _state.update { it.copy(partialTranscript = partial) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun errorMessageFor(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_CLIENT -> "Speech recognizer interrupted."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK -> "Network error during speech recognition."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition timed out."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy."
        SpeechRecognizer.ERROR_SERVER -> "Speech recognition service error."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
        else -> "Speech recognition error ($code)."
    }
}

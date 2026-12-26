@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package dev.freefall.android.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Shared protocol constants matching `protocol/freefall-protocol.v1.json`.
 */
object Protocol {
    const val VERSION: Int = 1
    const val SESSION_PATH: String = "/v1/session"
    const val DEFAULT_URL: String = "ws://127.0.0.1:8765/v1/session"
    const val PLATFORM_ANDROID: String = "android"
    const val CLIENT_NAME: String = "freefall-android/0.1.0"
    const val DEFAULT_CAPABILITIES_HEADER: String = "v1"

    val DEFAULT_MODES: List<Mode> = listOf(
        Mode.DRY_RUN,
        Mode.BACKGROUND,
        Mode.DRIVE,
        Mode.GUIDE,
    )

    val DEFAULT_CAPABILITIES: List<String> = listOf(
        Capability.AX_QUERY,
        Capability.AX_ELEMENTS,
    )
}

/**
 * Shared kotlinx.serialization [Json] instance for protocol envelopes.
 *
 * `encodeDefaults = true` guarantees fields with defaults (such as `platform = "android"`
 * and `held = emptyList()`) are always emitted on the wire, while `explicitNulls = false`
 * omits unset optional properties so payloads remain clean against strict JSON schemas.
 */
object ProtocolJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = false
    }

    inline fun <reified T> encodeEnvelope(
        type: String,
        payload: T,
        id: String? = null,
        session: String? = null,
        ts: Double? = null,
    ): String {
        val data = json.encodeToJsonElement(payload).jsonObject
        val envelope = Envelope(
            type = type,
            id = id,
            session = session,
            ts = ts,
            data = data,
        )
        return json.encodeToString(Envelope.serializer(), envelope)
    }

    fun encodeRawEnvelope(
        type: String,
        data: JsonObject = JsonObject(emptyMap()),
        id: String? = null,
        session: String? = null,
        ts: Double? = null,
    ): String {
        val envelope = Envelope(type = type, id = id, session = session, ts = ts, data = data)
        return json.encodeToString(Envelope.serializer(), envelope)
    }

    fun decodeEnvelope(raw: String): Envelope = json.decodeFromString(Envelope.serializer(), raw)

    inline fun <reified T> decodeData(envelope: Envelope): T =
        json.decodeFromJsonElement(envelope.data)

    fun <T> decodeData(envelope: Envelope, serializer: KSerializer<T>): T =
        json.decodeFromJsonElement(serializer, envelope.data)
}

/** Event type strings defined in `protocol/freefall-protocol.v1.json`. */
object EventType {
    // Client -> Brain
    const val SESSION_CREATE = "session.create"
    const val INPUT_TEXT_APPEND = "input.text.append"
    const val INPUT_AUDIO_END = "input.audio.end"
    const val COMPUTER_COMMAND_RESULTS = "computer.command.results"
    const val COMPUTER_INPUT_NACK = "computer.input.nack"
    const val TASK_ACTIVATE = "task.activate"
    const val TASK_DISMISS = "task.dismiss"
    const val TASK_FINISH = "task.finish"
    const val CONFIRM_REPLY = "confirm.reply"
    const val CLIENT_STATE = "client.state"
    const val MEDIA_FRAME_META = "media.frame.meta"
    const val LIVE_START = "live.start"
    const val LIVE_STOP = "live.stop"
    const val AX_RESULT = "ax.result"
    const val AX_ELEMENTS = "ax.elements"
    const val DRAW_EVENT = "draw.event"

    // Brain -> Client
    const val SESSION_CREATED = "session.created"
    const val COMPUTER_LABEL_UPDATED = "computer.label.updated"
    const val COMPUTER_COMMANDS = "computer.commands"
    const val COMPUTER_SAFETY_STARTED = "computer.safety.started"
    const val COMPUTER_SAFETY_FINISHED = "computer.safety.finished"
    const val CONFIRM_REQUEST = "confirm.request"
    const val INK_DRAW = "ink.draw"
    const val SAY = "say"
    const val TASK_UPDATED = "task.updated"
    const val CLOCK_REPORT = "clock.report"
    const val ERROR = "error"
    const val LIVE_STATE = "live.state"
    const val LIVE_TRANSCRIPT = "live.transcript"
    const val LIVE_ACTIVITY = "live.activity"
    const val AX_QUERY = "ax.query"
}

/** Session capability strings from `x-capabilities`. */
object Capability {
    const val AX_QUERY = "ax.query"
    const val AX_ELEMENTS = "ax.elements"
    const val LIVE = "live"
    const val VOICE_OUT = "voice.out"
    const val DRAW = "draw"
    const val DRAW_VISIBLE = "draw.visible"
    const val ROUTINES = "routines"
}

/** Operating mode for a Freefall session. */
@Serializable
enum class Mode(val wireName: String, val label: String) {
    @SerialName("dry-run")
    DRY_RUN("dry-run", "Dry-run"),

    @SerialName("background")
    BACKGROUND("background", "Background"),

    @SerialName("drive")
    DRIVE("drive", "Drive"),

    @SerialName("guide")
    GUIDE("guide", "Guide"),
    ;

    companion object {
        fun fromWire(value: String): Mode? = entries.firstOrNull { it.wireName == value }
    }
}

/** Wire envelope wrapping every JSON text frame. */
@Serializable
data class Envelope(
    val type: String,
    val id: String? = null,
    val session: String? = null,
    val ts: Double? = null,
    val data: JsonObject,
)

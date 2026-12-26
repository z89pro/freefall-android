package dev.freefall.android.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class DisplayInfo(
    val id: Long,
    @SerialName("width_pt") val widthPt: Double,
    @SerialName("height_pt") val heightPt: Double,
    val scale: Double,
    val origin: List<Double>,
)

@Serializable
data class SessionCreate(
    val client: String? = Protocol.CLIENT_NAME,
    val displays: List<DisplayInfo>? = null,
    val modes: List<Mode> = Protocol.DEFAULT_MODES,
    val mode: Mode = Mode.DRY_RUN,
    @SerialName("input_backend") val inputBackend: String? = null,
    @SerialName("target_app") val targetApp: String? = null,
    val capabilities: List<String>? = Protocol.DEFAULT_CAPABILITIES,
    @SerialName("drive_consent") val driveConsent: Boolean? = null,
    val capture: String? = null,
    val confirmations: Boolean? = null,
    val platform: String = Protocol.PLATFORM_ANDROID,
    @SerialName("app_notes") val appNotes: Boolean? = null,
    @SerialName("owner_nonce") val ownerNonce: String? = null,
    @SerialName("owner_proof") val ownerProof: String? = null,
)

@Serializable
data class SessionCreated(
    val session: String,
    val brain: String,
    val provider: String? = null,
    val decider: String? = null,
    val stt: String? = null,
    val routines: Boolean? = null,
    @SerialName("voice_local") val voiceLocal: Boolean? = null,
    @SerialName("owner_proof") val ownerProof: String? = null,
)

@Serializable
data class InputTextAppend(
    val text: String,
    @SerialName("routine_only") val routineOnly: Boolean? = null,
    val replay: Boolean? = null,
    val spoken: Boolean? = null,
)

@Serializable
data class FrameMeta(
    val seq: Long,
    val width: Int? = null,
    val height: Int? = null,
    val display: Long? = null,
    val scale: Double? = null,
    @SerialName("changed_rect") val changedRect: List<Int>? = null,
    val region: List<Double>? = null,
    val windows: Int? = null,
    val captured: Double? = null,
)

@Serializable
data class AxElement(
    val n: Int? = null,
    val role: String,
    val title: String? = null,
    val label: String? = null,
    val placeholder: String? = null,
    val id: String? = null,
    val value: String? = null,
    val enabled: Boolean? = null,
    val help: String? = null,
    val ancestor: String? = null,
    val dialog: String? = null,
    val layer: String? = null,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

@Serializable
data class AxQuery(
    @SerialName("query_id") val queryId: String,
    val app: String? = null,
)

@Serializable
data class AxResult(
    @SerialName("query_id") val queryId: String,
    val app: String? = null,
    val elements: List<AxElement>,
    val windows: List<List<Int>>? = null,
    val frame: List<Int>? = null,
)

@Serializable
data class AxElements(
    val table: String,
    @SerialName("frame_seq") val frameSeq: Long,
    val frame: List<Int>,
    val elements: List<AxElement>? = null,
    val truncated: Boolean? = null,
    val unchanged: Boolean? = null,
)

@Serializable
data class CommandTarget(
    val x: Double,
    val y: Double,
    val display: Long? = null,
)

@Serializable
data class ElementRef(
    val table: String,
    val n: Int,
)

@Serializable
data class CommandImage(
    val png: String,
    val width: Int? = null,
    val height: Int? = null,
)

@Serializable
data class WireCommand(
    @SerialName("cmd_id") val cmdId: String,
    val line: String,
    val seq: Long? = null,
    @SerialName("frame_seq") val frameSeq: Long? = null,
    val mode: Mode? = null,
    val target: CommandTarget? = null,
    val element: ElementRef? = null,
    @SerialName("ax_only") val axOnly: Boolean? = null,
    val image: CommandImage? = null,
)

@Serializable
data class ComputerCommands(
    val cmds: List<WireCommand>,
    val turn: String? = null,
    @SerialName("frame_seq") val frameSeq: Long? = null,
)

@Serializable
data class CommandResult(
    @SerialName("cmd_id") val cmdId: String,
    val ok: Boolean,
    val at: Double,
    val error: String? = null,
    val observed: JsonObject? = null,
)

@Serializable
data class ComputerCommandResults(
    val results: List<CommandResult>,
)

@Serializable
enum class NackScope(val wireName: String) {
    @SerialName("user-input")
    USER_INPUT("user-input"),

    @SerialName("escape")
    ESCAPE("escape"),

    @SerialName("permission")
    PERMISSION("permission"),
}

@Serializable
data class ComputerInputNack(
    val scope: NackScope,
    @SerialName("cmd_ids") val cmdIds: List<String>,
    val released: List<String> = emptyList(),
)

@Serializable
data class ConfirmRequest(
    @SerialName("confirm_id") val confirmId: String,
    @SerialName("cmd_id") val cmdId: String? = null,
    val summary: String,
    @SerialName("countdown_s") val countdownS: Double,
)

@Serializable
data class ConfirmReply(
    @SerialName("confirm_id") val confirmId: String,
    val approved: Boolean,
)

@Serializable
data class Pointer(
    val x: Double,
    val y: Double,
)

@Serializable
data class AxFocus(
    val role: String,
    val title: String,
    val context: String? = null,
    @SerialName("after_cmd") val afterCmd: String? = null,
)

@Serializable
data class ClientState(
    val held: List<String> = emptyList(),
    @SerialName("frontmost_app") val frontmostApp: String? = null,
    @SerialName("frontmost_bundle") val frontmostBundle: String? = null,
    val pointer: Pointer = Pointer(0.0, 0.0),
    @SerialName("drive_consent") val driveConsent: Boolean? = null,
    @SerialName("ax_focus") val axFocus: AxFocus? = null,
    @SerialName("frames_held") val framesHeld: String? = null,
    @SerialName("frames_held_since") val framesHeldSince: Double? = null,
)

@Serializable
data class Say(
    val text: String,
)

@Serializable
enum class TaskState(val wireName: String) {
    @SerialName("active")
    ACTIVE("active"),

    @SerialName("queued")
    QUEUED("queued"),

    @SerialName("done")
    DONE("done"),

    @SerialName("stopped")
    STOPPED("stopped"),
}

@Serializable
data class TaskUpdated(
    @SerialName("task_id") val taskId: JsonElement,
    val state: TaskState,
    val title: String,
    val notes: JsonElement? = null,
    val origin: String? = null,
)

@Serializable
enum class DrawEventKind(val wireName: String) {
    @SerialName("cleared")
    CLEARED("cleared"),

    @SerialName("dismissed")
    DISMISSED("dismissed"),

    @SerialName("moved")
    MOVED("moved"),

    @SerialName("paused")
    PAUSED("paused"),

    @SerialName("resumed")
    RESUMED("resumed"),
}

@Serializable
data class DrawEvent(
    val kind: DrawEventKind,
    val ids: List<String>? = null,
    val by: String? = null,
)

@Serializable
data class ErrorPayload(
    val code: String,
    val message: String,
    @SerialName("speech_fallback") val speechFallback: Boolean? = null,
)

@Serializable
data class LabelUpdated(
    val label: String,
    val detail: String? = null,
)

@Serializable
data class SafetyEvent(
    @SerialName("cmd_id") val cmdId: String,
    val risk: Double? = null,
    val outcome: String? = null,
    val reason: String? = null,
    val target: CommandTarget? = null,
    @SerialName("frame_seq") val frameSeq: Long? = null,
    val withdrawn: Boolean? = null,
)

@Serializable
data class InkDraw(
    val shape: String,
    val params: JsonObject,
    val color: String? = null,
    @SerialName("ttl_ms") val ttlMs: Int? = null,
)

@Serializable
data class LiveTranscript(
    val role: String,
    val text: String,
    val final: Boolean? = null,
)

@Serializable
data class LiveState(
    val on: Boolean,
    val provider: String? = null,
    val fps: Double? = null,
    @SerialName("audio_rate") val audioRate: Int? = null,
    val error: String? = null,
)

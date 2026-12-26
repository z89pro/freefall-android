package dev.freefall.android.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolAndMediaTest {

    @Test
    fun sessionCreateSerializesAndroidPlatformAndOmitsNulls() {
        val raw = ProtocolJson.encodeEnvelope(
            type = EventType.SESSION_CREATE,
            payload = SessionCreate(
                displays = listOf(DisplayInfo(id = 1L, widthPt = 412.0, heightPt = 915.0, scale = 2.625, origin = listOf(0.0, 0.0))),
                mode = Mode.DRY_RUN,
                modes = Protocol.DEFAULT_MODES,
                capabilities = Protocol.DEFAULT_CAPABILITIES,
            ),
            ts = 1.25,
        )
        val env = ProtocolJson.decodeEnvelope(raw)
        assertEquals(EventType.SESSION_CREATE, env.type)
        assertEquals("android", env.data["platform"]?.jsonPrimitive?.content)
        assertEquals("dry-run", env.data["mode"]?.jsonPrimitive?.content)
        assertEquals(4, env.data["modes"]?.jsonArray?.size)
        assertFalse("unset nullable target_app should be omitted", env.data.containsKey("target_app"))
        assertFalse("unset nullable owner_nonce should be omitted", env.data.containsKey("owner_nonce"))
        assertEquals(1.25, env.ts!!, 0.0001)
    }

    @Test
    fun roundTripEnvelopesMatchSchemaFieldNames() {
        val axResult = AxResult(
            queryId = "ax_1",
            app = "DemoApp",
            elements = listOf(AxElement(n = 1, role = "button", title = "Send", x = 10, y = 20, w = 80, h = 40)),
            frame = listOf(1080, 2400),
        )
        val axEnv = ProtocolJson.decodeEnvelope(ProtocolJson.encodeEnvelope(EventType.AX_RESULT, axResult))
        assertEquals(axResult, ProtocolJson.decodeData<AxResult>(axEnv))

        val axElements = AxElements(
            table = "t1",
            frameSeq = 17L,
            frame = listOf(1080, 2400),
            elements = axResult.elements,
            truncated = false,
        )
        val elementsEnv = ProtocolJson.decodeEnvelope(ProtocolJson.encodeEnvelope(EventType.AX_ELEMENTS, axElements))
        assertEquals(17L, elementsEnv.data["frame_seq"]?.jsonPrimitive?.content?.toLong())
        assertEquals(axElements, ProtocolJson.decodeData<AxElements>(elementsEnv))

        val confirmReply = ConfirmReply(confirmId = "c_42", approved = false)
        val replyEnv = ProtocolJson.decodeEnvelope(ProtocolJson.encodeEnvelope(EventType.CONFIRM_REPLY, confirmReply))
        assertEquals("c_42", replyEnv.data["confirm_id"]?.jsonPrimitive?.content)
        assertEquals(false, replyEnv.data["approved"]?.jsonPrimitive?.content?.toBooleanStrict())

        val nack = ComputerInputNack(scope = NackScope.ESCAPE, cmdIds = listOf("0003"), released = emptyList())
        val nackEnv = ProtocolJson.decodeEnvelope(ProtocolJson.encodeEnvelope(EventType.COMPUTER_INPUT_NACK, nack))
        assertEquals("escape", nackEnv.data["scope"]?.jsonPrimitive?.content)
        assertEquals(nack, ProtocolJson.decodeData<ComputerInputNack>(nackEnv))

        val drawEvent = DrawEvent(kind = DrawEventKind.CLEARED, ids = listOf("save"), by = "user")
        val drawEnv = ProtocolJson.decodeEnvelope(ProtocolJson.encodeEnvelope(EventType.DRAW_EVENT, drawEvent))
        assertEquals(drawEvent, ProtocolJson.decodeData<DrawEvent>(drawEnv))

        val cmdResults = ComputerCommandResults(
            results = listOf(
                CommandResult(
                    cmdId = "0001",
                    ok = true,
                    at = 1.25,
                    observed = buildJsonObject {
                        put("via", JsonPrimitive("dry-run"))
                        put("planned", JsonArray(listOf(JsonPrimitive("click 10 20"))))
                    },
                ),
            ),
        )
        val resEnv = ProtocolJson.decodeEnvelope(ProtocolJson.encodeEnvelope(EventType.COMPUTER_COMMAND_RESULTS, cmdResults))
        assertEquals("dry-run", resEnv.data["results"]?.jsonArray?.get(0)?.jsonObject?.get("observed")?.jsonObject?.get("via")?.jsonPrimitive?.content)

        val brainCreatedJson = """
            {"type":"session.created","id":"e1","session":"s_1","ts":0.1,
             "data":{"session":"s_1","brain":"freefall/0.2","provider":"fake:demo","decider":"local","stt":"off","voice_local":false}}
        """.trimIndent()
        val created = ProtocolJson.decodeData<SessionCreated>(ProtocolJson.decodeEnvelope(brainCreatedJson))
        assertEquals("s_1", created.session)
        assertEquals("fake:demo", created.provider)
        assertNull(created.ownerProof)

        val commandsJson = """
            {"type":"computer.commands","id":"e2","session":"s_1","ts":0.5,
             "data":{"cmds":[{"cmd_id":"0001","line":"press #2","mode":"background","element":{"table":"t1","n":2}}]}}
        """.trimIndent()
        val cmds = ProtocolJson.decodeData<ComputerCommands>(ProtocolJson.decodeEnvelope(commandsJson))
        assertEquals(1, cmds.cmds.size)
        assertEquals(Mode.BACKGROUND, cmds.cmds[0].mode)
        assertEquals(2, cmds.cmds[0].element?.n)

        val errJson = """
            {"type":"error","id":"e3","session":"s_1","ts":0.6,
             "data":{"code":"audio","message":"No speech key","speech_fallback":true}}
        """.trimIndent()
        val err = ProtocolJson.decodeData<ErrorPayload>(ProtocolJson.decodeEnvelope(errJson))
        assertEquals("audio", err.code)
        assertEquals(true, err.speechFallback)

        val stateEnv = ProtocolJson.decodeEnvelope(
            ProtocolJson.encodeEnvelope(EventType.CLIENT_STATE, ClientState(driveConsent = true)),
        )
        assertTrue(stateEnv.data.containsKey("held"))
        assertTrue(stateEnv.data.containsKey("pointer"))
        assertEquals(true, stateEnv.data["drive_consent"]?.jsonPrimitive?.content?.toBooleanStrict())
    }

    @Test
    fun mediaHeaderMatchesStructPackBigEndianLayout() {
        // Mirrors struct.pack(">BdI", 1, 0.5, 17) from clients/core/src/media.rs
        val payload = "jpeg".toByteArray(Charsets.US_ASCII)
        val packet = MediaHeader.encode(MediaKind.SCREEN_FRAME, 0.5, 17L, payload)
        val expectedHeader = byteArrayOf(1, 0x3f, 0xe0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 17)
        assertEquals(13 + payload.size, packet.size)
        assertArrayEquals(expectedHeader, packet.copyOfRange(0, 13))

        val decoded = MediaHeader.decode(packet)
        assertEquals(MediaKind.SCREEN_FRAME, decoded.kind)
        assertEquals(0.5, decoded.ts, 0.0)
        assertEquals(17L, decoded.seq)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun mediaHeaderHandlesMaxUint32Sequence() {
        val packet = MediaHeader.encode(MediaKind.AUDIO_IN, 42.25, MediaHeader.MAX_UINT32, byteArrayOf(1, 2))
        val decoded = MediaHeader.decode(packet)
        assertEquals(MediaKind.AUDIO_IN, decoded.kind)
        assertEquals(MediaHeader.MAX_UINT32, decoded.seq)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mediaHeaderRejectsShortFrame() {
        MediaHeader.decode(byteArrayOf(1, 2, 3, 4, 5))
    }

    @Test(expected = IllegalArgumentException::class)
    fun mediaHeaderRejectsUnknownKind() {
        val bad = byteArrayOf(99, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        MediaHeader.decode(bad)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mediaHeaderRejectsNonFiniteTimestamp() {
        MediaHeader.encode(MediaKind.VOICE_OUT, Double.NaN, 1L, ByteArray(0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun mediaHeaderRejectsNegativeTimestamp() {
        MediaHeader.encode(MediaKind.VOICE_OUT, -0.1, 1L, ByteArray(0))
    }

    @Test
    fun ownerProofMatchesPythonAndRustVectors() {
        // Test vectors from clients/core/src/owner.rs (verified against server/__init__.py)
        val token = "t".repeat(32)
        val nonce = "n".repeat(32)
        val expectedApp = "414478ee5e3b3849c5c20943ae231d5df63f434a806eda17eb925f534425b349"
        val expectedBrain = "7347298f512ba4252d77c5c7b308848cf08b82624d70ba197e0e83f342a32351"

        val app = OwnerProof.proof(token, OwnerProof.Role.APP, nonce)
        val brain = OwnerProof.proof(token, OwnerProof.Role.BRAIN, nonce)
        assertEquals(expectedApp, app)
        assertEquals(expectedBrain, brain)
        assertTrue(OwnerProof.matches(app, expectedApp))
        assertFalse(OwnerProof.matches(app, brain))
        assertFalse(OwnerProof.matches(app, "short"))
        assertTrue(OwnerProof.isValidProofHex(app))
        assertTrue(OwnerProof.isValidNonce(nonce))
    }

    @Test
    fun ownerProofRandomNonceIsFreshAndValid() {
        val a = OwnerProof.randomNonce()
        val b = OwnerProof.randomNonce()
        assertEquals(64, a.length)
        assertTrue(OwnerProof.isValidNonce(a))
        assertNotEquals(a, b)
    }
}

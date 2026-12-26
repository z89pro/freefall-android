package dev.freefall.android.session

import dev.freefall.android.core.AgentSettings
import dev.freefall.android.core.CapturedFrame
import dev.freefall.android.core.ConsentStore
import dev.freefall.android.core.FakeAccessibilityBackend
import dev.freefall.android.core.FakeScreenCaptureBackend
import dev.freefall.android.core.InMemoryConsentPersistence
import dev.freefall.android.protocol.EventType
import dev.freefall.android.protocol.MediaHeader
import dev.freefall.android.protocol.MediaKind
import dev.freefall.android.protocol.Mode
import dev.freefall.android.protocol.OwnerProof
import dev.freefall.android.protocol.ProtocolJson
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class FreefallSessionClientTest {
    private lateinit var server: MockWebServer
    private var activeServerSocket: WebSocket? = null

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { activeServerSocket?.cancel() }
        activeServerSocket = null
        server.shutdown()
    }

    private fun waitFor(timeoutMs: Long = 3000L, predicate: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(15L)
        }
        return predicate()
    }

    @Test
    fun offlineDemoPlansLocallyWithoutNetworkAndFiltersPasswords() {
        val client = FreefallSessionClient(consentStore = ConsentStore(InMemoryConsentPersistence()))
        client.startOfflineDemo()

        val initial = client.state.value
        assertEquals(ConnectionState.OFFLINE_DEMO, initial.connectionState)
        assertTrue(initial.isOfflineDemo)
        assertEquals(Mode.DRY_RUN, initial.mode)

        client.sendText("press Send")
        val updated = client.state.value
        assertTrue(updated.lastAnswer.orEmpty().contains("Offline dry-run"))
        assertTrue(updated.feed.none { it.text.contains("top-secret-password") || it.text.contains("secret-descendant") })
        client.disconnect()
    }

    @Test
    fun connectSendsAndroidPlatformGatesFramesOnConsentAndValidatesCommands() {
        val receivedText = LinkedBlockingQueue<String>()
        val receivedBinary = LinkedBlockingQueue<ByteString>()
        var serverSocket: WebSocket? = null

        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    activeServerSocket = webSocket
                    serverSocket = webSocket
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    receivedText.add(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    receivedBinary.add(bytes)
                }
            }),
        )

        val wsUrl = server.url("/v1/session").toString().replace("http://", "ws://")
        val consent = ConsentStore(InMemoryConsentPersistence())
        val fakeAx = FakeAccessibilityBackend()
        val client = FreefallSessionClient(
            consentStore = consent,
            accessibilityBackend = fakeAx,
            screenCaptureBackend = FakeScreenCaptureBackend(),
        )
        client.connect(AgentSettings(brainUrl = wsUrl, mode = Mode.DRY_RUN))

        val createRaw = receivedText.poll(3, TimeUnit.SECONDS)
        assertNotNull("Expected session.create", createRaw)
        val createEnv = ProtocolJson.decodeEnvelope(createRaw!!)
        assertEquals(EventType.SESSION_CREATE, createEnv.type)
        assertEquals("android", createEnv.data["platform"]?.toString()?.trim('"'))
        assertEquals("dry-run", createEnv.data["mode"]?.toString()?.trim('"'))

        // Brain replies with session.created naming a hosted provider
        serverSocket!!.send(
            """{"type":"session.created","id":"b1","session":"s_test","ts":0.1,"data":{"session":"s_test","brain":"freefall/0.2","provider":"anthropic:claude","decider":"local","stt":"off","voice_local":false}}""",
        )
        assertTrue(waitFor { client.state.value.pendingDisclosure != null })
        assertFalse(client.state.value.consentGranted)

        // Frame MUST be blocked before consent is granted
        val blocked = client.sendFrame(CapturedFrame(FakeScreenCaptureBackend.MINIMAL_JPEG, 1080, 2400, 0.2))
        assertFalse("Frames must not be sent before consent", blocked)
        assertNull(receivedBinary.poll(200, TimeUnit.MILLISECONDS))

        // Accept disclosure -> frames now flow with valid 13-byte header
        client.acceptPendingDisclosure()
        assertTrue(client.state.value.consentGranted)
        assertTrue(client.sendFrame(CapturedFrame(FakeScreenCaptureBackend.MINIMAL_JPEG, 1080, 2400, 0.3)))
        val bin = receivedBinary.poll(2, TimeUnit.SECONDS)
        assertNotNull("Expected binary frame after consent", bin)
        val decoded = MediaHeader.decode(bin!!.toByteArray())
        assertEquals(MediaKind.SCREEN_FRAME, decoded.kind)
        assertEquals(1L, decoded.seq)

        // Confirm request dismissed defaults to approved = false
        serverSocket!!.send(
            """{"type":"confirm.request","id":"b2","session":"s_test","ts":0.4,"data":{"confirm_id":"cf1","cmd_id":"0009","summary":"delete note","countdown_s":30}}""",
        )
        assertTrue(waitFor { client.state.value.pendingConfirm?.confirmId == "cf1" })
        client.dismissPendingConfirm()
        val replyRaw = waitForEnvelope(receivedText, EventType.CONFIRM_REPLY)
        assertNotNull(replyRaw)
        assertEquals("false", replyRaw!!.data["approved"]?.toString())

        // AX query filters password nodes and descendants
        serverSocket!!.send(
            """{"type":"ax.query","id":"b3","session":"s_test","ts":0.5,"data":{"query_id":"q1"}}""",
        )
        val axRaw = waitForEnvelope(receivedText, EventType.AX_RESULT)
        assertNotNull(axRaw)
        val axStr = axRaw!!.data.toString()
        assertTrue(axStr.contains("Send"))
        assertFalse(axStr.contains("top-secret-password"))
        assertFalse(axStr.contains("secret-descendant"))

        // Switch to Guide mode: acting command must be refused client-side
        client.updateMode(Mode.GUIDE)
        serverSocket!!.send(
            """{"type":"computer.commands","id":"b4","session":"s_test","ts":0.6,"data":{"cmds":[{"cmd_id":"c1","line":"tap 10 20"}]}}""",
        )
        val cmdRes = waitForEnvelope(receivedText, EventType.COMPUTER_COMMAND_RESULTS)
        assertNotNull(cmdRes)
        assertTrue(cmdRes!!.data.toString().contains("guide mode never acts"))
        assertTrue(fakeAx.performedActions.isEmpty())
        assertTrue(fakeAx.performedGestures.isEmpty())

        client.emergencyStop("test stop")
        assertEquals(ConnectionState.STOPPED, client.state.value.connectionState)
    }

    @Test
    fun rejectsBrainWithMismatchedOwnerProof() {
        val receivedText = LinkedBlockingQueue<String>()
        var serverSocket: WebSocket? = null

        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    activeServerSocket = webSocket
                    serverSocket = webSocket
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    receivedText.add(text)
                }
            }),
        )

        val wsUrl = server.url("/v1/session").toString().replace("http://", "ws://")
        val token = "a".repeat(40)
        val client = FreefallSessionClient(consentStore = ConsentStore(InMemoryConsentPersistence()))
        client.connect(AgentSettings(brainUrl = wsUrl, ownerToken = token))

        val createRaw = receivedText.poll(3, TimeUnit.SECONDS)!!
        val createEnv = ProtocolJson.decodeEnvelope(createRaw)
        val nonce = createEnv.data["owner_nonce"]!!.toString().trim('"')
        val appProof = createEnv.data["owner_proof"]!!.toString().trim('"')
        assertEquals(OwnerProof.proof(token, OwnerProof.Role.APP, nonce), appProof)

        val wrongBrainProof = "0".repeat(64)
        serverSocket!!.send(
            """{"type":"session.created","id":"b1","session":"s_bad","ts":0.1,"data":{"session":"s_bad","brain":"freefall/0.2","owner_proof":"$wrongBrainProof"}}""",
        )

        assertTrue(waitFor { client.state.value.connectionState == ConnectionState.ERROR })
        assertTrue(client.state.value.errorMessage.orEmpty().contains("Owner proof mismatch"))
    }

    @Test
    fun headlessConfirmRequestAutoDeniesWhenNotInteractive() {
        val receivedText = LinkedBlockingQueue<String>()
        var serverSocket: WebSocket? = null

        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    activeServerSocket = webSocket
                    serverSocket = webSocket
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    receivedText.add(text)
                }
            }),
        )

        val wsUrl = server.url("/v1/session").toString().replace("http://", "ws://")
        val client = FreefallSessionClient(
            consentStore = ConsentStore(InMemoryConsentPersistence()),
            confirmPolicyWhenHeadless = dev.freefall.android.core.ConfirmPolicy.DENY,
        )
        client.setInteractiveUi(false)
        client.connect(AgentSettings(brainUrl = wsUrl, mode = Mode.DRY_RUN))

        assertNotNull(waitForEnvelope(receivedText, EventType.SESSION_CREATE))
        serverSocket!!.send(
            """{"type":"session.created","id":"b1","session":"s_hl","ts":0.1,"data":{"session":"s_hl","brain":"freefall/0.2","provider":"local"}}""",
        )
        assertTrue(waitFor { client.state.value.connectionState == ConnectionState.CONNECTED })

        serverSocket!!.send(
            """{"type":"confirm.request","id":"b2","session":"s_hl","ts":0.2,"data":{"confirm_id":"cf_auto","cmd_id":"0012","summary":"tap buy","countdown_s":30}}""",
        )
        val reply = waitForEnvelope(receivedText, EventType.CONFIRM_REPLY)
        assertNotNull("Expected automatic confirm.reply in headless mode", reply)
        assertEquals("cf_auto", reply!!.data["confirm_id"]?.toString()?.trim('"'))
        assertEquals("false", reply.data["approved"]?.toString())
        assertNull(client.state.value.pendingConfirm)
        client.disconnect()
    }

    @Test
    fun directApiConnectGatesOnConsentAndNamesHost() {
        val keys = dev.freefall.android.direct.InMemoryApiKeyStore(
            mapOf(dev.freefall.android.direct.DirectProvider.GEMINI to "AIzaSyTestOnlyKey123456"),
        )
        val client = FreefallSessionClient(
            consentStore = ConsentStore(InMemoryConsentPersistence()),
            apiKeyStore = keys,
        )
        client.connect(
            AgentSettings(
                connectionMode = dev.freefall.android.direct.ConnectionMode.DIRECT_API,
                directProvider = dev.freefall.android.direct.DirectProvider.GEMINI,
                directModel = "gemini-2.5-flash",
            ),
        )
        val st = client.state.value
        assertEquals(ConnectionState.CONNECTED, st.connectionState)
        assertFalse(st.consentGranted)
        assertNotNull(st.pendingDisclosure)
        assertTrue(st.pendingDisclosure!!.summary.contains("generativelanguage.googleapis.com"))
        // Frame must not be accepted before consent
        assertFalse(client.sendFrame(CapturedFrame(FakeScreenCaptureBackend.MINIMAL_JPEG, 1080, 2400, 0.1)))

        client.acceptPendingDisclosure()
        assertTrue(client.state.value.consentGranted)
        assertTrue(client.sendFrame(CapturedFrame(FakeScreenCaptureBackend.MINIMAL_JPEG, 1080, 2400, 0.2)))
        client.disconnect()
    }

    @Test
    fun customProviderResolvesSlotKeyAndDisplaysName() {
        val keys = dev.freefall.android.direct.InMemoryApiKeyStore()
        val slot = dev.freefall.android.direct.ApiKeyStore.customKeySlot("groq-1")
        keys.saveKeyForId(slot, "gsk-test-slot-secret-1234")
        val client = FreefallSessionClient(
            consentStore = ConsentStore(InMemoryConsentPersistence()),
            apiKeyStore = keys,
        )
        client.connect(
            AgentSettings(
                connectionMode = dev.freefall.android.direct.ConnectionMode.DIRECT_API,
                directProvider = dev.freefall.android.direct.DirectProvider.CUSTOM_OPENAI,
                directModel = "llama-3.3-70b-versatile",
                directCustomBaseUrl = "https://api.groq.com/openai/v1",
                customProviderId = "groq-1",
                customProviderName = "Groq",
            ),
        )
        val st = client.state.value
        assertEquals(ConnectionState.CONNECTED, st.connectionState)
        assertEquals("Groq", st.customProviderName)
        assertEquals("groq-1", st.customProviderId)
        assertNotNull(st.pendingDisclosure)
        assertTrue(st.pendingDisclosure!!.summary.contains("Groq"))
        assertTrue(st.pendingDisclosure!!.summary.contains("api.groq.com"))
        client.disconnect()
    }

    @Test
    fun instantLiveCommandsExecuteImmediatelyAndOpenApps() {
        val fakeAx = FakeAccessibilityBackend()
        val client = FreefallSessionClient(
            consentStore = ConsentStore(InMemoryConsentPersistence()),
            accessibilityBackend = fakeAx,
        )
        client.updateSettings(AgentSettings(mode = Mode.BACKGROUND))

        // Runs immediately even before connecting to any cloud API.
        client.sendText("open YouTube")
        client.sendText("WhatsApp kholo")
        client.sendText("scroll down")
        client.sendText("go back")

        val actions = fakeAx.performedActions.map { it.second }
        assertEquals(
            listOf(
                dev.freefall.android.core.AxAction.OpenApp("YouTube"),
                dev.freefall.android.core.AxAction.OpenApp("WhatsApp"),
                dev.freefall.android.core.AxAction.Scroll(0, 600),
                dev.freefall.android.core.AxAction.Back,
            ),
            actions,
        )
        assertTrue(client.state.value.lastAnswer?.contains("Done:") == true)

        // "open #3" must stay mapped to element tap rather than app launch.
        val tapEl = dev.freefall.android.core.InstantCommandParser.parse("open #3")
        assertEquals(3, tapEl?.targetElementNumber)
        assertEquals(dev.freefall.android.core.AxAction.Click, tapEl?.action)

        // Unknown prompt while disconnected must show a clear error instead of silently dropping.
        client.sendText("summarize my unread chats")
        assertTrue(client.state.value.feed.any { it.kind == FeedKind.ERROR && it.text.contains("API key") })
    }

    private fun waitForEnvelope(
        queue: LinkedBlockingQueue<String>,
        expectedType: String,
        timeoutMs: Long = 3000L,
    ): dev.freefall.android.protocol.Envelope? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(10L)
            val raw = queue.poll(remaining, TimeUnit.MILLISECONDS) ?: return null
            val env = ProtocolJson.decodeEnvelope(raw)
            if (env.type == expectedType) return env
        }
        return null
    }
}

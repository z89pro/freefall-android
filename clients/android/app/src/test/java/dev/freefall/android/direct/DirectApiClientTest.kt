package dev.freefall.android.direct

import dev.freefall.android.core.AxAction
import dev.freefall.android.core.InstantCommandParser
import dev.freefall.android.protocol.Mode
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DirectApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: DirectProviderClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = DirectProviderClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun refusesCleartextRemoteHttpEndpoints() = runTest {
        val err = DirectProviderClient.validateEndpointUrl("http://api.openai.com/v1")
        assertNotNull(err)
        assertTrue(err!!.contains("https://"))

        assertNull(DirectProviderClient.validateEndpointUrl("https://api.openai.com/v1"))
        assertNull(DirectProviderClient.validateEndpointUrl("http://127.0.0.1:11434/v1", requiresApiKey = false))
        assertNull(DirectProviderClient.validateEndpointUrl("http://10.0.2.2:8080/v1", requiresApiKey = false))
    }

    @Test
    fun openAiCustomEndpointSendsBearerHeaderParsesCommandsAndRedactsErrors() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"Scrolling down for you.\nCMD: scroll 0 600\nCMD: back"}}]}"""),
        )
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val config = DirectApiConfig(
            provider = DirectProvider.CUSTOM_OPENAI,
            model = "gpt-4.1-mini",
            customBaseUrl = baseUrl,
        )
        val secretKey = "sk-super-secret-test-key-999999"
        val res = client.sendTurn(
            config = config,
            apiKey = secretKey,
            userText = "Scroll down and go back",
            jpegFrame = byteArrayOf(1, 2, 3, 4),
            axSummary = "#1 button \"Send\"",
            mode = Mode.DRY_RUN,
            lowRamMode = false,
        )
        assertNull(res.error)
        assertEquals("Scrolling down for you.", res.replyText)
        assertEquals(listOf("scroll 0 600", "back"), res.proposedCommands)

        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer $secretKey", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue("Expected image_url in multimodal request", body.contains("data:image/jpeg;base64,"))
    }

    @Test
    fun lowRamModeSkipsJpegFrameAndCapsAxSummary() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"OK from local model."}}]}"""),
        )
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val config = DirectApiConfig(
            provider = DirectProvider.LOCAL_OLLAMA,
            model = "gemma3:1b",
            customBaseUrl = baseUrl,
        )
        val longAx = "#1 text \"" + "a".repeat(2000) + "\""
        val res = client.sendTurn(
            config = config,
            apiKey = "",
            userText = "What is visible?",
            jpegFrame = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
            axSummary = longAx,
            mode = Mode.DRY_RUN,
            lowRamMode = true,
        )
        assertNull(res.error)
        assertEquals("OK from local model.", res.replyText)

        val req = server.takeRequest()
        assertNull("No Authorization header expected for no-key local server", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertFalse("lowRamMode must NOT attach screenshot bytes", body.contains("image_url"))
        assertFalse("lowRamMode must cap AX summary tightly", body.contains("a".repeat(1200)))
    }

    @Test
    fun geminiRequestUsesHeaderNeverQueryParamAndParsesReply() {
        val config = DirectApiConfig(provider = DirectProvider.GEMINI, model = "gemini-2.5-flash")
        val key = "AIzaSyFakeKeyForUnitTest1234567890"
        val req = client.buildTurnRequest(
            config = config,
            apiKey = key,
            systemPrompt = "sys",
            userText = "hello",
            jpegFrame = byteArrayOf(1, 2, 3),
            maxOutputTokens = 64,
        )
        assertEquals("generativelanguage.googleapis.com", req.url.host)
        assertFalse("API key must never be in query string", req.url.toString().contains(key))
        assertEquals(key, req.header("x-goog-api-key"))

        val parsed = client.parseAssistantText(
            DirectProvider.GEMINI,
            """{"candidates":[{"content":{"parts":[{"text":"Hello from Gemini\nCMD: home"}]}}]}""",
        )
        val (reply, cmds) = client.parseReplyAndCommands(parsed)
        assertEquals("Hello from Gemini", reply)
        assertEquals(listOf("home"), cmds)
    }

    @Test
    fun anthropicRequestUsesApiKeyAndVersionHeaders() {
        val config = DirectApiConfig(provider = DirectProvider.ANTHROPIC, model = "claude-sonnet-4-20250514")
        val key = "sk-ant-test-key-abcdef123456"
        val req = client.buildTurnRequest(
            config = config,
            apiKey = key,
            systemPrompt = "sys",
            userText = "hi",
            jpegFrame = null,
            maxOutputTokens = 64,
        )
        assertEquals("api.anthropic.com", req.url.host)
        assertEquals(key, req.header("x-api-key"))
        assertEquals(DirectProviderClient.ANTHROPIC_VERSION, req.header("anthropic-version"))

        val parsed = client.parseAssistantText(
            DirectProvider.ANTHROPIC,
            """{"content":[{"type":"text","text":"Hi there!\nCMD: back"}]}""",
        )
        val (reply, cmds) = client.parseReplyAndCommands(parsed)
        assertEquals("Hi there!", reply)
        assertEquals(listOf("back"), cmds)
    }

    @Test
    fun errorMessagesNeverLeakApiKey() = runTest {
        val secretKey = "sk-leak-check-1234567890"
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided: $secretKey"}}"""),
        )
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val config = DirectApiConfig(
            provider = DirectProvider.CUSTOM_OPENAI,
            model = "gpt-4.1-mini",
            customBaseUrl = baseUrl,
        )
        val res = client.testKey(config, secretKey)
        assertFalse(res.ok)
        assertFalse("Key leaked in testKey error: ${res.message}", res.message.contains(secretKey))
        assertTrue(res.message.contains("[REDACTED]"))
    }

    @Test
    fun inMemoryKeyStoreCrudAndNoKeyLocalTest() = runTest {
        val store = InMemoryApiKeyStore()
        assertFalse(store.hasKey(DirectProvider.GEMINI))
        store.saveKey(DirectProvider.GEMINI, "  abc123  ")
        assertTrue(store.hasKey(DirectProvider.GEMINI))
        assertEquals("abc123", store.getKey(DirectProvider.GEMINI))
        assertEquals(setOf(DirectProvider.GEMINI), store.configuredProviders())
        store.deleteKey(DirectProvider.GEMINI)
        assertFalse(store.hasKey(DirectProvider.GEMINI))

        // Local llama.cpp testKey succeeds with empty key
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"OK"}}]}"""),
        )
        val localCfg = DirectApiConfig(
            provider = DirectProvider.LOCAL_LLAMACPP,
            model = "qwen3:1.7b",
            customBaseUrl = server.url("/v1").toString().trimEnd('/'),
        )
        val ping = client.testKey(localCfg, "")
        assertTrue(ping.ok)
    }

    @Test
    fun instantCommandParserSupportsEnglishAndHinglish() {
        assertEquals("scroll 0 600", InstantCommandParser.parse("Scroll down")?.commandLine)
        assertEquals("scroll 0 -600", InstantCommandParser.parse("upar jao")?.commandLine)
        assertEquals("back", InstantCommandParser.parse("peeche jao")?.commandLine)
        assertEquals("home", InstantCommandParser.parse("go home")?.commandLine)
        assertEquals("app_switch", InstantCommandParser.parse("recent apps")?.commandLine)
        val tap = InstantCommandParser.parse("tap #4")
        assertEquals("press #4", tap?.commandLine)
        assertEquals(4, tap?.targetElementNumber)
        val typed = InstantCommandParser.parse("type hello world")
        assertEquals("type \"hello world\"", typed?.commandLine)
        assertEquals(AxAction.SetText("hello world"), typed?.action)
        assertTrue(InstantCommandParser.parse("read screen")?.isReadScreen == true)
        assertNull(InstantCommandParser.parse("Explain quantum entanglement simply"))
    }
}

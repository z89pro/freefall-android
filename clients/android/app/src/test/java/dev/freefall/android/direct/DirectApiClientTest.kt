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

    @Test
    fun geminiModelsParsingFiltersGenerateContentAndRanksLatestFirst() {
        val parsed = client.parseModelsResponse(
            DirectProvider.GEMINI,
            """{
                "models": [
                    {"name": "models/text-embedding-004", "displayName": "Embed", "supportedGenerationMethods": ["embedContent"]},
                    {"name": "models/gemini-1.5-pro", "displayName": "Gemini 1.5 Pro", "supportedGenerationMethods": ["generateContent"]},
                    {"name": "models/gemini-2.5-flash", "displayName": "Gemini 2.5 Flash", "supportedGenerationMethods": ["generateContent"], "inputTokenLimit": 1000000}
                ]
            }""",
        )
        assertFalse("Embedding model must be filtered out", parsed.any { it.id.contains("embedding") })
        assertTrue("models/ prefix must be stripped", parsed.any { it.id == "gemini-2.5-flash" && it.isLatestPreferred && it.contextHint == "1M ctx" })
    }

    @Test
    fun anthropicModelsParsingAndHeadersWork() {
        val parsed = client.parseModelsResponse(
            DirectProvider.ANTHROPIC,
            """{
                "data": [
                    {"id": "claude-sonnet-4-20250514", "display_name": "Claude Sonnet 4"},
                    {"id": "claude-3-5-haiku-20241022", "display_name": "Claude 3.5 Haiku"}
                ]
            }""",
        )
        assertEquals(2, parsed.size)
        assertEquals("claude-sonnet-4-20250514", parsed[0].id)
        assertTrue(parsed[0].isLatestPreferred)
        assertEquals("Claude Sonnet 4", parsed[0].displayName)
    }

    @Test
    fun ollamaFetchFallsBackToApiTagsWhenV1ModelsReturns404() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"models":[{"name":"llama3.2:3b"},{"name":"gemma3:1b"},{"name":"qwen3:1.7b"}]}""",
            ),
        )
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val cfg = DirectApiConfig(provider = DirectProvider.LOCAL_OLLAMA, customBaseUrl = baseUrl)
        val res = client.fetchModels(cfg, apiKey = "")
        assertTrue(res.ok)
        assertEquals(3, res.models.size)
        assertEquals("gemma3:1b", res.models.first().id)
        assertEquals("/v1/models", server.takeRequest().path)
        assertEquals("/api/tags", server.takeRequest().path)
    }

    @Test
    fun fetchAndProbeModelsSelectsFastestActiveAndLeavesUnprobedUnknown() = runTest {
        val slowModel = "gpt-4.1-mini"
        val fastModel = "gpt-4.1"
        val deadModel = "gpt-4o-mini"
        val extraModel = "extra-unprobed-model"

        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                if (request.path == "/v1/models") {
                    return MockResponse().setResponseCode(200).setBody(
                        """{"data":[{"id":"$slowModel"},{"id":"$fastModel"},{"id":"$deadModel"},{"id":"$extraModel"}]}""",
                    )
                }
                val body = request.body.readUtf8()
                return when {
                    body.contains("\"$slowModel\"") -> {
                        Thread.sleep(140)
                        MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"OK"}}]}""")
                    }
                    body.contains("\"$fastModel\"") -> {
                        Thread.sleep(10)
                        MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"OK"}}]}""")
                    }
                    body.contains("\"$deadModel\"") -> {
                        MockResponse().setResponseCode(404).setBody("""{"error":{"message":"model not active"}}""")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"OK"}}]}""")
                }
            }
        }

        val cfg = DirectApiConfig(
            provider = DirectProvider.CUSTOM_OPENAI,
            customBaseUrl = server.url("/v1").toString().trimEnd('/'),
            customProviderName = "MyFastHost",
        )
        val res = client.fetchAndProbeModels(cfg, apiKey = "sk-test-probe-key-1234", maxProbeCount = 3)
        assertTrue(res.ok)
        assertEquals(4, res.models.size)
        assertEquals(2, res.activeCount)
        assertEquals(1, res.inactiveCount)
        assertEquals(fastModel, res.bestModelId)
        assertTrue(res.models.first { it.id == fastModel }.isFastest)
        assertEquals(ModelHealthStatus.ACTIVE, res.models.first { it.id == fastModel }.status)
        assertEquals(ModelHealthStatus.ACTIVE, res.models.first { it.id == slowModel }.status)
        assertEquals(ModelHealthStatus.INACTIVE, res.models.first { it.id == deadModel }.status)
        assertEquals(ModelHealthStatus.UNKNOWN, res.models.first { it.id == extraModel }.status)
        assertTrue(res.models.first().id == fastModel)
    }

    @Test
    fun probeModelRedactsLeakedKeyAndFetchRefusesCleartextRemoteHttp() = runTest {
        val cleartextCfg = DirectApiConfig(
            provider = DirectProvider.CUSTOM_OPENAI,
            customBaseUrl = "http://api.groq.com/openai/v1",
        )
        val fetchErr = client.fetchModels(cleartextCfg, "sk-secret-12345678")
        assertFalse(fetchErr.ok)
        assertTrue(fetchErr.message.contains("https://"))

        val probeErr = client.probeModel(cleartextCfg, "sk-secret-12345678", "llama-3.3-70b-versatile")
        assertEquals(ModelHealthStatus.INACTIVE, probeErr.status)
        assertTrue(probeErr.errorNote.orEmpty().contains("https://"))

        val secret = "sk-probe-leak-987654321"
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Bad key $secret"}}"""),
        )
        val cfg = DirectApiConfig(
            provider = DirectProvider.CUSTOM_OPENAI,
            customBaseUrl = server.url("/v1").toString().trimEnd('/'),
        )
        val probed = client.probeModel(cfg, secret, "gpt-4.1-mini")
        assertEquals(ModelHealthStatus.INACTIVE, probed.status)
        assertFalse(probed.errorNote.orEmpty().contains(secret))
        assertTrue(probed.errorNote.orEmpty().contains("[REDACTED]"))
    }

    @Test
    fun customProviderSlotsAndJsonRoundTripWork() {
        val store = InMemoryApiKeyStore()
        val slot = ApiKeyStore.customKeySlot("groq-1")
        assertEquals("custom:groq-1", slot)
        store.saveKeyForId(slot, "  gsk_secret_value  ")
        assertTrue(store.hasKeyForId(slot))
        assertEquals("gsk_secret_value", store.getKeyForId(slot))
        store.deleteKeyForId(slot)
        assertFalse(store.hasKeyForId(slot))

        val profiles = listOf(
            CustomProviderProfile(id = "groq-1", name = "Groq", baseUrl = "https://api.groq.com/openai/v1/", selectedModel = "llama-3.3-70b-versatile"),
            CustomProviderProfile(id = "ds-1", name = "DeepSeek", baseUrl = "https://api.deepseek.com/v1", selectedModel = "deepseek-chat"),
        )
        val memStore = InMemoryCustomProviderStore(profiles)
        assertEquals(2, memStore.listProfiles().size)
        assertEquals("https://api.groq.com/openai/v1", memStore.getProfile("groq-1")?.baseUrl)

        val encoded = CustomProviderJson.encodeProfiles(memStore.listProfiles())
        val decoded = CustomProviderJson.decodeProfiles(encoded)
        assertEquals(2, decoded.size)
        assertEquals("DeepSeek", decoded[1].name)
        assertEquals(emptyList<CustomProviderProfile>(), CustomProviderJson.decodeProfiles("not json"))
    }
}

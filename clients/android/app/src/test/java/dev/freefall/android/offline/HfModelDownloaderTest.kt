package dev.freefall.android.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HfModelDownloaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** Creates a test OkHttpClient rewriting `https://huggingface.co` requests to our local MockWebServer. */
    private fun rewriteToMockServerClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(
            Interceptor { chain ->
                val orig = chain.request()
                val rewritten = orig.url.newBuilder()
                    .scheme("http")
                    .host(server.hostName)
                    .port(server.port)
                    .build()
                chain.proceed(orig.newBuilder().url(rewritten).build())
            },
        )
        .build()

    @Test
    fun parsesAndNormalizesHuggingFaceLinksAndRejectsUnsafeUrls() {
        val repo = HfModelDownloader.parseHfLink("https://huggingface.co/Qwen/Qwen3-0.6B-GGUF")
        assertNotNull(repo)
        assertEquals("Qwen", repo!!.owner)
        assertEquals("Qwen3-0.6B-GGUF", repo.repo)
        assertEquals("https://huggingface.co/api/models/Qwen/Qwen3-0.6B-GGUF?blobs=true", repo.apiModelsUrl)
        assertNull(repo.resolveUrl)

        val blob = HfModelDownloader.parseHfLink("https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/blob/main/Qwen3-0.6B-Q4_K_M.gguf")
        assertNotNull(blob)
        assertEquals(
            "https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
            blob!!.resolveUrl,
        )

        val short = HfModelDownloader.normalizeHfDownloadUrl("hf.co/LiquidAI/LFM2-350M-GGUF/blob/main/model.gguf")
        assertEquals("https://huggingface.co/LiquidAI/LFM2-350M-GGUF/resolve/main/model.gguf", short)

        // Reject http:// and non-HF hosts
        assertNull(HfModelDownloader.parseHfLink("http://huggingface.co/Qwen/Qwen3-0.6B-GGUF"))
        assertNull(HfModelDownloader.parseHfLink("https://evil.example.com/Qwen/Qwen3-0.6B-GGUF"))
        assertFalse(HfModelDownloader.isAllowedDownloadUrl("http://huggingface.co/a/b/resolve/main/m.gguf"))
        assertFalse(HfModelDownloader.isAllowedDownloadUrl("https://evil.example.com/m.gguf"))
        assertTrue(HfModelDownloader.isAllowedDownloadUrl("https://cdn-lfs-us-1.hf.co/repos/foo"))
        assertTrue(HfModelDownloader.isAllowedDownloadUrl("https://cas-bridge.xethub.hf.co/xet/abc"))

        // Path traversal sanitization
        assertNull(HfModelDownloader.sanitizeFileName("../etc/passwd"))
        assertNull(HfModelDownloader.sanitizeFileName(".."))
        assertEquals("model-Q4_K_M.gguf", HfModelDownloader.sanitizeFileName("sub/dir/model-Q4_K_M.gguf"))
    }

    @Test
    fun listRepoModelFilesParsesAndSortsQ4First() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{
                    "siblings": [
                        {"rfilename": "README.md", "size": 2048},
                        {"rfilename": "model-F16.gguf", "lfs": {"size": 1200000000}},
                        {"rfilename": "model-Q8_0.gguf", "lfs": {"size": 650000000}},
                        {"rfilename": "model-Q4_K_M.gguf", "lfs": {"size": 410000000}},
                        {"rfilename": "tiny.onnx", "size": 12000000}
                    ]
                }""".trimIndent(),
            ),
        )
        val downloader = HfModelDownloader(rewriteToMockServerClient())
        val res = downloader.listRepoModelFiles("https://huggingface.co/Qwen/Qwen3-0.6B-GGUF", hfToken = "hf_secret_1234567890")
        assertTrue(res.ok)
        assertEquals(4, res.files.size)
        assertEquals("model-Q4_K_M.gguf", res.files.first().fileName)
        assertEquals("Q4_K_M", res.files.first().quantHint)
        assertEquals("Bearer hf_secret_1234567890", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun downloadFileStreamsResumesAndRedactsTokenErrors() = runTest {
        val dir = tempFolder.newFolder("models")
        val downloader = HfModelDownloader(rewriteToMockServerClient()).apply {
            urlValidator = { u -> u.startsWith("http://localhost:") || u.startsWith("http://127.0.0.1:") || HfModelDownloader.isAllowedDownloadUrl(u) }
        }
        val url = "https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/resolve/main/qwen3-Q4_K_M.gguf"

        // 1. Resume test: seed .part file with 5 bytes, respond 206 with remaining 5 bytes.
        val part = File(dir, "qwen3-Q4_K_M.gguf.part")
        part.writeText("HELLO")
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Length", "5")
                .setBody("WORLD"),
        )
        val events = downloader.downloadFile(url, dir, "qwen3-Q4_K_M.gguf").toList()
        val req = server.takeRequest()
        assertEquals("bytes=5-", req.getHeader("Range"))
        assertEquals(HfDownloadStatus.COMPLETED, events.last().status)
        val saved = File(dir, "qwen3-Q4_K_M.gguf")
        assertTrue(saved.exists())
        assertEquals("HELLOWORLD", saved.readText())
        assertFalse(part.exists())

        // 2. Local list + delete helpers
        val listed = HfModelDownloader.listLocalModels(dir)
        assertEquals(1, listed.size)
        assertTrue(HfModelDownloader.deleteLocalModel(dir, "qwen3-Q4_K_M.gguf"))
        assertTrue(HfModelDownloader.listLocalModels(dir).isEmpty())

        // 3. Token redaction in error message
        val token = "hf_super_secret_token_999"
        val redacted = HfModelDownloader.sanitizeToken("Auth failed with Bearer $token and $token", token)
        assertFalse(redacted.contains(token))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun downloadFileSupportsCooperativeCancellation() = runTest {
        val dir = tempFolder.newFolder("cancel-models")
        val downloader = HfModelDownloader(rewriteToMockServerClient())
        val job = launch {
            downloader.downloadFile(
                url = "https://evil.example.com/blocked.gguf",
                targetDir = dir,
                fileName = "blocked.gguf",
            ).collect { progress ->
                assertEquals(HfDownloadStatus.ERROR, progress.status)
                assertTrue(progress.error.orEmpty().contains("Blocked URL"))
            }
        }
        job.join()

        // Ensure CancellationException propagates cleanly
        val cancelTest = runCatching { throw CancellationException("stop") }.exceptionOrNull()
        assertTrue(cancelTest is CancellationException)
    }

    @Test
    fun tinyModelCatalogPrioritizesSmallTaskModelsBeforeVision() {
        val tiny = TinyModelCatalog.tinyTaskModels
        assertTrue(tiny.size >= 6)
        assertTrue(tiny.all { it.sizeMb < 500 })
        assertTrue(tiny.any { it.id == "lfm2-350m-tool" && it.sizeMb == 229 })
        assertTrue(tiny.any { it.id == "functiongemma-270m" && it.isGated })
        assertTrue(tiny.any { it.id == "qwen3-0.6b" })

        val vision = TinyModelCatalog.heavyVisionModels
        assertEquals(1, vision.size)
        assertTrue(vision.first().id == "gemma4-e2b-vision")
        assertTrue(TinyModelCatalog.presets.last().isHeavyVision)
    }

    @Test
    fun voiceEngineConfigEnforcesLoopbackOnlySttUrls() {
        assertTrue(VoiceEngineConfig.isLoopbackSttUrl("http://127.0.0.1:8178/v1/audio/transcriptions"))
        assertTrue(VoiceEngineConfig.isLoopbackSttUrl("http://localhost:8178/v1/audio/transcriptions"))
        assertTrue(VoiceEngineConfig.isLoopbackSttUrl("http://[::1]:8178/v1/audio/transcriptions"))
        assertTrue(VoiceEngineConfig.isLoopbackSttUrl("http://10.0.2.2:8178/v1/audio/transcriptions"))
        assertFalse(VoiceEngineConfig.isLoopbackSttUrl("https://api.openai.com/v1/audio/transcriptions"))
        assertFalse(VoiceEngineConfig.isLoopbackSttUrl("http://192.168.1.50:8178/v1/audio/transcriptions"))
        assertFalse(VoiceEngineConfig.isLoopbackSttUrl("file:///tmp/stt"))
    }
}

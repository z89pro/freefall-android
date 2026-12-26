package dev.freefall.android.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Parsed representation of a Hugging Face model URL or repo link. */
data class ParsedHfLink(
    val owner: String,
    val repo: String,
    val filePath: String? = null,
    val revision: String = "main",
    val apiModelsUrl: String,
    val resolveUrl: String? = null,
)

/** One downloadable model artifact listed from a Hugging Face repo. */
data class HfModelFile(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val quantHint: String? = null,
) {
    val sizeMb: Double get() = sizeBytes / (1024.0 * 1024.0)
    val sizeLabel: String
        get() = when {
            sizeBytes <= 0L -> "Size unknown"
            sizeMb >= 1024.0 -> String.format(java.util.Locale.US, "%.2f GB", sizeMb / 1024.0)
            else -> String.format(java.util.Locale.US, "%.0f MB", sizeMb)
        }
}

/** Result of querying a Hugging Face repo's downloadable model weights. */
data class HfRepoListResult(
    val ok: Boolean,
    val owner: String = "",
    val repo: String = "",
    val files: List<HfModelFile> = emptyList(),
    val directFileUrl: String? = null,
    val message: String = "",
    val requiresToken: Boolean = false,
)

enum class HfDownloadStatus {
    DOWNLOADING,
    COMPLETED,
    CANCELLED,
    ERROR,
}

data class HfDownloadProgress(
    val fileName: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSec: Long,
    val status: HfDownloadStatus,
    val targetFile: File? = null,
    val error: String? = null,
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}

/** One downloaded model file stored inside the app's local models directory. */
data class LocalModelFile(
    val fileName: String,
    val file: File,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
) {
    val sizeLabel: String
        get() {
            val mb = sizeBytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
            } else {
                String.format(java.util.Locale.US, "%.1f MB", mb)
            }
        }
}

/**
 * Security-hardened Hugging Face model link parser, repo lister, and resumable OkHttp downloader.
 *
 * Security invariants:
 * - Allows ONLY `https://` URLs targeting `huggingface.co`, `hf.co`, and official HF CDN redirect hosts.
 * - Rejects `http://`, arbitrary hosts, and path-traversal filenames.
 * - Sends optional HF token only in `Authorization: Bearer` header and redacts it from every error message.
 * - Downloads stream via `.part` file with HTTP `Range` resume and cooperative cancellation.
 */
class HfModelDownloader(
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
) {
    /** Overridable strictly by unit tests targeting a loopback MockWebServer. */
    internal var urlValidator: (String) -> Boolean = Companion::isAllowedDownloadUrl

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Lists downloadable `.gguf`/`.onnx`/`.litertlm`/`.bin` artifacts for a Hugging Face repo URL. */
    suspend fun listRepoModelFiles(
        hfUrl: String,
        hfToken: String? = null,
    ): HfRepoListResult = withContext(Dispatchers.IO) {
        val parsed = parseHfLink(hfUrl)
            ?: return@withContext HfRepoListResult(
                ok = false,
                message = "Enter a valid https://huggingface.co/{owner}/{repo} URL.",
            )

        val cleanToken = hfToken?.trim().orEmpty()
        val reqBuilder = Request.Builder().url(parsed.apiModelsUrl).get()
        if (cleanToken.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $cleanToken")
        }

        try {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val isAuth = resp.code == 401 || resp.code == 403
                    val msg = if (isAuth) {
                        "HTTP ${resp.code}: Repo is gated or requires a valid Hugging Face token."
                    } else {
                        "HTTP ${resp.code}: ${sanitizeToken(extractErrorMsg(body), cleanToken)}"
                    }
                    return@withContext HfRepoListResult(
                        ok = false,
                        owner = parsed.owner,
                        repo = parsed.repo,
                        directFileUrl = parsed.resolveUrl,
                        message = msg,
                        requiresToken = isAuth,
                    )
                }

                val files = parseRepoSiblings(parsed.owner, parsed.repo, parsed.revision, body)
                val msg = when {
                    files.isNotEmpty() -> "Found ${files.size} model file(s) in ${parsed.owner}/${parsed.repo}."
                    parsed.resolveUrl != null -> "No model listing found; direct download link ready."
                    else -> "No .gguf, .onnx, .litertlm, or .bin files found in ${parsed.owner}/${parsed.repo}."
                }
                HfRepoListResult(
                    ok = true,
                    owner = parsed.owner,
                    repo = parsed.repo,
                    files = files,
                    directFileUrl = parsed.resolveUrl,
                    message = msg,
                )
            }
        } catch (e: Exception) {
            HfRepoListResult(
                ok = false,
                owner = parsed.owner,
                repo = parsed.repo,
                directFileUrl = parsed.resolveUrl,
                message = "Failed to query Hugging Face: ${sanitizeToken(e.message ?: e.javaClass.simpleName, cleanToken)}",
            )
        }
    }

    /** Streams a Hugging Face file download with `.part` HTTP Range resume and cooperative cancellation. */
    fun downloadFile(
        url: String,
        targetDir: File,
        fileName: String,
        hfToken: String? = null,
    ): Flow<HfDownloadProgress> = flow {
        val safeName = sanitizeFileName(fileName)
        if (safeName == null) {
            emit(
                HfDownloadProgress(
                    fileName = fileName,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    bytesPerSec = 0L,
                    status = HfDownloadStatus.ERROR,
                    error = "Invalid filename.",
                ),
            )
            return@flow
        }

        val normalizedUrl = normalizeHfDownloadUrl(url)
        if (!isAllowedDownloadUrl(normalizedUrl)) {
            emit(
                HfDownloadProgress(
                    fileName = safeName,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    bytesPerSec = 0L,
                    status = HfDownloadStatus.ERROR,
                    error = "Blocked URL: only https://huggingface.co, hf.co, and official HF CDN hosts are allowed.",
                ),
            )
            return@flow
        }

        val cleanToken = hfToken?.trim().orEmpty()
        targetDir.mkdirs()
        val finalFile = File(targetDir, safeName)
        val partFile = File(targetDir, "$safeName.part")
        var existingBytes = if (partFile.exists()) partFile.length().coerceAtLeast(0L) else 0L

        val reqBuilder = Request.Builder().url(normalizedUrl).get()
        if (cleanToken.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $cleanToken")
        }
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        // Verify redirects stay strictly on allowlisted HTTPS hosts.
        val guardedClient = okHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .addNetworkInterceptor { chain ->
                val reqUrl = chain.request().url.toString()
                if (!urlValidator(reqUrl)) {
                    throw SecurityException("Blocked redirect to untrusted host.")
                }
                chain.proceed(chain.request())
            }
            .build()

        val call = guardedClient.newCall(reqBuilder.build())
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    val safeMsg = when (resp.code) {
                        401, 403 -> "HTTP ${resp.code}: Access denied. Add a Hugging Face token if this repo is gated."
                        416 -> {
                            // Range unsatisfiable — restart cleanly next attempt.
                            partFile.delete()
                            "HTTP 416: Partial download reset; tap Download again."
                        }
                        else -> "HTTP ${resp.code}: download failed."
                    }
                    emit(
                        HfDownloadProgress(
                            fileName = safeName,
                            downloadedBytes = existingBytes,
                            totalBytes = -1L,
                            bytesPerSec = 0L,
                            status = HfDownloadStatus.ERROR,
                            error = sanitizeToken(safeMsg, cleanToken),
                        ),
                    )
                    return@flow
                }

                val isResume = resp.code == 206 && existingBytes > 0L
                if (!isResume) existingBytes = 0L

                val body = resp.body ?: throw IllegalStateException("Empty response body.")
                val contentLength = body.contentLength()
                val totalBytes = if (contentLength > 0L) {
                    if (isResume) existingBytes + contentLength else contentLength
                } else {
                    -1L
                }

                // Check free space when total size is known.
                if (totalBytes > 0L) {
                    val remaining = (totalBytes - existingBytes).coerceAtLeast(0L)
                    val usable = targetDir.usableSpace
                    if (usable > 0L && remaining + MIN_FREE_HEADROOM_BYTES > usable) {
                        emit(
                            HfDownloadProgress(
                                fileName = safeName,
                                downloadedBytes = existingBytes,
                                totalBytes = totalBytes,
                                bytesPerSec = 0L,
                                status = HfDownloadStatus.ERROR,
                                error = "Not enough free storage space for $safeName.",
                            ),
                        )
                        return@flow
                    }
                }

                var downloaded = existingBytes
                val startNs = System.nanoTime()
                var lastEmitNs = 0L
                val buffer = ByteArray(64 * 1024)

                FileOutputStream(partFile, isResume).use { fos ->
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                            downloaded += read
                            val nowNs = System.nanoTime()
                            if (nowNs - lastEmitNs >= 150_000_000L) {
                                lastEmitNs = nowNs
                                val elapsedSec = ((nowNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                                val speed = ((downloaded - existingBytes) / elapsedSec).toLong().coerceAtLeast(0L)
                                emit(
                                    HfDownloadProgress(
                                        fileName = safeName,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        bytesPerSec = speed,
                                        status = HfDownloadStatus.DOWNLOADING,
                                    ),
                                )
                            }
                        }
                    }
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                val speed = ((downloaded - existingBytes) / elapsedSec).toLong().coerceAtLeast(0L)
                emit(
                    HfDownloadProgress(
                        fileName = safeName,
                        downloadedBytes = downloaded,
                        totalBytes = if (totalBytes > 0L) totalBytes else downloaded,
                        bytesPerSec = speed,
                        status = HfDownloadStatus.COMPLETED,
                        targetFile = finalFile,
                    ),
                )
            }
        } catch (ce: CancellationException) {
            call.cancel()
            emit(
                HfDownloadProgress(
                    fileName = safeName,
                    downloadedBytes = partFile.length().coerceAtLeast(0L),
                    totalBytes = -1L,
                    bytesPerSec = 0L,
                    status = HfDownloadStatus.CANCELLED,
                ),
            )
            throw ce
        } catch (e: Exception) {
            call.cancel()
            emit(
                HfDownloadProgress(
                    fileName = safeName,
                    downloadedBytes = partFile.length().coerceAtLeast(0L),
                    totalBytes = -1L,
                    bytesPerSec = 0L,
                    status = HfDownloadStatus.ERROR,
                    error = sanitizeToken(e.message ?: e.javaClass.simpleName, cleanToken),
                ),
            )
        }
    }.flowOn(Dispatchers.IO)

    internal fun parseRepoSiblings(
        owner: String,
        repo: String,
        revision: String,
        body: String,
    ): List<HfModelFile> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val siblings = root["siblings"]?.jsonArray ?: return emptyList()
        return siblings.mapNotNull { el ->
            val obj = el.jsonObject
            val path = obj["rfilename"]?.jsonPrimitive?.content?.trim() ?: return@mapNotNull null
            val lower = path.lowercase()
            if (MODEL_EXTENSIONS.none { lower.endsWith(it) }) return@mapNotNull null
            val size = obj["size"]?.jsonPrimitive?.content?.toLongOrNull()
                ?: obj["lfs"]?.jsonObject?.get("size")?.jsonPrimitive?.content?.toLongOrNull()
                ?: 0L
            val fileName = path.substringAfterLast('/')
            val safe = sanitizeFileName(fileName) ?: return@mapNotNull null
            HfModelFile(
                path = path,
                fileName = safe,
                sizeBytes = size,
                downloadUrl = "https://huggingface.co/$owner/$repo/resolve/$revision/$path",
                quantHint = extractQuantHint(safe),
            )
        }.sortedWith(
            compareBy<HfModelFile> { quantPriority(it.fileName) }
                .thenBy { if (it.sizeBytes > 0L) it.sizeBytes else Long.MAX_VALUE }
                .thenBy { it.fileName.lowercase() },
        )
    }

    private fun extractErrorMsg(body: String): String {
        val parsed = runCatching {
            json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.content
        }.getOrNull()
        return parsed?.takeIf { it.isNotBlank() } ?: "Request failed."
    }

    companion object {
        private const val MIN_FREE_HEADROOM_BYTES: Long = 16L * 1024L * 1024L
        private val MODEL_EXTENSIONS = listOf(".gguf", ".onnx", ".litertlm", ".bin")
        private val QUANT_RE = Regex("""(?i)\b(IQ\d_[A-Z0-9_]+|Q\d(?:_[A-Z0-9]+)+|FP16|F16|BF16)\b""")

        /** Allows `https://` strictly on `huggingface.co`, `hf.co`, and official HF CDN redirect hosts. */
        fun isAllowedDownloadUrl(rawUrl: String): Boolean {
            val uri = try {
                URI(rawUrl.trim())
            } catch (_: Exception) {
                return false
            }
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
            return isAllowedHfHost(host)
        }

        fun isAllowedHfHost(host: String): Boolean {
            val h = host.lowercase().trimEnd('.')
            return h == "huggingface.co" ||
                h == "hf.co" ||
                h.endsWith(".huggingface.co") ||
                h.endsWith(".hf.co") ||
                h == "cas-bridge.xethub.hf.co" ||
                (h.startsWith("cdn-lfs") && (h.endsWith(".hf.co") || h.endsWith(".huggingface.co")))
        }

        /** Normalizes `/blob/` URLs to `/resolve/` and expands `hf.co` shorthand. */
        fun normalizeHfDownloadUrl(rawUrl: String): String {
            var trimmed = rawUrl.trim()
            if (trimmed.startsWith("hf.co/", ignoreCase = true)) {
                trimmed = "https://$trimmed"
            }
            val parsed = parseHfLink(trimmed)
            if (parsed?.resolveUrl != null) return parsed.resolveUrl
            return trimmed.replace("/blob/", "/resolve/")
        }

        /** Parses any valid Hugging Face repo, `/blob/`, or `/resolve/` link. Returns null if unsafe/invalid. */
        fun parseHfLink(rawInput: String): ParsedHfLink? {
            var trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("hf.co/", ignoreCase = true)) {
                trimmed = "https://$trimmed"
            }
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return null
            }
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
            if (host != "huggingface.co" && host != "hf.co") return null

            val segments = uri.path.orEmpty()
                .trim('/')
                .split('/')
                .filter { it.isNotBlank() }
            if (segments.size < 2) return null
            val owner = segments[0]
            val repo = segments[1]
            if (owner.contains("..") || repo.contains("..")) return null

            val apiUrl = "https://huggingface.co/api/models/$owner/$repo?blobs=true"
            if (segments.size >= 5 && (segments[2] == "blob" || segments[2] == "resolve")) {
                val revision = segments[3]
                val filePath = segments.drop(4).joinToString("/")
                val resolveUrl = "https://huggingface.co/$owner/$repo/resolve/$revision/$filePath"
                return ParsedHfLink(
                    owner = owner,
                    repo = repo,
                    filePath = filePath,
                    revision = revision,
                    apiModelsUrl = apiUrl,
                    resolveUrl = resolveUrl,
                )
            }
            return ParsedHfLink(
                owner = owner,
                repo = repo,
                apiModelsUrl = apiUrl,
            )
        }

        /** Sanitizes a downloaded filename to block path traversal and illegal characters. */
        fun sanitizeFileName(rawName: String): String? {
            val normalized = rawName.replace('\\', '/').trim()
            if (normalized.isEmpty()) return null
            val parts = normalized.split('/')
            if (parts.any { it == ".." }) return null
            val base = parts.last().trim()
            if (base.isEmpty() || base == "." || base == ".." || base.contains("..")) return null
            val cleaned = base.replace(Regex("""[^A-Za-z0-9._\-]"""), "_")
            return cleaned.takeIf { it.isNotBlank() && it != "." && it != ".." }
        }

        fun sanitizeToken(message: String, token: String): String {
            var out = message
            if (token.length >= 4) {
                out = out.replace(token, "[REDACTED]")
            }
            out = out.replace(Regex("""\bhf_[A-Za-z0-9]{10,}\b"""), "[REDACTED]")
            out = out.replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._\-]+"""), "Bearer [REDACTED]")
            return out.take(220)
        }

        fun listLocalModels(targetDir: File): List<LocalModelFile> {
            if (!targetDir.exists() || !targetDir.isDirectory) return emptyList()
            return targetDir.listFiles()
                ?.filter { file ->
                    file.isFile && MODEL_EXTENSIONS.any { file.name.lowercase().endsWith(it) }
                }
                ?.sortedByDescending { it.lastModified() }
                ?.map { LocalModelFile(it.name, it, it.length(), it.lastModified()) }
                .orEmpty()
        }

        fun deleteLocalModel(targetDir: File, fileName: String): Boolean {
            val safe = sanitizeFileName(fileName) ?: return false
            val file = File(targetDir, safe)
            val part = File(targetDir, "$safe.part")
            val deletedMain = if (file.exists()) file.delete() else false
            if (part.exists()) part.delete()
            return deletedMain
        }

        internal fun extractQuantHint(fileName: String): String? =
            QUANT_RE.find(fileName)?.groupValues?.get(1)?.uppercase()

        internal fun quantPriority(fileName: String): Int {
            val upper = fileName.uppercase()
            return when {
                "Q4_K_M" in upper -> 0
                "Q4_0" in upper -> 1
                "Q4_K_S" in upper -> 2
                "Q4" in upper -> 3
                "Q5_K_M" in upper -> 4
                "Q8_0" in upper -> 5
                "F16" in upper || "FP16" in upper -> 8
                else -> 6
            }
        }

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

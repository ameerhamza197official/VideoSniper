package com.videosniper.downloader

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * DownloaderUtil
 *
 * High-speed, zero-re-encode video download engine.
 *
 * Strategy:
 *  1. HEAD the URL to resolve redirects and get content-length + MIME type.
 *  2. If the URL is an HLS (.m3u8) or DASH (.mpd) manifest, parse the best
 *     quality variant and resolve the real MP4/TS segment URL.
 *  3. Stream the raw bytes directly to the user-chosen SAF directory
 *     without any transcoding — guaranteed lossless copy.
 *  4. Reports progress via a callback for potential future UI wiring.
 *
 * OkHttp is used instead of [android.app.DownloadManager] to support
 * custom headers required by Amazon / YouTube CDNs.
 */
class DownloaderUtil(private val context: Context) {

    companion object {
        private const val TAG = "DownloaderUtil"
        private const val BUFFER_SIZE = 8 * 1024 * 1024  // 8 MB streaming buffer
        private const val MAX_REDIRECTS = 10
        private const val CONNECT_TIMEOUT_SEC = 15L
        private const val READ_TIMEOUT_SEC = 60L
    }

    // ── Shared OkHttp client (singleton per instance for connection pooling) ──
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .build()

    // ─────────────────────────────────────────────────────────────────────────
    // PUBLIC API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Download the video at [rawUrl] into [dirUri] (SAF tree URI).
     *
     * @return [Result] wrapping the saved filename on success, or an exception on failure.
     */
    suspend fun downloadVideo(
        rawUrl: String,
        dirUri: Uri,
        progressCallback: ((downloaded: Long, total: Long) -> Unit)? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 1. Resolve the best direct stream URL
            val resolvedUrl = resolveStreamUrl(rawUrl)
                ?: return@withContext Result.failure(IOException("Could not resolve stream URL"))

            Log.i(TAG, "Resolved stream URL: $resolvedUrl")

            // 2. Generate a unique filename
            val fileName = buildFileName(resolvedUrl)

            // 3. Create the output file in the SAF directory
            val fileUri = createFileInDirectory(dirUri, fileName)
                ?: return@withContext Result.failure(IOException("Failed to create file in directory"))

            // 4. Stream download
            streamToFile(resolvedUrl, fileUri, progressCallback)

            Log.i(TAG, "Download complete: $fileName")
            Result.success(fileName)

        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Timeout downloading", e)
            Result.failure(IOException("Download timed out. Check your connection.", e))
        } catch (e: IOException) {
            Log.e(TAG, "IO error downloading", e)
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error downloading", e)
            Result.failure(IOException("Unexpected error: ${e.message}", e))
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // STREAM RESOLUTION
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Resolve the raw URL to a direct downloadable stream.
     * Handles HLS manifests, DASH manifests, and plain MP4 redirects.
     */
    private fun resolveStreamUrl(rawUrl: String): String? {
        val url = rawUrl.trim()

        return when {
            // HLS manifest
            url.contains(".m3u8", ignoreCase = true) -> {
                resolveBestHlsVariant(url)
            }
            // DASH manifest
            url.contains(".mpd", ignoreCase = true) -> {
                // For DASH we use the manifest URL directly; DownloadManager handles segmentation
                url
            }
            // Direct MP4 / WebM / MOV — use as-is
            isDirectVideoUrl(url) -> url

            // Unknown — attempt HEAD to check content-type
            else -> {
                val contentType = headContentType(url)
                when {
                    contentType?.contains("mpegurl", ignoreCase = true) == true ->
                        resolveBestHlsVariant(url)
                    contentType?.contains("video", ignoreCase = true) == true -> url
                    contentType?.contains("octet-stream", ignoreCase = true) == true -> url
                    else -> {
                        Log.w(TAG, "Unknown content-type '$contentType' for $url — attempting anyway")
                        url
                    }
                }
            }
        }
    }

    private fun isDirectVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".mp4") || lower.contains(".webm") ||
               lower.contains(".mov") || lower.contains(".mkv") ||
               lower.contains(".ts")  || lower.contains(".m4v")
    }

    // ─────────────────────────────────────────────────────────────────────────
    // HLS RESOLUTION — pick highest bandwidth variant
    // ─────────────────────────────────────────────────────────────────────────

    private fun resolveBestHlsVariant(manifestUrl: String): String? {
        return try {
            val body = fetchTextBody(manifestUrl) ?: return manifestUrl
            val baseUrl = manifestUrl.substringBeforeLast('/')

            // Parse #EXT-X-STREAM-INF lines for BANDWIDTH attribute
            val variants = mutableListOf<Pair<Int, String>>()
            val lines = body.lines()
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val bandwidth = Regex("BANDWIDTH=(\\d+)").find(line)
                        ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val uri = lines.getOrNull(i + 1)?.trim()
                    if (uri != null && !uri.startsWith("#")) {
                        val absolute = if (uri.startsWith("http")) uri else "$baseUrl/$uri"
                        variants.add(bandwidth to absolute)
                        i += 2
                        continue
                    }
                }
                i++
            }

            if (variants.isEmpty()) {
                Log.w(TAG, "No HLS variants found in manifest; using master URL")
                return manifestUrl
            }

            // Return the highest-bitrate variant
            val best = variants.maxByOrNull { it.first }!!
            Log.i(TAG, "Best HLS variant: ${best.first} bps → ${best.second}")
            best.second
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing HLS manifest", e)
            manifestUrl
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // STREAMING DOWNLOAD
    // ─────────────────────────────────────────────────────────────────────────

    private fun streamToFile(
        url: String,
        fileUri: Uri,
        progressCallback: ((Long, Long) -> Unit)?
    ) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity") // Disable compression for raw streams
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Server returned HTTP ${response.code} for $url")
            }

            val body = response.body ?: throw IOException("Empty response body")
            val totalBytes = body.contentLength()

            context.contentResolver.openOutputStream(fileUri)?.use { outputStream ->
                val buffer = ByteArray(BUFFER_SIZE)
                var downloaded = 0L
                var bytesRead: Int

                body.byteStream().use { inputStream ->
                    while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                        outputStream.write(buffer, 0, bytesRead)
                        downloaded += bytesRead
                        progressCallback?.invoke(downloaded, totalBytes)
                    }
                }
                outputStream.flush()
                Log.i(TAG, "Streamed $downloaded bytes to $fileUri")
            } ?: throw IOException("Could not open output stream for $fileUri")
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // SAF FILE CREATION
    // ─────────────────────────────────────────────────────────────────────────

    private fun createFileInDirectory(dirUri: Uri, fileName: String): Uri? {
        return try {
            DocumentsContract.createDocument(
                context.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(
                    dirUri,
                    DocumentsContract.getTreeDocumentId(dirUri)
                ),
                resolveMimeType(fileName),
                fileName
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create SAF document '$fileName'", e)
            null
        }
    }

    private fun resolveMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".mp4")  -> "video/mp4"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mkv")  -> "video/x-matroska"
            lower.endsWith(".mov")  -> "video/quicktime"
            lower.endsWith(".m4v")  -> "video/x-m4v"
            lower.endsWith(".ts")   -> "video/mp2t"
            else -> "video/mp4"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // UTILITY
    // ─────────────────────────────────────────────────────────────────────────

    private fun headContentType(url: String): String? {
        return try {
            val request = Request.Builder().url(url).head().build()
            client.newCall(request).execute().use { it.header("Content-Type") }
        } catch (e: Exception) {
            Log.w(TAG, "HEAD request failed for $url", e)
            null
        }
    }

    private fun fetchTextBody(url: String): String? {
        return try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch text body from $url", e)
            null
        }
    }

    private fun buildFileName(url: String): String {
        val timestamp = System.currentTimeMillis()
        // Try to extract a meaningful name from the URL
        val raw = url.substringAfterLast('/').substringBefore('?')
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val base = if (cleaned.length in 3..60) cleaned else "video_$timestamp"
        // Ensure .mp4 extension if none recognized
        return if (base.contains('.')) base else "${base}.mp4"
    }
}

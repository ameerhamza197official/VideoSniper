package com.videosniper.downloader

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * WhatsAppStatusHelper
 *
 * Manages detection and copying of WhatsApp / WhatsApp Business statuses
 * (images + videos) to the user-chosen download directory.
 *
 * ── How WhatsApp Statuses Work ────────────────────────────────────────────────
 * WhatsApp caches all statuses it has *loaded* (i.e. the ones you've tapped to
 * view) inside a hidden `.Statuses` folder.
 *
 *   • API ≤ 28  → /sdcard/WhatsApp/Media/.Statuses/
 *   • API 29+   → /sdcard/Android/media/com.whatsapp/WhatsApp/Media/.Statuses/
 *                 (Android/media is readable without permissions on API 29-32)
 *   • API 33+   → same path but READ_MEDIA_VIDEO / READ_MEDIA_IMAGES is required
 *
 * For WhatsApp Business (com.whatsapp.w4b) substitute "WhatsApp Business" in path.
 *
 * SAF fallback: If direct-file access fails (e.g. on some custom ROMs), the user
 * must grant a SAF tree permission to the .Statuses directory. We store this URI
 * in PreferencesManager.whatsAppStatusDirUri.
 *
 * ── Status Screen Detection ───────────────────────────────────────────────────
 * We detect the status viewer by looking for WhatsApp's known view IDs and
 * window titles that appear only on the status playback screen.
 *
 * ── Copy Strategy ────────────────────────────────────────────────────────────
 * 1. Find the most recently modified file in the .Statuses directory.
 * 2. Copy its bytes to the SAF output directory chosen in settings.
 * 3. Return the filename on success.
 */
class WhatsAppStatusHelper(private val context: Context) {

    companion object {
        private const val TAG = "WhatsAppStatusHelper"

        // ── Known status viewer window class / description markers ───────────
        private val STATUS_VIEWER_CLASSES = setOf(
            "com.whatsapp.status.player.StatusPlaybackActivity",
            "com.whatsapp.voipcalling.VoipActivityV2",   // intentionally excluded
        )
        private val STATUS_VIEWER_VIEW_IDS = setOf(
            "com.whatsapp:id/status_progress_bar",
            "com.whatsapp:id/status_video_player",
            "com.whatsapp:id/status_image",
            "com.whatsapp:id/status_item_image_view",
            "com.whatsapp.w4b:id/status_progress_bar",
            "com.whatsapp.w4b:id/status_video_player",
            "com.whatsapp.w4b:id/status_image",
        )

        // ── Directory paths by API level and app variant ─────────────────────
        fun getStatusDirectory(packageName: String): File {
            val appFolder = if (packageName == "com.whatsapp.w4b") "WhatsApp Business" else "WhatsApp"
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Android 10+ — app-scoped external storage (still readable)
                File(
                    Environment.getExternalStorageDirectory(),
                    "Android/media/$packageName/$appFolder/Media/.Statuses"
                )
            } else {
                // Android 8–9 — legacy external storage
                File(
                    Environment.getExternalStorageDirectory(),
                    "WhatsApp/Media/.Statuses"
                )
            }
        }

        // Supported status file extensions
        private val STATUS_EXTENSIONS = setOf("mp4", "jpg", "jpeg", "png", "gif", "opus")
    }

    // ─────────────────────────────────────────────────────────────────────────
    // STATUS SCREEN DETECTION
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns true when the WhatsApp status *viewer* is the active screen
     * (not the status list/thumbnail screen).
     *
     * Approach: look for progress-bar segments (the multi-contact status indicator)
     * or the video player node that only appears inside the viewer.
     */
    fun isStatusViewerOpen(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        return STATUS_VIEWER_VIEW_IDS.any { viewId ->
            try {
                val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
                nodes != null && nodes.any { it.isVisibleToUser }
            } catch (_: Exception) { false }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // COPY CURRENT STATUS
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Finds the most recently modified status file visible in the .Statuses
     * directory and copies it to the user's chosen download directory.
     *
     * @param packageName  "com.whatsapp" or "com.whatsapp.w4b"
     * @param destDirUri   SAF tree URI of the download folder
     * @return Result with the saved filename, or exception on failure
     */
    suspend fun copyCurrentStatus(
        packageName: String,
        destDirUri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 1. Locate the newest status file
            val statusFile = findNewestStatusFile(packageName)
                ?: return@withContext Result.failure(
                    Exception("No status file found. Make sure you have viewed the status first.")
                )

            Log.i(TAG, "Copying status: ${statusFile.name} (${statusFile.length()} bytes)")

            // 2. Determine output MIME type
            val ext  = statusFile.extension.lowercase()
            val mime = when (ext) {
                "mp4"  -> "video/mp4"
                "jpg", "jpeg" -> "image/jpeg"
                "png"  -> "image/png"
                "gif"  -> "image/gif"
                else   -> "application/octet-stream"
            }

            // 3. Create output file via SAF
            val outputFileName = "WA_Status_${System.currentTimeMillis()}.$ext"
            val outputUri = DocumentsContract.createDocument(
                context.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(
                    destDirUri,
                    DocumentsContract.getTreeDocumentId(destDirUri)
                ),
                mime,
                outputFileName
            ) ?: return@withContext Result.failure(Exception("Could not create output file"))

            // 4. Stream copy
            context.contentResolver.openOutputStream(outputUri)?.use { out ->
                FileInputStream(statusFile).use { inp ->
                    val buf = ByteArray(4 * 1024 * 1024) // 4 MB buffer
                    var read: Int
                    while (inp.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
            } ?: return@withContext Result.failure(Exception("Could not open output stream"))

            Log.i(TAG, "Status saved as $outputFileName")
            Result.success(outputFileName)

        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied reading WhatsApp statuses", e)
            Result.failure(Exception(
                "Storage permission denied. Please grant access to WhatsApp's status folder in Settings."
            ))
        } catch (e: Exception) {
            Log.e(TAG, "Error copying status", e)
            Result.failure(e)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FILE DISCOVERY
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Finds the most recently modified status file in the .Statuses directory.
     *
     * WhatsApp writes the status to disk the moment the user taps it (not before),
     * so the newest file is virtually always the one currently on screen.
     */
    fun findNewestStatusFile(packageName: String): File? {
        val dir = getStatusDirectory(packageName)
        if (!dir.exists() || !dir.canRead()) {
            Log.w(TAG, "Status dir not accessible: ${dir.absolutePath}")
            // Try SAF-based fallback — caller should handle null and show a
            // "Grant WhatsApp folder access" prompt.
            return null
        }
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in STATUS_EXTENSIONS }
            ?.maxByOrNull { it.lastModified() }
    }

    /**
     * Returns all status files currently cached, sorted newest first.
     * Used by a future "Status Gallery" feature.
     */
    fun listAllStatuses(packageName: String): List<File> {
        val dir = getStatusDirectory(packageName)
        if (!dir.exists() || !dir.canRead()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in STATUS_EXTENSIONS }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    /**
     * Verifies direct file access works for the given package.
     * Returns false if the user needs to grant SAF access.
     */
    fun canReadStatusDirectory(packageName: String): Boolean {
        val dir = getStatusDirectory(packageName)
        return dir.exists() && dir.canRead()
    }
}

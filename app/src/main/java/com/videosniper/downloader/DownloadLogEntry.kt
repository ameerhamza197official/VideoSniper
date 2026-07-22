package com.videosniper.downloader

/**
 * DownloadLogEntry
 *
 * Immutable data class stored in SharedPreferences (via Gson) and displayed
 * in the RecyclerView log on the dashboard.
 */
data class DownloadLogEntry(
    val fileName: String,
    val url: String,
    val timestamp: Long,
    val success: Boolean,
    val errorMessage: String? = null
)

package com.videosniper.downloader

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast

/**
 * DownloadReceiver
 *
 * Handles broadcasts from the system DownloadManager and from our own
 * [DownloaderUtil] progress events.
 *
 * Note: OkHttp-based downloads in [DownloaderUtil] do not use DownloadManager,
 * so this receiver is reserved for future enhancements or parallel
 * DownloadManager-based downloads.
 */
class DownloadReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "DownloadReceiver"
        const val ACTION_PROGRESS = "com.videosniper.downloader.DOWNLOAD_PROGRESS"
        const val EXTRA_DOWNLOADED = "downloaded_bytes"
        const val EXTRA_TOTAL = "total_bytes"
        const val EXTRA_FILE_NAME = "file_name"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            DownloadManager.ACTION_DOWNLOAD_COMPLETE -> {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                Log.d(TAG, "DownloadManager completed ID=$id")
                handleDownloadComplete(context, id)
            }
            ACTION_PROGRESS -> {
                val downloaded = intent.getLongExtra(EXTRA_DOWNLOADED, 0L)
                val total = intent.getLongExtra(EXTRA_TOTAL, -1L)
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME) ?: ""
                Log.v(TAG, "Progress: $downloaded/$total for $fileName")
                // Progress updates can be wired to a notification here
            }
        }
    }

    private fun handleDownloadComplete(context: Context, downloadId: Long) {
        if (downloadId == -1L) return
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterById(downloadId)
        dm.query(query)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val titleCol  = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val status = cursor.getInt(statusCol)
                val title  = cursor.getString(titleCol) ?: "Video"
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        Toast.makeText(context, "Download complete: $title", Toast.LENGTH_SHORT).show()
                    }
                    DownloadManager.STATUS_FAILED -> {
                        val reasonCol = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
                        val reason = cursor.getInt(reasonCol)
                        Log.e(TAG, "DownloadManager failed for '$title': reason=$reason")
                        Toast.makeText(context, "Download failed: $title", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}

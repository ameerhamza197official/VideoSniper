package com.videosniper.downloader

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * PreferencesManager — single source of truth for all persisted app state.
 *
 * Keys:
 *  • service_enabled          — master toggle
 *  • download_dir_uri         — SAF tree URI for downloads (all platforms)
 *  • wa_status_dir_uri        — SAF tree URI for WhatsApp .Statuses/ fallback (API 29+ custom ROMs)
 *  • download_log             — JSON array of DownloadLogEntry (capped at MAX_LOG_ENTRIES)
 */
class PreferencesManager(context: Context) {

    companion object {
        private const val PREF_FILE             = "video_sniper_prefs"
        private const val KEY_SERVICE_ENABLED   = "service_enabled"
        private const val KEY_DOWNLOAD_DIR_URI  = "download_dir_uri"
        private const val KEY_WA_STATUS_DIR_URI = "wa_status_dir_uri"
        private const val KEY_DOWNLOAD_LOG      = "download_log"
        private const val MAX_LOG_ENTRIES       = 50
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
    private val gson = Gson()

    // ── Service toggle ────────────────────────────────────────────────────────
    var serviceEnabled: Boolean
        get() = prefs.getBoolean(KEY_SERVICE_ENABLED, false)
        set(v) = prefs.edit { putBoolean(KEY_SERVICE_ENABLED, v) }

    // ── General download directory (videos, Facebook, etc.) ───────────────────
    var downloadDirectoryUri: String?
        get() = prefs.getString(KEY_DOWNLOAD_DIR_URI, null)
        set(v) = prefs.edit { putString(KEY_DOWNLOAD_DIR_URI, v) }

    // ── WhatsApp .Statuses/ directory (SAF fallback for restricted ROMs) ──────
    var whatsAppStatusDirUri: String?
        get() = prefs.getString(KEY_WA_STATUS_DIR_URI, null)
        set(v) = prefs.edit { putString(KEY_WA_STATUS_DIR_URI, v) }

    // ── Download log ──────────────────────────────────────────────────────────
    fun loadDownloadLog(): List<DownloadLogEntry> {
        val json = prefs.getString(KEY_DOWNLOAD_LOG, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<DownloadLogEntry>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    fun appendDownloadLog(entry: DownloadLogEntry) {
        val current = loadDownloadLog().toMutableList()
        current.add(0, entry)
        val trimmed = current.take(MAX_LOG_ENTRIES)
        prefs.edit { putString(KEY_DOWNLOAD_LOG, gson.toJson(trimmed)) }
    }

    fun clearDownloadLog() = prefs.edit { remove(KEY_DOWNLOAD_LOG) }
}

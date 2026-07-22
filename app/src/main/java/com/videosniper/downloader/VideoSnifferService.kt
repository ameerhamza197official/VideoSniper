package com.videosniper.downloader

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.WorkerThread
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * VideoSnifferService — Accessibility Service Core
 *
 * Monitored platforms:
 *  • Google Chrome  (general web + Amazon mobile web)
 *  • Amazon Shopping App
 *  • YouTube
 *  • Instagram
 *  • TikTok
 *  • Facebook (main app + Lite)
 *  • WhatsApp / WhatsApp Business  (status viewer)
 *
 * Architecture:
 *  • Only targeted packages produce events (packageNames allowlist) — zero overhead elsewhere.
 *  • 200 ms debounce per package prevents CPU floods on rapid content changes.
 *  • WhatsApp uses a file-copy path (WhatsAppStatusHelper) instead of network download.
 *  • Facebook uses CDN URL detection identical to Instagram (same Meta CDN).
 */
class VideoSnifferService : AccessibilityService() {

    companion object {
        private const val TAG = "VideoSnifferService"

        const val CMD_START = "com.videosniper.downloader.CMD_START"
        const val CMD_STOP  = "com.videosniper.downloader.CMD_STOP"

        val WATCHED_PACKAGES = setOf(
            "com.android.chrome",
            "com.amazon.mShop.android.shopping",
            "com.google.android.youtube",
            "com.instagram.android",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            // ── NEW ──
            "com.facebook.katana",
            "com.facebook.lite",
            "com.facebook.android",
            "com.whatsapp",
            "com.whatsapp.w4b",
        )

        /** WhatsApp packages — handled via file-copy, not network download. */
        val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")

        @Volatile var instance: VideoSnifferService? = null
    }

    // ── State ─────────────────────────────────────────────────────────────────
    private val isUserEnabled    = AtomicBoolean(false)
    private val isVideoDetected  = AtomicBoolean(false)
    private val isStatusDetected = AtomicBoolean(false)   // WhatsApp status mode
    private val lastDetectedUrl  = AtomicReference<String?>(null)

    // ── Coroutine scope ───────────────────────────────────────────────────────
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineName("VideoSniffer")
    )

    // ── Debounce per-package ──────────────────────────────────────────────────
    private val debounceJobs = mutableMapOf<String, Job>()

    // ── Dependencies ─────────────────────────────────────────────────────────
    private lateinit var prefs: PreferencesManager
    private lateinit var floatingButton: FloatingButtonManager
    private lateinit var videoDetector: VideoDetector
    private lateinit var whatsAppHelper: WhatsAppStatusHelper

    // ── Broadcast receiver ────────────────────────────────────────────────────
    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                CMD_START -> enableSniffer()
                CMD_STOP  -> disableSniffer()
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs         = PreferencesManager(this)
        floatingButton = FloatingButtonManager(this)
        videoDetector  = VideoDetector()
        whatsAppHelper = WhatsAppStatusHelper(this)

        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                         AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            notificationTimeout = 100L
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            packageNames = WATCHED_PACKAGES.toTypedArray()
        }

        val filter = IntentFilter().apply {
            addAction(CMD_START)
            addAction(CMD_STOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(commandReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(commandReceiver, filter)
        }

        if (prefs.serviceEnabled) enableSniffer()
        Log.i(TAG, "VideoSnifferService connected — watching ${WATCHED_PACKAGES.size} packages")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!isUserEnabled.get()) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in WATCHED_PACKAGES) return

        // Per-package debounce
        debounceJobs[pkg]?.cancel()
        debounceJobs[pkg] = serviceScope.launch {
            delay(200)
            if (pkg in WHATSAPP_PACKAGES) {
                inspectWhatsAppStatus(pkg, event.source)
            } else {
                inspectWindowForVideo(pkg, event.source)
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "Service interrupted")
        hideFloatingButton()
    }

    override fun onDestroy() {
        instance = null
        serviceScope.cancel()
        floatingButton.destroy()
        try { unregisterReceiver(commandReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ENABLE / DISABLE
    // ─────────────────────────────────────────────────────────────────────────

    private fun enableSniffer() {
        isUserEnabled.set(true)
    }

    private fun disableSniffer() {
        isUserEnabled.set(false)
        isVideoDetected.set(false)
        isStatusDetected.set(false)
        lastDetectedUrl.set(null)
        hideFloatingButton()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // VIDEO DETECTION (YouTube / Instagram / TikTok / Facebook / Chrome / Amazon)
    // ─────────────────────────────────────────────────────────────────────────

    @WorkerThread
    private fun inspectWindowForVideo(pkg: String, source: AccessibilityNodeInfo?) {
        try {
            val nodeUrl = source?.let { findVideoUrlInNodeTree(it) }
            val detectedUrl = nodeUrl ?: videoDetector.detectVideoUrl(pkg, source)

            if (detectedUrl != null) {
                val changed = lastDetectedUrl.getAndSet(detectedUrl) != detectedUrl
                if (!isVideoDetected.getAndSet(true) || changed) {
                    Log.d(TAG, "[$pkg] Video URL → $detectedUrl")
                    showVideoButton(detectedUrl)
                }
            } else {
                if (isVideoDetected.getAndSet(false)) {
                    lastDetectedUrl.set(null)
                    hideFloatingButton()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error inspecting [$pkg]", e)
        } finally {
            source?.recycle()
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // WHATSAPP STATUS DETECTION
    // ─────────────────────────────────────────────────────────────────────────

    @WorkerThread
    private fun inspectWhatsAppStatus(pkg: String, source: AccessibilityNodeInfo?) {
        try {
            val isStatusScreen = whatsAppHelper.isStatusViewerOpen(source)
            if (isStatusScreen) {
                if (!isStatusDetected.getAndSet(true)) {
                    Log.d(TAG, "[$pkg] WhatsApp status screen detected")
                    showStatusButton(pkg)
                }
            } else {
                if (isStatusDetected.getAndSet(false)) {
                    hideFloatingButton()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error inspecting WhatsApp [$pkg]", e)
        } finally {
            source?.recycle()
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // NODE TREE SCAN
    // ─────────────────────────────────────────────────────────────────────────

    private fun findVideoUrlInNodeTree(node: AccessibilityNodeInfo, depth: Int = 0): String? {
        if (depth > 8) return null
        val text = node.text?.toString() ?: ""
        val desc = node.contentDescription?.toString() ?: ""
        val viewId = node.viewIdResourceName ?: ""
        val cls = node.className?.toString() ?: ""

        val isVideoNode = cls.contains("VideoView", ignoreCase = true) ||
                          cls.contains("SurfaceView", ignoreCase = true) ||
                          cls.contains("TextureView", ignoreCase = true) ||
                          viewId.contains("video", ignoreCase = true) ||
                          viewId.contains("player", ignoreCase = true)

        if (isVideoNode || text.contains("http") || desc.contains("http")) {
            val candidate = extractUrlFromString(text) ?: extractUrlFromString(desc)
            if (candidate != null && VideoDetector.isLikelyVideoUrl(candidate)) return candidate
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = findVideoUrlInNodeTree(child, depth + 1)
            child.recycle()
            if (result != null) return result
        }
        return null
    }

    private fun extractUrlFromString(s: String): String? =
        Regex("""https?://[^\s"'<>]+""").find(s)?.value

    // ─────────────────────────────────────────────────────────────────────────
    // FLOATING BUTTON CONTROL
    // ─────────────────────────────────────────────────────────────────────────

    private fun showVideoButton(url: String) {
        mainExecutor.execute { floatingButton.showForVideo(url) }
    }

    private fun showStatusButton(pkg: String) {
        mainExecutor.execute { floatingButton.showForWhatsAppStatus(pkg) }
    }

    private fun hideFloatingButton() {
        mainExecutor.execute { floatingButton.hide() }
    }
}

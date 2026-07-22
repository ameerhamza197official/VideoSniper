package com.videosniper.downloader

import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/**
 * VideoDetector
 *
 * Stateless, thread-safe platform-specific URL heuristics.
 * Supports: YouTube · Instagram · TikTok · Amazon · Chrome · Facebook · WhatsApp*
 *
 * * WhatsApp uses file-copy via [WhatsAppStatusHelper], not URL detection.
 *   detectVideoUrl() returns null for WhatsApp packages — handled by the service directly.
 */
class VideoDetector {

    companion object {
        private const val TAG = "VideoDetector"

        // ── CDN host substrings ───────────────────────────────────────────────
        private val CDN_HOSTS = listOf(
            // YouTube
            "googlevideo.com",
            "youtube.com/videoplayback",
            // Instagram / Facebook (same Meta CDN)
            "cdninstagram.com",
            "fbcdn.net",
            "facebook.com/video",
            "video.facebook.com",
            "scontent",              // scontent-*.fbcdn.net
            // TikTok
            "tiktokcdn.com",
            "musical.ly",
            "tiktok.com/video",
            // Amazon
            "akamaized.net",
            "cloudfront.net",
            "ssl-images-amazon.com",
            "video.amazon.com",
            "atv-ps.",
            "media-amazon.com",
            "primevideo.com",
        )

        // ── URL regex patterns that conclusively identify a video stream ──────
        private val VIDEO_URL_PATTERNS = listOf(
            Regex("""https://[^"'\s]+\.mp4[^"'\s]*"""),
            Regex("""https://[^"'\s]+\.m3u8[^"'\s]*"""),
            Regex("""https://[^"'\s]+\.mpd[^"'\s]*"""),
            Regex("""https://[^"'\s]+/videoplayback[^"'\s]*"""),
            Regex("""https://[^"'\s]+\.ts(\?[^"'\s]*)?"""),
            Regex("""https://[^"'\s]+mime=video[^"'\s]*"""),
            Regex("""https://[^"'\s]+/hls/[^"'\s]+"""),
            Regex("""https://[^"'\s]+/dash/[^"'\s]+"""),
            // Instagram / Facebook CDN
            Regex("""https://[^"'\s]+cdninstagram[^"'\s]+"""),
            Regex("""https://[^"'\s]+fbcdn\.net/v/[^"'\s]+"""),
            Regex("""https://[^"'\s]+fbcdn\.net/[^"'\s]+\.mp4[^"'\s]*"""),
            // TikTok
            Regex("""https://[^"'\s]+tiktokcdn[^"'\s]+"""),
            // Facebook video page URL (triggers detection of player presence)
            Regex("""https://www\.facebook\.com/[^"'\s]+/videos/[^"'\s]+"""),
            Regex("""https://fb\.watch/[^"'\s]+"""),
        )

        // ── Known video player view resource IDs ─────────────────────────────
        private val VIDEO_VIEW_IDS = setOf(
            "com.google.android.youtube:id/player_video_view",
            "com.google.android.youtube:id/watch_player",
            "com.instagram.android:id/video_player",
            "com.instagram.android:id/clips_player",
            "com.zhiliaoapp.musically:id/video_player",
            "com.amazon.mShop.android.shopping:id/video_player",
            // Facebook
            "com.facebook.katana:id/video_player",
            "com.facebook.katana:id/video_surface",
            "com.facebook.katana:id/reel_player",
            "com.facebook.lite:id/video_player",
        )

        fun isLikelyVideoUrl(url: String): Boolean {
            val lower = url.lowercase()
            return CDN_HOSTS.any { lower.contains(it) } ||
                   VIDEO_URL_PATTERNS.any { it.containsMatchIn(url) } ||
                   lower.contains(".mp4") || lower.contains(".m3u8") ||
                   lower.contains(".mpd") || lower.contains("videoplayback")
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DISPATCH
    // ─────────────────────────────────────────────────────────────────────────

    fun detectVideoUrl(packageName: String, root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        return try {
            when (packageName) {
                "com.google.android.youtube"         -> detectYouTube(root)
                "com.instagram.android"              -> detectInstagram(root)
                "com.zhiliaoapp.musically",
                "com.ss.android.ugc.trill"           -> detectTikTok(root)
                "com.amazon.mShop.android.shopping"  -> detectAmazon(root)
                "com.facebook.katana",
                "com.facebook.lite",
                "com.facebook.android"               -> detectFacebook(root)
                "com.android.chrome"                 -> detectChrome(root)
                // WhatsApp is handled by WhatsAppStatusHelper, not here
                "com.whatsapp", "com.whatsapp.w4b"  -> null
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Detection error for $packageName", e)
            null
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // YOUTUBE
    // ─────────────────────────────────────────────────────────────────────────

    private fun detectYouTube(root: AccessibilityNodeInfo): String? {
        val textUrl = findUrlInTree(root, VIDEO_URL_PATTERNS)
        if (textUrl != null) return textUrl
        val playerNode = findNodeById(root, "com.google.android.youtube:id/watch_player")
        return if (playerNode?.isVisibleToUser == true) null else null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // INSTAGRAM
    // ─────────────────────────────────────────────────────────────────────────

    private fun detectInstagram(root: AccessibilityNodeInfo): String? {
        val fromTree = findUrlInTree(root, VIDEO_URL_PATTERNS)
        if (fromTree != null) return fromTree
        val cdnText = findFirstMatchingText(root) { t ->
            t.contains("cdninstagram.com") || t.contains("fbcdn.net")
        }
        return cdnText?.let { extractFirstVideoUrl(it) }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TIKTOK
    // ─────────────────────────────────────────────────────────────────────────

    private fun detectTikTok(root: AccessibilityNodeInfo): String? {
        val fromTree = findUrlInTree(root, VIDEO_URL_PATTERNS)
        if (fromTree != null) return fromTree
        val cdnText = findFirstMatchingText(root) { t ->
            t.contains("tiktokcdn.com") || t.contains("musical.ly")
        }
        return cdnText?.let { extractFirstVideoUrl(it) }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // AMAZON
    // ─────────────────────────────────────────────────────────────────────────

    private fun detectAmazon(root: AccessibilityNodeInfo): String? {
        val fromTree = findUrlInTree(root, VIDEO_URL_PATTERNS)
        if (fromTree != null) return fromTree
        val cdnText = findFirstMatchingText(root) { t ->
            t.contains("akamaized.net") || t.contains("cloudfront.net") ||
            t.contains("media-amazon.com") || t.contains("video.amazon.com")
        }
        return cdnText?.let { extractFirstVideoUrl(it) }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FACEBOOK — Reels, Videos, Watch tab
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Facebook video detection strategy:
     *
     * 1. Scan for direct CDN URLs (fbcdn.net MP4 / HLS) in node text/descriptions.
     * 2. Check for known Facebook video player view IDs being visible.
     * 3. Fall back to checking whether we are on a /videos/ or Reels page URL
     *    and whether the video surface node exists and is visible.
     *
     * Facebook's ExoPlayer instances don't expose stream URLs in the a11y tree
     * on all devices; when a direct URL is not found but the player is active,
     * we return a SENTINEL value so [FloatingButtonManager] can show the button
     * with instructions to use the in-app share flow. For most regular videos and
     * Reels the CDN URL is detectable.
     */
    private fun detectFacebook(root: AccessibilityNodeInfo): String? {
        // 1. Direct URL scan
        val fromTree = findUrlInTree(root, VIDEO_URL_PATTERNS)
        if (fromTree != null) return fromTree

        // 2. CDN host in any node text
        val cdnText = findFirstMatchingText(root) { t ->
            t.contains("fbcdn.net") || t.contains("facebook.com/video") ||
            t.contains("video.facebook.com") || t.contains("fb.watch")
        }
        if (cdnText != null) {
            val url = extractFirstVideoUrl(cdnText)
            if (url != null) return url
        }

        // 3. Video player node present + visible → player is active
        for (id in VIDEO_VIEW_IDS.filter { it.startsWith("com.facebook") }) {
            val node = findNodeById(root, id)
            if (node?.isVisibleToUser == true) {
                Log.d(TAG, "Facebook player node visible: $id")
                // Return a CDN-search marker so FloatingButton knows to appear
                // but wait for a real URL before downloading.
                // Return null here — the next accessibility event will likely
                // contain the actual URL once buffering starts.
                return null
            }
        }
        return null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // CHROME (Amazon web + Facebook web + general)
    // ─────────────────────────────────────────────────────────────────────────

    private fun detectChrome(root: AccessibilityNodeInfo): String? {
        val fromTree = findUrlInTree(root, VIDEO_URL_PATTERNS)
        if (fromTree != null) return fromTree

        val cdnText = findFirstMatchingText(root) { t ->
            CDN_HOSTS.any { h -> t.contains(h, ignoreCase = true) }
        }
        return cdnText?.let { extractFirstVideoUrl(it) }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TREE HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    private fun findUrlInTree(
        root: AccessibilityNodeInfo,
        patterns: List<Regex>,
        maxDepth: Int = 10
    ): String? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty()) {
            val (node, depth) = queue.removeFirst()
            if (depth > maxDepth) continue
            val text = node.text?.toString() ?: ""
            val desc = node.contentDescription?.toString() ?: ""
            for (pattern in patterns) {
                val match = pattern.find(text) ?: pattern.find(desc)
                if (match != null) return match.value
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child to depth + 1)
            }
        }
        return null
    }

    private fun findFirstMatchingText(
        root: AccessibilityNodeInfo,
        maxDepth: Int = 10,
        predicate: (String) -> Boolean
    ): String? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty()) {
            val (node, depth) = queue.removeFirst()
            if (depth > maxDepth) continue
            val text = node.text?.toString() ?: ""
            val desc = node.contentDescription?.toString() ?: ""
            if (predicate(text)) return text
            if (predicate(desc)) return desc
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child to depth + 1)
            }
        }
        return null
    }

    private fun findNodeById(root: AccessibilityNodeInfo, viewId: String): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByViewId(viewId)?.firstOrNull()

    private fun extractFirstVideoUrl(text: String): String? {
        for (pattern in VIDEO_URL_PATTERNS) {
            val match = pattern.find(text)
            if (match != null) return match.value
        }
        return null
    }
}

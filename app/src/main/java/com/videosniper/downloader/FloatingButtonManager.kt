package com.videosniper.downloader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.DisplayMetrics
import android.view.*
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.*

/**
 * FloatingButtonManager
 *
 * Manages the draggable WindowManager overlay FAB.
 *
 * Mode A — Video Download  : triggered by [showForVideo] with a CDN URL.
 *   • FAB icon: ⬇ download
 *   • Tapping calls [DownloaderUtil] to stream-download the video.
 *
 * Mode B — WhatsApp Status : triggered by [showForWhatsAppStatus].
 *   • FAB icon: 💾 save (repurposed to indicate file copy)
 *   • Tapping calls [WhatsAppStatusHelper.copyCurrentStatus] — no network needed.
 *
 * Both modes share the same draggable, snap-to-edge overlay view.
 */
class FloatingButtonManager(private val context: Context) {

    private enum class Mode { VIDEO, WHATSAPP_STATUS }

    // ── WindowManager ─────────────────────────────────────────────────────────
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: View? = null
    private var isAttached = false

    // ── Current mode state ────────────────────────────────────────────────────
    private var currentMode = Mode.VIDEO
    private var currentUrl: String? = null
    private var currentWhatsAppPackage: String? = null

    // ── Coroutine scope ───────────────────────────────────────────────────────
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // ── Utilities ─────────────────────────────────────────────────────────────
    private val downloader    = DownloaderUtil(context)
    private val whatsAppHelper = WhatsAppStatusHelper(context)
    private val prefs         = PreferencesManager(context)

    // ── Drag state ────────────────────────────────────────────────────────────
    private var initialX = 0; private var initialY = 0
    private var touchX = 0f;  private var touchY = 0f
    private var isDragging = false

    // ─────────────────────────────────────────────────────────────────────────
    // PUBLIC API
    // ─────────────────────────────────────────────────────────────────────────

    /** Show overlay for a streaming video download. */
    fun showForVideo(url: String) {
        currentMode = Mode.VIDEO
        currentUrl  = url
        currentWhatsAppPackage = null
        ensureAttached()
        updateBadge(context.getString(R.string.badge_tap_download))
        setFabIcon(R.drawable.ic_download)
        animatePulse()
    }

    /** Show overlay for a WhatsApp status copy. */
    fun showForWhatsAppStatus(pkg: String) {
        currentMode = Mode.WHATSAPP_STATUS
        currentWhatsAppPackage = pkg
        currentUrl = null
        ensureAttached()
        updateBadge(context.getString(R.string.badge_save_status))
        setFabIcon(R.drawable.ic_save_status)
        animatePulse()
    }

    /** Hide and animate out the overlay. */
    fun hide() {
        if (!isAttached) return
        val v = overlayView ?: return
        v.animate()
            .alpha(0f).scaleX(0.5f).scaleY(0.5f).setDuration(250)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { removeView() }
            }).start()
    }

    /** Permanently destroy — call from AccessibilityService.onDestroy(). */
    fun destroy() {
        scope.cancel()
        removeView()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // VIEW LIFECYCLE
    // ─────────────────────────────────────────────────────────────────────────

    private fun ensureAttached() {
        if (!isAttached) attachOverlayView()
    }

    private fun attachOverlayView() {
        val view = LayoutInflater.from(context)
            .inflate(R.layout.overlay_floating_button, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth() - dpToPx(80)
            y = dpToPx(200)
        }

        view.setOnTouchListener(buildTouchListener(params))
        view.findViewById<FloatingActionButton>(R.id.fabDownload).setOnClickListener {
            if (!isDragging) onFabTapped()
        }

        view.alpha = 0f; view.scaleX = 0.5f; view.scaleY = 0.5f
        windowManager.addView(view, params)
        isAttached = true
        overlayView = view

        view.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(300).setInterpolator(OvershootInterpolator(1.5f)).start()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FAB TAP HANDLER
    // ─────────────────────────────────────────────────────────────────────────

    private fun onFabTapped() {
        when (currentMode) {
            Mode.VIDEO           -> triggerVideoDownload()
            Mode.WHATSAPP_STATUS -> triggerStatusCopy()
        }
    }

    // ── Video download ────────────────────────────────────────────────────────

    private fun triggerVideoDownload() {
        val url = currentUrl ?: run {
            toast(context.getString(R.string.no_url_detected)); return
        }
        val dirUri = prefs.downloadDirectoryUri?.let { android.net.Uri.parse(it) } ?: run {
            toast(context.getString(R.string.no_dir_set)); return
        }
        scope.launch {
            setLoading(true, context.getString(R.string.badge_downloading))
            val result = downloader.downloadVideo(url, dirUri)
            setLoading(false, "")
            if (result.isSuccess) {
                val name = result.getOrNull() ?: "video"
                updateBadge(context.getString(R.string.badge_done))
                toast("Saved: $name")
                prefs.appendDownloadLog(DownloadLogEntry(name, url, System.currentTimeMillis(), true))
            } else {
                updateBadge(context.getString(R.string.badge_failed))
                toast("Failed: ${result.exceptionOrNull()?.message}")
                prefs.appendDownloadLog(DownloadLogEntry(
                    extractName(url), url, System.currentTimeMillis(), false,
                    result.exceptionOrNull()?.message
                ))
            }
            delay(3_000)
            updateBadge(context.getString(R.string.badge_tap_download))
        }
    }

    // ── WhatsApp status copy ──────────────────────────────────────────────────

    private fun triggerStatusCopy() {
        val pkg    = currentWhatsAppPackage ?: return
        val dirUri = prefs.downloadDirectoryUri?.let { android.net.Uri.parse(it) } ?: run {
            toast(context.getString(R.string.no_dir_set)); return
        }
        scope.launch {
            setLoading(true, context.getString(R.string.badge_saving_status))
            val result = whatsAppHelper.copyCurrentStatus(pkg, dirUri)
            setLoading(false, "")
            if (result.isSuccess) {
                val name = result.getOrNull() ?: "status"
                updateBadge(context.getString(R.string.badge_status_done))
                toast("Status saved: $name")
                prefs.appendDownloadLog(
                    DownloadLogEntry(name, "whatsapp://$pkg", System.currentTimeMillis(), true)
                )
            } else {
                updateBadge(context.getString(R.string.badge_failed))
                toast(result.exceptionOrNull()?.message ?: "Failed to save status")
            }
            delay(3_000)
            updateBadge(context.getString(R.string.badge_save_status))
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DRAG + SNAP
    // ─────────────────────────────────────────────────────────────────────────

    private fun buildTouchListener(params: WindowManager.LayoutParams): View.OnTouchListener {
        return View.OnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x; initialY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    isDragging = false; false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!isDragging && (Math.abs(dx) > 8 || Math.abs(dy) > 8)) isDragging = true
                    if (isDragging) {
                        params.x = initialX + dx; params.y = initialY + dy
                        if (isAttached) try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) snapToEdge(view, params)
                    isDragging = false; false
                }
                else -> false
            }
        }
    }

    private fun snapToEdge(view: View, params: WindowManager.LayoutParams) {
        val targetX = if (params.x + view.width / 2 < screenWidth() / 2) dpToPx(12)
                      else screenWidth() - view.width - dpToPx(12)
        ObjectAnimator.ofInt(params.x, targetX).apply {
            duration = 250
            addUpdateListener {
                params.x = it.animatedValue as Int
                if (isAttached) try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
            }
            start()
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // UI HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    private fun updateBadge(text: String) {
        overlayView?.findViewById<TextView>(R.id.tvBadge)?.text = text
    }

    private fun setFabIcon(iconRes: Int) {
        overlayView?.findViewById<FloatingActionButton>(R.id.fabDownload)
            ?.setImageResource(iconRes)
    }

    private fun setLoading(loading: Boolean, badge: String) {
        overlayView?.findViewById<FloatingActionButton>(R.id.fabDownload)?.apply {
            isEnabled = !loading
            if (loading) setImageResource(R.drawable.ic_downloading)
        }
        if (badge.isNotEmpty()) updateBadge(badge)
    }

    private fun animatePulse() {
        overlayView?.animate()?.scaleX(1.15f)?.scaleY(1.15f)?.setDuration(110)
            ?.withEndAction {
                overlayView?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(110)?.start()
            }?.start()
    }

    private fun removeView() {
        val v = overlayView ?: return
        try { windowManager.removeView(v) } catch (_: Exception) {}
        overlayView = null; isAttached = false
    }

    private fun toast(msg: String?) {
        if (msg.isNullOrBlank()) return
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    private fun screenWidth(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            .currentWindowMetrics.bounds.width()
    } else {
        val dm = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(dm); dm.widthPixels
    }

    private fun dpToPx(dp: Int) = (dp * context.resources.displayMetrics.density + 0.5f).toInt()

    private fun extractName(url: String) =
        try { url.substringAfterLast('/').substringBefore('?').ifEmpty { "video.mp4" } }
        catch (_: Exception) { "video.mp4" }
}

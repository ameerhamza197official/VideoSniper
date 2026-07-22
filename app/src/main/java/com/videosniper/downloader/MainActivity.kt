package com.videosniper.downloader

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.videosniper.downloader.databinding.ActivityMainBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * MainActivity — settings & dashboard.
 *
 * Sections:
 *  1. Permission cards  (Overlay + Accessibility)
 *  2. Master service toggle
 *  3. Download directory picker  (videos, Facebook, etc.)
 *  4. WhatsApp status directory picker  (SAF fallback for restricted ROMs)
 *  5. Recent downloads log
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PreferencesManager
    private lateinit var downloadsAdapter: DownloadLogAdapter

    // ── SAF pickers ───────────────────────────────────────────────────────────
    private val downloadDirPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let { persistUri(it, isWhatsApp = false) }
        }

    private val whatsAppDirPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let { persistUri(it, isWhatsApp = true) }
        }

    private val overlayPermLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshPermissionCards()
        }

    // ─────────────────────────────────────────────────────────────────────────
    override fun onCreate(savedInstanceState: Bundle?) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PreferencesManager(this)

        setSupportActionBar(binding.toolbar)
        setupRecyclerView()
        setupClickListeners()
        restoreUiState()

        lifecycleScope.launch {
            while (isActive) {
                refreshPermissionCards()
                refreshStatusChip()
                delay(1_000)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionCards()
        refreshStatusChip()
        downloadsAdapter.submitList(prefs.loadDownloadLog())
    }

    // ─────────────────────────────────────────────────────────────────────────
    private fun setupRecyclerView() {
        downloadsAdapter = DownloadLogAdapter()
        binding.recyclerDownloads.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = downloadsAdapter
        }
    }

    private fun setupClickListeners() {
        // Master toggle
        binding.switchService.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                when {
                    !hasOverlayPermission() -> { binding.switchService.isChecked = false; showOverlayDialog() }
                    !isAccessibilityEnabled() -> { binding.switchService.isChecked = false; showAccessibilityDialog() }
                    else -> { prefs.serviceEnabled = true; sendServiceCmd(VideoSnifferService.CMD_START); refreshStatusChip() }
                }
            } else {
                prefs.serviceEnabled = false
                sendServiceCmd(VideoSnifferService.CMD_STOP)
                refreshStatusChip()
            }
        }

        // Permission cards
        binding.cardOverlay.setOnClickListener { requestOverlayPermission() }
        binding.cardAccessibility.setOnClickListener { openAccessibilitySettings() }

        // Download directory
        binding.btnChooseDir.setOnClickListener { downloadDirPicker.launch(null) }

        // WhatsApp status directory (SAF fallback)
        binding.btnChooseWaDir.setOnClickListener { launchWhatsAppDirPicker() }

        // Clear log
        binding.btnClearLog.setOnClickListener {
            prefs.clearDownloadLog()
            downloadsAdapter.submitList(emptyList())
        }
    }

    private fun restoreUiState() {
        val serviceReady = hasOverlayPermission() && isAccessibilityEnabled() && prefs.serviceEnabled
        binding.switchService.isChecked = serviceReady

        binding.tvDownloadDir.text =
            prefs.downloadDirectoryUri?.let { uriToDisplay(Uri.parse(it)) }
                ?: getString(R.string.dir_not_set)

        binding.tvWaStatusDir.text =
            prefs.whatsAppStatusDirUri?.let { uriToDisplay(Uri.parse(it)) }
                ?: getString(R.string.wa_dir_not_set)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PERMISSION HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    private fun hasOverlayPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun isAccessibilityEnabled(): Boolean {
        val am = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        val target = ComponentName(this, VideoSnifferService::class.java).flattenToString()
        return enabled.any {
            ComponentName(it.resolveInfo.serviceInfo.packageName, it.resolveInfo.serviceInfo.name)
                .flattenToString() == target
        }
    }

    private fun requestOverlayPermission() {
        if (hasOverlayPermission()) return
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        try { overlayPermLauncher.launch(intent) }
        catch (_: ActivityNotFoundException) { overlayPermLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
    }

    private fun openAccessibilitySettings() {
        try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        catch (_: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // UI REFRESH
    // ─────────────────────────────────────────────────────────────────────────

    private fun refreshPermissionCards() {
        val overlayOk = hasOverlayPermission()
        binding.cardOverlay.alpha  = if (overlayOk) 0.4f else 1.0f
        binding.cardOverlay.isEnabled = !overlayOk
        binding.ivOverlayCheck.setImageResource(
            if (overlayOk) R.drawable.ic_check_circle else R.drawable.ic_error_circle)

        val a11yOk = isAccessibilityEnabled()
        binding.cardAccessibility.alpha = if (a11yOk) 0.4f else 1.0f
        binding.cardAccessibility.isEnabled = !a11yOk
        binding.ivA11yCheck.setImageResource(
            if (a11yOk) R.drawable.ic_check_circle else R.drawable.ic_error_circle)
    }

    private fun refreshStatusChip() {
        val active = isAccessibilityEnabled() && prefs.serviceEnabled
        binding.chipStatus.apply {
            text = if (active) getString(R.string.status_active) else getString(R.string.status_idle)
            setChipBackgroundColorResource(if (active) R.color.status_active else R.color.status_idle)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // SAF DIRECTORY PICKERS
    // ─────────────────────────────────────────────────────────────────────────

    private fun launchWhatsAppDirPicker() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_wa_dir_title)
            .setMessage(R.string.dialog_wa_dir_msg)
            .setPositiveButton(R.string.action_open_picker) { _, _ -> whatsAppDirPicker.launch(null) }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun persistUri(uri: Uri, isWhatsApp: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        contentResolver.takePersistableUriPermission(uri, flags)
        if (isWhatsApp) {
            prefs.whatsAppStatusDirUri = uri.toString()
            binding.tvWaStatusDir.text = uriToDisplay(uri)
            Snackbar.make(binding.root, getString(R.string.wa_dir_saved), Snackbar.LENGTH_SHORT).show()
        } else {
            prefs.downloadDirectoryUri = uri.toString()
            binding.tvDownloadDir.text = uriToDisplay(uri)
            Snackbar.make(binding.root, getString(R.string.dir_saved), Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun uriToDisplay(uri: Uri): String = try {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        docId.replace("primary:", "/sdcard/").replace(":", "/")
    } catch (_: Exception) { uri.lastPathSegment ?: uri.toString() }

    // ─────────────────────────────────────────────────────────────────────────
    // SERVICE COMMAND
    // ─────────────────────────────────────────────────────────────────────────

    private fun sendServiceCmd(cmd: String) = sendBroadcast(Intent(cmd))

    // ─────────────────────────────────────────────────────────────────────────
    // DIALOGS
    // ─────────────────────────────────────────────────────────────────────────

    private fun showOverlayDialog() = AlertDialog.Builder(this)
        .setTitle(R.string.dialog_overlay_title).setMessage(R.string.dialog_overlay_msg)
        .setPositiveButton(R.string.action_grant) { _, _ -> requestOverlayPermission() }
        .setNegativeButton(R.string.action_cancel, null).show()

    private fun showAccessibilityDialog() = AlertDialog.Builder(this)
        .setTitle(R.string.dialog_a11y_title).setMessage(R.string.dialog_a11y_msg)
        .setPositiveButton(R.string.action_open_settings) { _, _ -> openAccessibilitySettings() }
        .setNegativeButton(R.string.action_cancel, null).show()
}

package com.videosniper.downloader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * BootReceiver
 *
 * Re-applies the user's service-enabled preference after a device reboot.
 * The Accessibility Service itself is re-enabled automatically by Android
 * if the user had previously granted it; this receiver simply syncs the
 * in-app toggle state.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val prefs = PreferencesManager(context)
                if (prefs.serviceEnabled) {
                    Log.i(TAG, "Boot complete — service was enabled; Accessibility Service will reconnect automatically.")
                    // Android restores Accessibility Services automatically on boot.
                    // We broadcast CMD_START so the service enables its sniffer
                    // logic as soon as it connects.
                    val cmd = Intent(VideoSnifferService.CMD_START)
                    context.sendBroadcast(cmd)
                }
            }
        }
    }
}

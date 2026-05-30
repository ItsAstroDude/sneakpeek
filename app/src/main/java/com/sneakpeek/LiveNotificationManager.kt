package com.sneakpeek

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Creates and updates the live Bluetooth battery notification.
 *
 * On Android 16+ (API 36) this uses [Notification.ProgressStyle] so the OS will
 * promote it to the Now Bar / status-bar chip on One UI 8+.
 * On older devices it falls back to a plain ongoing notification.
 */
class LiveNotificationManager(private val context: Context) {

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        createChannel()
    }

    // -----------------------------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------------------------

    /** Build the initial notification (shown immediately when the service starts foreground). */
    fun buildInitial(): Notification = build(emptyList())

    /** Rebuild and post the notification with the latest device list. */
    fun update(devices: List<DeviceInfo>) {
        notificationManager.notify(NOTIF_ID, build(devices))
    }

    // -----------------------------------------------------------------------------------------
    // Internal builders
    // -----------------------------------------------------------------------------------------

    private fun build(devices: List<DeviceInfo>): Notification {
        val summary = if (devices.isEmpty()) {
            "Waiting for Bluetooth devices…"
        } else {
            devices.joinToString("   ") { it.toChipString() }
        }

        return if (Build.VERSION.SDK_INT >= 36) {
            buildLive(summary, devices)
        } else {
            buildLegacy(summary)
        }
    }

    @RequiresApi(36)
    private fun buildLive(summary: String, devices: List<DeviceInfo>): Notification {
        val style = Notification.ProgressStyle()

        // Represent the first device's battery as the primary progress bar
        val primaryBattery = devices.firstOrNull()?.let {
            when {
                it.batteryMain != null && it.batteryMain >= 0 -> it.batteryMain
                it.batteryLeft  != null -> it.batteryLeft
                else -> null
            }
        }
        primaryBattery?.let { style.setProgress(it) }

        // Mark each additional device's battery as a point on the progress bar
        if (devices.size > 1) {
            devices.drop(1).forEachIndexed { _, device ->
                val pct = device.batteryMain ?: return@forEachIndexed
                if (pct < 0) return@forEachIndexed
                style.addProgressPoint(
                    Notification.ProgressStyle.Point(pct)
                )
            }
        }

        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bluetooth)
            .setContentTitle("SneakPeek")
            .setContentText(summary)
            .setShortCriticalText(shortChip(devices))   // text shown in the Now Bar chip
            .setStyle(style)
            .setOngoing(true)
            .setColorized(true)                          // required for promotion
            .setColor(0xFF53E076.toInt())                // neon green accent
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            // Request promotion to the Now Bar / status-bar chip (Android 16+)
            .setFlag(Notification.FLAG_PROMOTED_ONGOING, true)
            .build()
    }

    /** Tiny string for the status-bar chip — the first device's best battery number. */
    private fun shortChip(devices: List<DeviceInfo>): String {
        val d = devices.firstOrNull() ?: return "BT"
        val pct = d.batteryMain ?: d.batteryLeft ?: d.batteryRight
        return if (pct != null && pct >= 0) "$pct%" else "BT"
    }

    private fun buildLegacy(summary: String): Notification =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bluetooth)
            .setContentTitle("SneakPeek")
            .setContentText(summary)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    // -----------------------------------------------------------------------------------------
    // Channel setup
    // -----------------------------------------------------------------------------------------

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bluetooth Battery",
            NotificationManager.IMPORTANCE_LOW   // silent — status display, not alert
        ).apply {
            description = "Live battery levels for connected Bluetooth devices"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        const val NOTIF_ID  = 1001
        const val CHANNEL_ID = "sneakpeek_bt_battery"
    }
}

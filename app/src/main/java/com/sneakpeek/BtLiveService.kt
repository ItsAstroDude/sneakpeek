package com.sneakpeek

import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.annotation.RequiresPermission
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the live BT battery notification.
 *
 * Lifecycle:
 *   - Started by [BtConnectionReceiver] or [MainActivity]
 *   - Calls startForeground() immediately so Android doesn't kill it
 *   - Collects [BtBatteryMonitor.devicesFlow] and updates the notification on each emission
 *   - Stopped explicitly or when the user toggles off in [MainActivity]
 */
class BtLiveService : LifecycleService() {

    private lateinit var monitor: BtBatteryMonitor
    private lateinit var notifManager: LiveNotificationManager

    @RequiresPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
    override fun onCreate() {
        super.onCreate()

        notifManager = LiveNotificationManager(this)
        monitor      = BtBatteryMonitor(this)

        // Post the initial foreground notification — must happen very quickly after start
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                LiveNotificationManager.NOTIF_ID,
                notifManager.buildInitial(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(
                LiveNotificationManager.NOTIF_ID,
                notifManager.buildInitial()
            )
        }

        // Begin monitoring
        monitor.start()

        // Collect the StateFlow and update the notification on every emission
        lifecycleScope.launch {
            monitor.devicesFlow.collect { devices ->
                notifManager.update(devices)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY   // OS restarts the service if killed
    }

    override fun onDestroy() {
        monitor.stop()
        super.onDestroy()
    }
}

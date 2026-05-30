package com.sneakpeek

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Manifest-registered BroadcastReceiver.
 *
 * Fires when:
 *   - The Bluetooth adapter's connection state changes (device connects / disconnects)
 *   - The device boots (BOOT_COMPLETED)
 *
 * Starts [BtLiveService] when a device becomes connected, lets the service figure out
 * the rest. The service is idempotent (START_STICKY), so duplicate triggers are harmless.
 */
class BtConnectionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(
                    BluetoothAdapter.EXTRA_CONNECTION_STATE,
                    BluetoothAdapter.STATE_DISCONNECTED
                )
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    startService(context)
                }
                // When disconnected the service will detect no devices and can keep showing "--"
                // or you could stop it here — current choice: keep running (service is lightweight)
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                // On boot, start the service so it's ready when a BT device reconnects
                startService(context)
            }
        }
    }

    private fun startService(context: Context) {
        val serviceIntent = Intent(context, BtLiveService::class.java)
        context.startForegroundService(serviceIntent)
    }
}

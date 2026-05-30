package com.sneakpeek

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothAssignedNumbers
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Monitors connected Bluetooth devices and emits live [DeviceInfo] snapshots.
 *
 * BATTERY STRATEGY — Path A: HFP vendor-specific events.
 * BluetoothDevice.getMetadata() requires BLUETOOTH_PRIVILEGED (system-only), and Galaxy
 * devices don't expose the standard BLE GATT Battery Service. The only public, no-root way
 * to read headset battery is to listen for the vendor-specific AT commands the headset itself
 * pushes over HFP — Apple's "+IPHONEACCEV", Sony/Plantronics "+XEVENT", Android "+ANDROID".
 *
 * Caveat: this is event-driven. The headset sends battery on connection and when it changes;
 * we cannot poll for it. Watches and non-HFP devices won't send these — they'll stay at "--".
 */
class BtBatteryMonitor(private val context: Context) {

    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _devicesFlow = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devicesFlow: StateFlow<List<DeviceInfo>> = _devicesFlow

    private val deviceCache = mutableMapOf<String, DeviceInfo>()

    // -----------------------------------------------------------------------------------------
    // Receiver 1 — connection state, to seed/clear the device list
    // -----------------------------------------------------------------------------------------

    private val connectionReceiver = object : BroadcastReceiver() {
        @RequiresPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> refreshConnectedDevices()
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Receiver 2 — vendor-specific HFP AT commands carrying battery
    // -----------------------------------------------------------------------------------------

    private val vendorReceiver = object : BroadcastReceiver() {
        @RequiresPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT) return

            val device: BluetoothDevice? =
                if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

            val cmd = intent.getStringExtra(
                BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_CMD
            )
            val args = intent.getSerializableExtra(
                BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_ARGS
            ) as? Array<*>

            Log.d(TAG, "VENDOR_EVENT from ${device?.name}: cmd=$cmd args=${args?.joinToString()}")

            val battery = parseBattery(cmd, args) ?: return
            device?.let { applyBattery(it, battery) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------------------------

    @RequiresPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
    fun start() {
        Log.d(TAG, "start() — adapter=${bluetoothAdapter != null} enabled=${bluetoothAdapter?.isEnabled}")

        ContextCompat.registerReceiver(
            context, connectionReceiver,
            IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        // Vendor-specific event filter — one filter, categories for every company ID we know.
        // A broadcast with a single company-id category still matches because the intent's
        // categories must be a SUBSET of the filter's categories.
        val vendorFilter = IntentFilter(BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT).apply {
            intArrayOf(
                BluetoothAssignedNumbers.APPLE,            // 76  — +IPHONEACCEV
                BluetoothAssignedNumbers.PLANTRONICS,
                BluetoothAssignedNumbers.SONY_ERICSSON,
                SAMSUNG_COMPANY_ID,                        // 117
            ).forEach { companyId ->
                addCategory(
                    BluetoothHeadset.VENDOR_SPECIFIC_HEADSET_EVENT_COMPANY_ID_CATEGORY +
                        "." + companyId
                )
            }
        }
        ContextCompat.registerReceiver(
            context, vendorReceiver, vendorFilter, ContextCompat.RECEIVER_NOT_EXPORTED
        )

        refreshConnectedDevices()
    }

    fun stop() {
        runCatching { context.unregisterReceiver(connectionReceiver) }
        runCatching { context.unregisterReceiver(vendorReceiver) }
        deviceCache.clear()
        _devicesFlow.value = emptyList()
    }

    // -----------------------------------------------------------------------------------------
    // Device discovery (names only — battery arrives via vendor events)
    // -----------------------------------------------------------------------------------------

    @RequiresPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
    private fun refreshConnectedDevices() {
        val adapter = bluetoothAdapter ?: return
        val seen = mutableSetOf<String>()

        listOf(
            BluetoothProfile.HEADSET to "HEADSET",
            BluetoothProfile.A2DP    to "A2DP",
        ).forEach { (profileId, label) ->
            adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
                @RequiresPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    proxy.connectedDevices.forEach { device ->
                        seen.add(device.address)
                        if (!deviceCache.containsKey(device.address)) {
                            deviceCache[device.address] =
                                DeviceInfo(name = device.name ?: "Unknown", address = device.address)
                        }
                    }
                    adapter.closeProfileProxy(profile, proxy)
                    if (label == "A2DP") {
                        deviceCache.keys.retainAll(seen)
                        _devicesFlow.value = deviceCache.values.toList()
                        Log.d(TAG, "devices: ${deviceCache.values.joinToString { it.name }}")
                    }
                }
                override fun onServiceDisconnected(profile: Int) = Unit
            }, profileId)
        }
    }

    private fun applyBattery(device: BluetoothDevice, level: Int) {
        @Suppress("MissingPermission")
        val name = runCatching { device.name }.getOrNull() ?: "Unknown"
        val current = deviceCache[device.address] ?: DeviceInfo(name = name, address = device.address)
        deviceCache[device.address] = current.copy(batteryMain = level)
        _devicesFlow.value = deviceCache.values.toList()
        Log.d(TAG, "applyBattery $name = $level%")
    }

    // -----------------------------------------------------------------------------------------
    // AT-command battery parsers
    // -----------------------------------------------------------------------------------------

    /** Returns a 0–100 battery percentage, or null if this command carries none. */
    private fun parseBattery(cmd: String?, args: Array<*>?): Int? {
        if (cmd == null || args == null) return null
        return when {
            // Apple: +IPHONEACCEV=<numPairs>,<key1>,<val1>,...  key 1 => battery (0..9)
            cmd.contains("IPHONEACCEV") -> parseAppleAccev(args)
            // Sony/Plantronics: +XEVENT=BATTERY,<level>,<numLevels>,...
            cmd.contains("XEVENT")      -> parseXEvent(args)
            // Android HF battery indicator: +ANDROID=<...> or +XAPL handled loosely
            cmd.contains("ANDROID")     -> parseGeneric(args)
            else -> null
        }
    }

    private fun parseAppleAccev(args: Array<*>): Int? {
        // args = [numPairs, key1, val1, key2, val2, ...] — values may be Int or String
        val nums = args.map { (it as? Int) ?: (it as? String)?.trim()?.toIntOrNull() }
        val numPairs = nums.getOrNull(0) ?: return null
        for (i in 0 until numPairs) {
            val key = nums.getOrNull(1 + i * 2)
            val value = nums.getOrNull(2 + i * 2)
            if (key == 1 && value != null) {
                // Apple encodes battery as 0..9 → (value + 1) * 10 percent
                return ((value + 1) * 10).coerceIn(0, 100)
            }
        }
        return null
    }

    private fun parseXEvent(args: Array<*>): Int? {
        // e.g. ["BATTERY", level, numLevels, ...]
        val list = args.toList()
        val tag = list.getOrNull(0) as? String ?: return null
        if (!tag.equals("BATTERY", ignoreCase = true)) return null
        val level = (list.getOrNull(1) as? Int) ?: (list.getOrNull(1) as? String)?.toIntOrNull() ?: return null
        val max   = (list.getOrNull(2) as? Int) ?: (list.getOrNull(2) as? String)?.toIntOrNull() ?: return null
        if (max <= 1) return null
        // level is 0-based out of `max` steps
        return (level * 100 / (max - 1)).coerceIn(0, 100)
    }

    private fun parseGeneric(args: Array<*>): Int? {
        // Best-effort: find the first plausible 0..100 integer
        return args.firstNotNullOfOrNull { a ->
            ((a as? Int) ?: (a as? String)?.trim()?.toIntOrNull())?.takeIf { it in 0..100 }
        }
    }

    companion object {
        private const val TAG = "SneakPeek"
        private const val SAMSUNG_COMPANY_ID = 117   // Bluetooth SIG company ID for Samsung
    }
}

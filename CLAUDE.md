# BtLive — Bluetooth Battery Live Notification App

## What This App Does

A minimal Android app that shows a **Live Notification** (Now Bar / status bar chip on One UI 8+) displaying real-time battery percentages for all connected Bluetooth devices — no menus, no digging, just always visible.

Example Now Bar chip: `🎧 L 97% R 95%  ⌚ 62%`

---

## Research Summary

### Live Updates API (Android 16 / API 36)
- Uses `Notification.ProgressStyle` — the new style class for progress-centric / live notifications
- Requires permission: `android.permission.POST_PROMOTED_NOTIFICATIONS`
- Only works on Android 16 (API 36)+, which maps to **One UI 8+** on Samsung devices
- These notifications get **top ranking** in the notification drawer and show as a chip in the status bar / Now Bar on Samsung
- Reference: https://developer.android.com/about/versions/16/features/progress-centric-notifications
- Reference: https://developer.android.com/develop/ui/views/notifications/progress-centric

### Bluetooth Battery Level API
- Use `BluetoothDevice.getMetadata(BluetoothDevice.METADATA_MAIN_BATTERY_LEVEL)` — returns byte array, parse as int
- Alternatively, register a `BluetoothDevice.ACTION_METADATA_CHANGED` broadcast receiver to get live updates when battery changes
- For headphones with L/R/Case split: `METADATA_UNTETHERED_LEFT_BATTERY`, `METADATA_UNTETHERED_RIGHT_BATTERY`, `METADATA_UNTETHERED_CASE_BATTERY`
- Requires permission: `android.permission.BLUETOOTH_CONNECT` (Android 12+)
- Not all devices report battery — handle null/empty gracefully

### Foreground Service
- The app needs a **Foreground Service** to keep running and updating the notification
- Use `ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE`
- Register a `BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED` broadcast to start/stop tracking

---

## Project Setup

```
Language: Kotlin
Min SDK: 28 (Android 9)
Target/Compile SDK: 36 (Android 16)
Build tool: Gradle with Kotlin DSL (build.gradle.kts)
UI: Jetpack Compose (just for the settings/main screen, minimal)
Architecture: Simple — Service + BroadcastReceiver + NotificationManager
```

### Dependencies (build.gradle.kts)
```kotlin
implementation("androidx.core:core-ktx:1.16.0")
implementation("androidx.lifecycle:lifecycle-service:2.9.0")
implementation("androidx.startup:startup-runtime:1.2.0")
```

No third-party BT libraries needed — use Android SDK directly.

---

## File Structure

```
app/
  src/main/
    AndroidManifest.xml
    java/com/btlive/
      MainActivity.kt          // Simple toggle UI — start/stop service
      BtLiveService.kt         // Foreground service, owns the notification
      BtBatteryMonitor.kt      // Handles BT device scanning + battery polling
      LiveNotificationManager.kt // Builds and updates the Notification.ProgressStyle
      DeviceInfo.kt            // Data class: name, address, batteryL, batteryR, batteryCase
    res/
      drawable/                // ic_headphones.xml, ic_watch.xml (vector assets)
      values/strings.xml
```

---

## Implementation Plan

### Step 1 — AndroidManifest.xml
Declare:
- Permissions: `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`
- The foreground service with `android:foregroundServiceType="connectedDevice"`
- A boot receiver to restart the service after reboot (optional but nice)

### Step 2 — DeviceInfo.kt
```kotlin
data class DeviceInfo(
    val name: String,
    val address: String,
    val batteryMain: Int?,      // -1 = unknown
    val batteryLeft: Int?,
    val batteryRight: Int?,
    val batteryCase: Int?
)
```

### Step 3 — BtBatteryMonitor.kt
- On start: get `BluetoothAdapter.bondedDevices`, filter to connected ones
- For each device: read `getMetadata()` for all battery keys
- Register `BluetoothDevice.ACTION_METADATA_CHANGED` broadcast receiver to get live updates
- Register `BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED` to add/remove devices
- Expose a `StateFlow<List<DeviceInfo>>` that `BtLiveService` collects

```kotlin
// Reading battery level example
fun readBattery(device: BluetoothDevice, key: Int): Int? {
    val bytes = device.getMetadata(key) ?: return null
    return String(bytes).toIntOrNull()
}
```

### Step 4 — LiveNotificationManager.kt
Build the `Notification.ProgressStyle` notification:

```kotlin
// Android 16+ only block
@RequiresApi(36)
fun buildLiveNotification(devices: List<DeviceInfo>): Notification {
    val style = Notification.ProgressStyle()
    // ProgressStyle doesn't show arbitrary text by itself —
    // use setContentTitle + setContentText for the battery summary
    // Segments can represent battery fill levels visually

    val summary = devices.joinToString("  ") { device ->
        buildDeviceString(device)
    }

    return Notification.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_bluetooth)
        .setContentTitle("Connected Devices")
        .setContentText(summary)  // e.g. "🎧 L97% R95%  ⌚ 62%"
        .setStyle(style)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        .build()
}

fun buildDeviceString(d: DeviceInfo): String {
    return if (d.batteryLeft != null && d.batteryRight != null) {
        "${d.name.take(8)}  L${d.batteryLeft}% R${d.batteryRight}%"
    } else if (d.batteryMain != null) {
        "${d.name.take(10)}  ${d.batteryMain}%"
    } else {
        "${d.name.take(10)}  --"
    }
}
```

> **Note for Claude Code:** The `Notification.ProgressStyle` API is new in API 36. Use `@RequiresApi(Build.VERSION_CODES.BAKLAVA)` or the integer `36`. For older devices, fall back to a standard `Notification.Builder` without ProgressStyle.

### Step 5 — BtLiveService.kt
- `LifecycleService` that starts a coroutine scope
- Calls `startForeground(NOTIF_ID, initialNotification)`
- Collects `BtBatteryMonitor.devicesFlow` and calls `notificationManager.notify()` on each emission
- Polling fallback: if `ACTION_METADATA_CHANGED` doesn't fire reliably, add a coroutine that re-reads battery every 60 seconds

```kotlin
class BtLiveService : LifecycleService() {
    override fun onCreate() {
        super.onCreate()
        val monitor = BtBatteryMonitor(this)
        val notifManager = LiveNotificationManager(this)

        startForeground(NOTIF_ID, notifManager.buildInitial(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        lifecycleScope.launch {
            monitor.devicesFlow.collect { devices ->
                notifManager.update(devices)
            }
        }
    }
}
```

### Step 6 — MainActivity.kt
Simple Compose screen:
- Show toggle: "BtLive is running / stopped"
- Button to start/stop the service
- List of currently detected devices and their battery levels (for debugging)
- Request `POST_NOTIFICATIONS` and `BLUETOOTH_CONNECT` permissions on launch

---

## Key Constraints & Gotchas

1. **`POST_PROMOTED_NOTIFICATIONS` is required** for the notification to appear in the Now Bar / status bar chip. Without it, it shows as a normal notification only.

2. **Battery metadata availability**: Galaxy Buds report L/R/Case battery via the untethered metadata keys. Galaxy Watch reports via `METADATA_MAIN_BATTERY_LEVEL`. Third-party devices vary — always null-check.

3. **`ACTION_METADATA_CHANGED` reliability**: This broadcast is documented but may not fire consistently on all devices/OEMs. Add a 60s polling coroutine as a fallback.

4. **One UI 8.5 specific**: On Samsung One UI 8.5, the Now Bar picks up `Notification.ProgressStyle` notifications automatically. No Samsung-specific SDK needed.

5. **Notification channel**: Create channel with importance `IMPORTANCE_LOW` (silent, no sound) — this is a status display, not an alert.

6. **Cold start / boot**: The service should auto-start when any BT device connects. Use a `BroadcastReceiver` for `ACTION_CONNECTION_STATE_CHANGED` registered in the manifest (not just in-code) so it works even when app is closed.

---

## Permissions Summary

```xml
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_SCAN" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.POST_PROMOTED_NOTIFICATIONS" />
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
```

---

## Out of Scope (for now)
- Quick-settings tile
- Per-device tap → open BT settings (can add later via `PendingIntent` on the notification)
- Low battery alerts
- iOS / WearOS companion

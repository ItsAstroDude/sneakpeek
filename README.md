# 👀 SneakPeek

> Always-on Bluetooth battery in your Now Bar. No menus. No digging. Just a glance.

![Android 16+](https://img.shields.io/badge/Android-16%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
![One UI 8+](https://img.shields.io/badge/One%20UI-8%2B-1428A0?style=flat-square&logo=samsung&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Status: shelved](https://img.shields.io/badge/status-shelved-orange?style=flat-square)
![License: MIT](https://img.shields.io/badge/License-MIT-yellow?style=flat-square)

---

## ⚠️ Project status: shelved (may revisit)

**The original goal — showing Galaxy Buds / Watch battery in the Now Bar — turned out to be
impossible for a normal, sideloaded app on Samsung One UI.** Not a bug, not a missing line of
code: it's a hard permission wall that Android/Samsung enforce. The full investigation is
documented below so a future attempt doesn't start from zero.

The codebase **builds and runs**, and successfully:
- Detects connected Bluetooth devices and their names
- Runs a foreground service with a colorized `Notification.ProgressStyle` live notification
- Posts and updates that notification in real time

What it **can't** do (and why) is the whole point of the writeup below.

---

## What it was meant to be

You have your Galaxy Buds in. Your Watch on your wrist. To check their battery you open
Settings → Bluetooth → tap the device → read a number. SneakPeek was meant to put that readout
directly in the Now Bar / status-bar chip — always visible, zero interaction:

```
🎧 L 97%  R 95%   ⌚ 62%
```

---

## 🧱 Why it doesn't work (the wall)

Every public way to read Bluetooth accessory battery is blocked on Samsung One UI. Each was
verified on a **Galaxy Z Flip7 (SM-F766B, One UI 8 / Android 16)** with Galaxy Buds2 Pro + Watch6
Classic connected:

| Approach | Result | Detail |
|---|---|---|
| `BluetoothDevice.getMetadata(METADATA_*_BATTERY)` — the documented approach | ❌ | Requires **`BLUETOOTH_PRIVILEGED`** (`signature\|privileged`). Reflection reaches the method, but the check runs in the system Bluetooth process and throws `SecurityException`. Only platform-signed / `priv-app` apps can hold it. |
| BLE GATT Battery Service (`0x180F` / `0x2A19`) | ❌ | Galaxy Buds/Watch are dual-mode and **don't expose** a connectable LE Battery Service. `connectGatt(TRANSPORT_LE)` times out (`status=147`). |
| HFP vendor AT commands (`+IPHONEACCEV`, `+XEVENT`, `+ANDROID`) via `ACTION_VENDOR_SPECIFIC_HEADSET_EVENT` | ❌ | The only *public, no-root* path. But the Buds2 Pro **never emit** these on Android — confirmed by zero `AT+`/`IPHONEACCEV` traffic in the system log during a full reconnect. (This protocol is mostly an iOS-compat thing.) |

### The smoking gun

The data clearly exists — it's just locked away. During testing, Samsung's own privileged
`BatteryWidget` logged exactly what we wanted:

```
BatteryWidget/GalaxyBudsTypeConverter: {"mDeviceName":"Buds2 Pro","mBatteryLevel":82,
   "mExtraBatteryLevelLeft":82,"mExtraBatteryLevelRight":-1, ...}
BatteryWidget/DeviceInfoManager:        Watch6 Classic ... mBatteryLevel=69
```

So **Buds = 82%, Watch = 69%** were available to the OS — but only to Samsung's platform-signed
apps (BatteryWidget, Galaxy Wearable, SmartThings Find). A third-party app cannot reach them.

### Bonus finding: the Now Bar is whitelisted too

Even the *promotion* to the Now Bar is gated. Setting `FLAG_PROMOTED_ONGOING` /
`NotificationCompat.setRequestPromotedOngoing(true)` + colorized `ProgressStyle` is **not enough**
on One UI — Samsung promotes only an allowlist of packages. The community
[`livebridge-for-samsung`](https://github.com/Spottq/livebridge-for-samsung) works around this by
**spoofing a whitelisted package id** (`com.locnall.KimGiSa`, KakaoNavi). Our notification
therefore lands in "More notifications", not the Now Bar chip.

### How LiveBridge "does it"

[LiveBridge](https://github.com/appsfolder/livebridge) appears to read accessory battery, but it
**never touches Bluetooth**. It's a `NotificationListenerService` that re-bridges *existing*
notifications from other apps into Live Updates. It only shows battery if some other (privileged)
app already posted it in a notification — Samsung doesn't reliably do that for earbuds.

---

## ✅ The only path to the full vision

A **rooted** device. With root you could:
- Install SneakPeek into `/system/priv-app` and allowlist `BLUETOOTH_PRIVILEGED` via a
  `privapp-permissions` XML (or a Magisk module), **or**
- Grant the permission through a Magisk / LSPosed module.

With `BLUETOOTH_PRIVILEGED` granted, a `getMetadata()` reflection approach works fully —
including the L/R/case split (the method resolves today; only the permission check fails). This
trips Samsung Knox (permanent) and breaks Samsung Pay / Secure Folder, so it's intentionally
**not** the default.

---

## 🔭 Possible future directions (kept open)

If revisited, the foreground-service + ProgressStyle + Compose shell is reusable. Candidate pivots
that need **no** privileged access:

- **Phone battery + charging** in the Now Bar (guaranteed, trivially testable)
- **Network speed** (↓/↑ live throughput — fully public APIs)
- **Generic BLE battery** for non-Samsung devices that *do* expose GATT `0x180F`
- **NotificationListenerService bridge** (LiveBridge model) for whatever battery notifications exist

---

## 🏗️ Building

```bash
git clone https://github.com/ItsAstroDude/sneakpeek.git
cd sneakpeek
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

**Requirements:** Android Studio with SDK 36 (Android 16), JDK 17+. Min SDK 28, target/compile SDK 36.

> Note: Android Studio's `updateDaemonJvm` may generate `gradle/gradle-daemon-jvm.properties`
> pinning a JetBrains JDK that the CLI can't auto-download. Delete that file to build from the
> command line (Studio uses its own bundled JDK).

---

## 📁 Structure

```
app/src/main/
  AndroidManifest.xml
  java/com/sneakpeek/
    MainActivity.kt            // Compose toggle UI + device list
    BtLiveService.kt           // Foreground service, owns the notification
    BtConnectionReceiver.kt    // Auto-start on BT connect / boot
    BtBatteryMonitor.kt        // Device discovery + (attempted) battery reads
    LiveNotificationManager.kt // Builds/updates the ProgressStyle notification
    DeviceInfo.kt              // Device + battery data class
  res/...
```

---

## License

MIT — do whatever you want with it.

package com.sneakpeek

/**
 * Snapshot of a connected Bluetooth device and its battery levels.
 *
 * @param name         Friendly device name (e.g. "Galaxy Buds3 Pro")
 * @param address      BT MAC address — used as a stable key
 * @param batteryMain  Single battery level (watches, phones, classic headphones). -1 = unknown.
 * @param batteryLeft  Left earbud level — null if device doesn't report it
 * @param batteryRight Right earbud level — null if device doesn't report it
 * @param batteryCase  Charging case level — null if device doesn't report it
 */
data class DeviceInfo(
    val name: String,
    val address: String,
    val batteryMain: Int? = null,  // -1 = connected but level unknown
    val batteryLeft: Int? = null,
    val batteryRight: Int? = null,
    val batteryCase: Int? = null,
) {
    /** True when the device has independent L/R earbud battery data. */
    val isTrueWireless: Boolean
        get() = batteryLeft != null && batteryRight != null

    /** Short label for the Now Bar chip — kept tight for the status-bar width budget. */
    fun toChipString(): String = when {
        isTrueWireless -> buildString {
            append(name.take(8).trimEnd())
            batteryLeft?.let  { append("  L$it%") }
            batteryRight?.let { append(" R$it%") }
            batteryCase?.let  { append(" C$it%") }
        }
        batteryMain != null && batteryMain >= 0 ->
            "${name.take(10).trimEnd()}  $batteryMain%"
        else ->
            "${name.take(10).trimEnd()}  --"
    }
}

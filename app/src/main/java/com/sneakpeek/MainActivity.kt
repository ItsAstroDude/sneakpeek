package com.sneakpeek

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    private lateinit var monitor: BtBatteryMonitor
    private var serviceRunning by mutableStateOf(false)

    // -----------------------------------------------------------------------------------------
    // Permission launcher
    // -----------------------------------------------------------------------------------------

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) startBtService()
    }

    // -----------------------------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        monitor = BtBatteryMonitor(applicationContext)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SneakPeekScreen(
                        monitor       = monitor,
                        serviceRunning = serviceRunning,
                        onToggle      = ::toggleService,
                    )
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Service control
    // -----------------------------------------------------------------------------------------

    @Suppress("MissingPermission")
    private fun toggleService() {
        if (serviceRunning) {
            stopService(Intent(this, BtLiveService::class.java))
            monitor.stop()           // stop the Activity's own monitor (drives the list)
            serviceRunning = false
        } else {
            requestPermissionsAndStart()
        }
    }

    private fun requestPermissionsAndStart() {
        val needed = buildList {
            if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (!hasPermission(Manifest.permission.POST_NOTIFICATIONS))  add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            startBtService()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    @Suppress("MissingPermission")
    private fun startBtService() {
        val intent = Intent(this, BtLiveService::class.java)
        startForegroundService(intent)
        monitor.start()              // also drive the in-app device list
        serviceRunning = true
    }

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}

// -----------------------------------------------------------------------------------------
// Composable UI
// -----------------------------------------------------------------------------------------

@Composable
fun SneakPeekScreen(
    monitor: BtBatteryMonitor,
    serviceRunning: Boolean,
    onToggle: () -> Unit,
) {
    val devices by monitor.devicesFlow.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Spacer(Modifier.height(24.dp))

        // App title
        Text(
            text = "SneakPeek",
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )

        Text(
            text = "Always-on BT battery in your Now Bar",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider()

        // Toggle button
        Button(
            onClick   = onToggle,
            modifier  = Modifier.fillMaxWidth(),
            colors    = ButtonDefaults.buttonColors(
                containerColor = if (serviceRunning)
                    MaterialTheme.colorScheme.error
                else
                    MaterialTheme.colorScheme.primary
            )
        ) {
            Text(
                text = if (serviceRunning) "Stop SneakPeek" else "Start SneakPeek",
                fontSize = 16.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        }

        // Status badge
        StatusBadge(running = serviceRunning)

        HorizontalDivider()

        // Device list — useful for debugging, shows live battery values
        Text(
            text  = "Connected Devices",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.Start)
        )

        if (devices.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text  = "No Bluetooth devices detected",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices, key = { it.address }) { device ->
                    DeviceRow(device)
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(running: Boolean) {
    val (label, color) = if (running)
        "● Running" to MaterialTheme.colorScheme.primary
    else
        "○ Stopped" to MaterialTheme.colorScheme.onSurfaceVariant

    Text(text = label, color = color, fontWeight = FontWeight.Medium)
}

@Composable
private fun DeviceRow(device: DeviceInfo) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text  = device.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text      = device.toChipString(),
                style     = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color     = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

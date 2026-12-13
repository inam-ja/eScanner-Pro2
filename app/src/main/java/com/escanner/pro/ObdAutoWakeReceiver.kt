package com.escanner.pro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Static manifest receiver that wakes eScanner Pro automatically in the background
 * whenever your car connects via Bluetooth (ELM327, Car Stereo ACL / HFP / A2DP),
 * when Bluetooth turns ON, or (optionally) when car USB charger power connects —
 * connecting immediately to the ELM327 and recording your trip & fuel economy.
 */
class ObdAutoWakeReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext
        val client = ObdSessionHolder.get(appCtx)

        when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val dev = extractBluetoothDevice(intent)
                val mac = dev?.address ?: ""
                val name = try { dev?.name ?: "" } catch (_: SecurityException) { "" }
                if (client.shouldWakeForBluetoothDevice(mac, name)) {
                    val label = name.ifBlank { mac.ifBlank { "Car Bluetooth" } }
                    ObdForegroundService.autoWake(appCtx, "Car linked ($label) — connecting to ELM327...")
                }
            }

            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                val profileState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                if (profileState == BluetoothProfile.STATE_CONNECTED) {
                    val dev = extractBluetoothDevice(intent)
                    val mac = dev?.address ?: ""
                    val name = try { dev?.name ?: "" } catch (_: SecurityException) { "" }
                    if (client.shouldWakeForBluetoothDevice(mac, name)) {
                        val label = name.ifBlank { mac.ifBlank { "Car Audio" } }
                        ObdForegroundService.autoWake(appCtx, "Car audio linked ($label) — connecting to ELM327...")
                    }
                }
            }

            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        // Only nudge if monitoring is already active; avoid false "Car Detected" wake at home
                        // (car ACL / HFP / A2DP link broadcasts wake the service automatically when in the car).
                        if (ObdForegroundService.isServiceActive && client.isMonitoringActive()) {
                            client.nudgeReconnectNow("Bluetooth turned ON — connecting to ELM327...")
                        }
                    }
                    BluetoothAdapter.STATE_TURNING_OFF,
                    BluetoothAdapter.STATE_OFF -> {
                        client.onBluetoothAdapterDisabled()
                    }
                }
            }

            Intent.ACTION_POWER_CONNECTED -> {
                if (client.shouldAutoWakeOnPower()) {
                    ObdForegroundService.autoWake(appCtx, "Car USB power detected — connecting to ELM327...")
                }
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Android 15 (API 35) restricts connectedDevice FGS launch directly from BOOT_COMPLETED.
                // On API 34 and below, resume standby immediately; on API 35+, ACL/HFP/A2DP/Power wakes seamlessly.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM && client.shouldResumeBackgroundMonitoring()) {
                    ObdForegroundService.autoWake(appCtx, "Standby resumed — waiting for car start...")
                }
            }
        }
    }
}

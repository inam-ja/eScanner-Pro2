package com.escanner.pro

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

class ObdForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "escanner_pro_native_v1"
        const val NOTIF_ID = 5021
        const val WAKE_NOTIF_ID = 5022
        const val ACTION_START = "com.escanner.pro.ACTION_START"
        const val ACTION_AUTO_WAKE = "com.escanner.pro.ACTION_AUTO_WAKE"
        const val ACTION_STOP = "com.escanner.pro.ACTION_STOP"
        const val EXTRA_WAKE_REASON = "wake_reason"
        const val EXTRA_FROM_WAKE_NOTIF = "from_wake_notif"

        @Volatile var isServiceActive: Boolean = false
            private set
        private val lastAutoWakeMonoMs = AtomicLong(-10_000L)

        fun start(context: Context) {
            val intent = Intent(context, ObdForegroundService::class.java).apply {
                action = ACTION_START
            }
            launchServiceSafely(context, intent, null)
        }

        fun autoWake(context: Context, reason: String) {
            val now = SystemClock.elapsedRealtime()
            val prev = lastAutoWakeMonoMs.get()
            if (now - prev < 3000L) return
            if (!lastAutoWakeMonoMs.compareAndSet(prev, now)) return

            val client = ObdSessionHolder.get(context.applicationContext)
            if (isServiceActive && client.isMonitoringActive()) {
                client.nudgeReconnectNow(reason)
                return
            }
            val intent = Intent(context, ObdForegroundService::class.java).apply {
                action = ACTION_AUTO_WAKE
                putExtra(EXTRA_WAKE_REASON, reason)
            }
            launchServiceSafely(context, intent, reason)
        }

        private fun launchServiceSafely(context: Context, intent: Intent, fallbackReason: String?) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val hasBtConnect = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasBtConnect) {
                    if (fallbackReason != null) {
                        postTapToStartFallbackNotification(context, fallbackReason)
                    }
                    return
                }
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                try {
                    context.startService(intent)
                } catch (_: Exception) {
                    if (fallbackReason != null) {
                        postTapToStartFallbackNotification(context, fallbackReason)
                    }
                }
            }
        }

        private fun postTapToStartFallbackNotification(context: Context, reason: String) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = NotificationChannel(
                        CHANNEL_ID,
                        "eScanner Pro Auto-Connect",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { setShowBadge(false) }
                    nm.createNotificationChannel(ch)
                }
                val openPi = PendingIntent.getActivity(
                    context, 2,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(EXTRA_FROM_WAKE_NOTIF, true)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val n = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_obd)
                    .setContentTitle("eScanner Pro V1.0 — Car Detected")
                    .setContentText("$reason Tap to open (Enable Unrestricted Battery in Setup for 100% hands-free wake).")
                    .setAutoCancel(true)
                    .setContentIntent(openPi)
                    .build()
                nm.notify(WAKE_NOTIF_ID, n)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            if (!isServiceActive) return
            try {
                context.stopService(Intent(context, ObdForegroundService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var receiverRegistered = false
    private var lastNotifText = ""
    private var cachedOpenPi: PendingIntent? = null
    private var cachedStopPi: PendingIntent? = null
    private var driveWakeLock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION")
    private fun extractBtDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            val client = ObdSessionHolder.get(applicationContext)
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val dev = extractBtDevice(intent)
                    val mac = dev?.address ?: ""
                    val name = try { dev?.name ?: "" } catch (_: SecurityException) { "" }
                    if (client.shouldWakeForBluetoothDevice(mac, name)) {
                        client.nudgeReconnectNow("Car Bluetooth linked — connecting to ELM327...")
                    }
                }
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        val dev = extractBtDevice(intent)
                        val mac = dev?.address ?: ""
                        val name = try { dev?.name ?: "" } catch (_: SecurityException) { "" }
                        if (client.shouldWakeForBluetoothDevice(mac, name)) {
                            client.nudgeReconnectNow("Car audio linked — connecting to ELM327...")
                        }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    when (state) {
                        BluetoothAdapter.STATE_ON -> {
                            client.nudgeReconnectNow("Bluetooth turned ON — connecting to ELM327...")
                        }
                        BluetoothAdapter.STATE_TURNING_OFF,
                        BluetoothAdapter.STATE_OFF -> {
                            releaseDriveWakeLock()
                            client.onBluetoothAdapterDisabled()
                        }
                    }
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    if (client.shouldAutoWakeOnPower()) {
                        client.nudgeReconnectNow("Car USB power linked — connecting to ELM327...")
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val mac = extractBtDevice(intent)?.address ?: ""
                    client.onRemoteAclDisconnected(mac)
                }
            }
        }
    }

    private val notifTicker = object : Runnable {
        override fun run() {
            val client = ObdSessionHolder.get(applicationContext)
            if (!client.isMonitoringActive()) {
                releaseDriveWakeLock()
                stopSelfClean()
                return
            }
            // Hold lightweight CPU wake lock ONLY during active CONNECTED driving so screen-off pocket trips never drop samples!
            if (client.isActivelyConnected()) {
                acquireDriveWakeLock()
            } else {
                releaseDriveWakeLock()
            }
            val text = client.getNotificationSummary()
            if (text != lastNotifText) {
                lastNotifText = text
                updateNotification(text)
            }
            handler.postDelayed(this, 3000L)
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireDriveWakeLock() {
        try {
            val wl = driveWakeLock ?: run {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eScannerPro:ActiveDriveTrip").apply {
                    setReferenceCounted(false)
                    driveWakeLock = this
                }
            }
            if (!wl.isHeld) {
                // 4-hour safety cap refreshed while driving; released immediately when ignition turns OFF
                wl.acquire(4L * 60L * 60L * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseDriveWakeLock() {
        try {
            driveWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceActive = true
        ensureChannel()
        registerBtEvents()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ObdSessionHolder.get(applicationContext).disconnectAsync()
            releaseDriveWakeLock()
            stopSelfClean()
            return START_NOT_STICKY
        }

        val canUseConnectedDeviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !canUseConnectedDeviceType) {
            stopSelf()
            return START_NOT_STICKY
        }

        val client = ObdSessionHolder.get(applicationContext)
        val isAutoWake = intent?.action == ACTION_AUTO_WAKE
        val wakeReason = intent?.getStringExtra(EXTRA_WAKE_REASON)

        // On OS START_STICKY restart (intent == null), exit cleanly if user stopped monitoring
        if (intent == null && !client.isMonitoringActive() && !client.shouldResumeBackgroundMonitoring()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val initialText = wakeReason ?: client.getNotificationSummary()
        lastNotifText = initialText
        val notif = buildNotification(initialText)

        // Promote to Foreground Service FIRST (official Android 14/15/16 requirement) before starting Bluetooth I/O
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canUseConnectedDeviceType) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
            try {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(WAKE_NOTIF_ID)
            } catch (_: Exception) {
            }
        } catch (_: Exception) {
            if (wakeReason != null) {
                postTapToStartFallbackNotification(applicationContext, wakeReason)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        if (isAutoWake) {
            val savedMac = client.getLastSavedMac()
            if (savedMac.isNotBlank() && client.hasSelectedVehicle()) {
                if (!client.isMonitoringActive()) {
                    client.connectAsync(savedMac, demo = false)
                } else {
                    client.nudgeReconnectNow(wakeReason ?: "Car turned ON — connecting to ELM327...")
                }
            }
        } else if (!client.isMonitoringActive() && client.shouldResumeBackgroundMonitoring()) {
            client.connectAsync(client.getLastSavedMac(), demo = false)
        }

        handler.removeCallbacks(notifTicker)
        handler.postDelayed(notifTicker, 2500L)
        return START_STICKY
    }

    override fun onTimeout(startId: Int) {
        try { ObdSessionHolder.get(applicationContext).pauseForServiceTimeout() } catch (_: Exception) {}
        stopSelfClean()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        try { ObdSessionHolder.get(applicationContext).pauseForServiceTimeout() } catch (_: Exception) {}
        stopSelfClean()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            ObdSessionHolder.get(applicationContext).flushFuelMeterNow()
        } catch (_: Exception) {
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun stopSelfClean() {
        handler.removeCallbacks(notifTicker)
        releaseDriveWakeLock()
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun registerBtEvents() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        try {
            ContextCompat.registerReceiver(this, btReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "eScanner Pro Auto-Connect",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps eScanner Pro connected and recording trips automatically when your car turns ON."
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openPi = cachedOpenPi ?: PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ).also { cachedOpenPi = it }

        val stopPi = cachedStopPi ?: PendingIntent.getService(
            this, 1,
            Intent(this, ObdForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ).also { cachedStopPi = it }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_obd)
            .setContentTitle("eScanner Pro V1.0")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPi)
            .addAction(0, "Stop Monitoring", stopPi)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        isServiceActive = false
        handler.removeCallbacks(notifTicker)
        releaseDriveWakeLock()
        try {
            ObdSessionHolder.get(applicationContext).flushFuelMeterNow()
        } catch (_: Exception) {
        }
        if (receiverRegistered) {
            try { unregisterReceiver(btReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

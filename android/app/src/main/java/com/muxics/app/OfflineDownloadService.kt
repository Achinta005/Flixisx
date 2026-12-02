package com.muxics.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class OfflineDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val downloads get() = (application as MuxicsApp).offline
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private val connectivity get() = getSystemService(ConnectivityManager::class.java)
    private val networkChanges = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = checkConnection()
        override fun onLost(network: Network) = checkConnection()

        private fun checkConnection() {
            scope.launch { downloads.checkNetwork() }
        }
    }
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var openApp: PendingIntent
    private var monitor: Job? = null
    private var latestStartId = 0

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Offline downloads", NotificationManager.IMPORTANCE_LOW)
        )
        openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:OfflineDownloads")
            .apply { setReferenceCounted(false) }
        connectivity.registerDefaultNetworkCallback(networkChanges)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (monitor?.isActive != true) {
            try {
                val notification = runningNotification(downloads.batchPercent())
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (e: IllegalStateException) {
                Log.w("OfflineDownloads", "Could not enter the foreground", e)
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            monitor = scope.launch { monitorProgress() }
        }
        return START_NOT_STICKY
    }

    private suspend fun monitorProgress() {
        var hadDownloads = false
        var lastStatus: Triple<String, Int, Boolean>? = null
        while (downloads.hasWork) {
            downloads.checkNetwork()
            val percent = downloads.batchPercent()
            val status = Triple(statusText(), percent, !downloads.busy)
            if (downloads.busy && downloads.batchTotal > 0) hadDownloads = true
            if (status != lastStatus) {
                notifications.notify(NOTIFICATION_ID, runningNotification(percent))
                lastStatus = status
            }
            if (downloads.waitingForNetwork && !downloads.savingLocally) {
                releaseWakeLock()
            } else if (!wakeLock.isHeld) {
                wakeLock.acquire(6 * 60 * 60 * 1000L)
            }
            delay(1_000)
        }

        releaseWakeLock()
        if (stopSelfResult(latestStartId)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (hadDownloads && downloads.batchDone > 0) {
                val failures = downloads.failed.size
                val saved = (downloads.batchDone - failures).coerceAtLeast(0)
                val message = if (failures > 0) "$saved saved · $failures failed" else "$saved saved on this device"
                notifications.notify(
                    NOTIFICATION_ID,
                    notification("Offline downloads finished", message).setAutoCancel(true).build(),
                )
            }
        }
    }

    private fun OfflineManager.batchPercent() = (batchProgress * 100).roundToInt()

    private fun statusText() = when {
        downloads.waitingForNetwork && !downloads.savingLocally -> if (downloads.wifiOnly) "Waiting for Wi-Fi" else "Waiting for a connection"
        downloads.finishingLocally -> "Saving on this device · ${downloads.batchPercent()}%"
        downloads.busy -> "${downloads.batchDone} of ${downloads.batchTotal} processed · ${downloads.batchPercent()}%"
        else -> "Syncing the offline library…"
    }

    private fun runningNotification(percent: Int): Notification =
        notification("Offline downloads", statusText())
            .setProgress(100, percent, !downloads.busy)
            .setOngoing(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()

    private fun notification(title: String, text: String): Notification.Builder =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)

    override fun onTimeout(startId: Int, fgsType: Int) {
        downloads.cancelAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        connectivity.unregisterNetworkCallback(networkChanges)
        releaseWakeLock()
        super.onDestroy()
    }

    private fun releaseWakeLock() {
        if (wakeLock.isHeld) wakeLock.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val CHANNEL_ID = "offline_downloads"
        const val NOTIFICATION_ID = 4081
    }
}

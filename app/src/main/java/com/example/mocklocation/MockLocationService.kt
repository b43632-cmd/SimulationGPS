package com.example.mocklocation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.provider.ProviderProperties
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

/** Never persisted: a dead process cannot leave a saved "running" flag. */
object MockServiceStatus {
    private val mutable = MutableLiveData(MockStatus())
    val status: LiveData<MockStatus> = mutable
    fun publish(status: MockStatus) { mutable.value = status }
}

class MockLocationService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var backend: MockBackend
    private lateinit var session: MockSession
    private val tick = object : Runnable {
        override fun run() {
            session.tick()
            if (session.status.phase == MockPhase.RUNNING) handler.postDelayed(this, 1000)
            else stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        backend = ProviderMockBackend(AndroidMockProviderAccess(this,
            getSystemService(Context.LOCATION_SERVICE) as LocationManager))
        session = MockSession(backend) { status ->
            MockServiceStatus.publish(status)
            if (status.phase == MockPhase.ERROR) Log.e(TAG, status.detail)
            if (status.phase == MockPhase.RUNNING) {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(status))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "模擬定位狀態", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        handler.removeCallbacks(tick)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val target = Coordinates(
            intent?.getDoubleExtra("LAT", Double.NaN) ?: Double.NaN,
            intent?.getDoubleExtra("LNG", Double.NaN) ?: Double.NaN
        )
        try {
            startForeground(NOTIFICATION_ID, notification(MockStatus(MockPhase.STARTING, target)))
        } catch (e: Exception) {
            MockServiceStatus.publish(MockStatus(MockPhase.ERROR, detail = "無法啟動定位服務，請檢查位置權限：" + e.message))
            stopSelf()
            return START_NOT_STICKY
        }
        session.start(target)
        if (session.status.phase != MockPhase.RUNNING) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.postDelayed(tick, 1000)
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        // Keep the error visible rather than immediately replacing it with "stopped".
        if (MockServiceStatus.status.value?.phase == MockPhase.ERROR) {
            try { backend.clear() } catch (e: Exception) { Log.e(TAG, "Cleanup failed", e) }
        } else {
            session.stop()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(status: MockStatus): Notification {
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle(if (status.phase == MockPhase.RUNNING) "模擬定位執行中" else "正在啟動模擬定位")
            .setContentText(status.target?.let { "座標：" + it.latitude + ", " + it.longitude })
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止定位", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "MockLocationService"
        private const val CHANNEL_ID = "MockLocationServiceChannel"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.example.mocklocation.STOP"
    }
}

private class AndroidMockProviderAccess(
    private val context: Context,
    private val manager: LocationManager
) : MockProviderAccess {
    override fun isLocationEnabled() = LocationManagerCompat.isLocationEnabled(manager)

    override fun add(provider: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager.addTestProvider(provider, ProviderProperties.Builder()
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(ProviderProperties.ACCURACY_FINE)
                .build())
        } else {
            addLegacyProvider(provider)
        }
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("WrongConstant")
    private fun addLegacyProvider(provider: String) {
        // Before API 31 this overload uses Criteria's constants (same underlying values).
        manager.addTestProvider(provider, false, false, false, false, true, true, true,
            android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE)
    }

    override fun enable(provider: String) = manager.setTestProviderEnabled(provider, true)

    override fun push(provider: String, target: Coordinates) {
        manager.setTestProviderLocation(provider, Location(provider).apply {
            latitude = target.latitude
            longitude = target.longitude
            altitude = 0.0
            speed = 0f
            bearing = 0f
            accuracy = 3f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            extras = android.os.Bundle().apply {
                putInt("satellites", 12)
                putInt("satellitesInView", 15)
            }
        })
    }

    override fun remove(provider: String) = manager.removeTestProvider(provider)

    @Suppress("DEPRECATION")
    override fun diagnostics(): String {
        val appOps = try {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_MOCK_LOCATION,
                    android.os.Process.myUid(), context.packageName)
            } else {
                ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_MOCK_LOCATION,
                    android.os.Process.myUid(), context.packageName)
            }
            when (mode) {
                android.app.AppOpsManager.MODE_ALLOWED -> "allowed（系統已允許）"
                android.app.AppOpsManager.MODE_IGNORED -> "ignored（系統忽略）"
                android.app.AppOpsManager.MODE_ERRORED -> "errored（系統拒絕）"
                android.app.AppOpsManager.MODE_DEFAULT -> "default（未明確授權）"
                android.app.AppOpsManager.MODE_FOREGROUND -> "foreground（僅前景）"
                else -> "mode=" + mode
            }
        } catch (e: Exception) { "無法讀取：" + e.javaClass.simpleName }
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        return "版本：" + version + "；Android " + Build.VERSION.RELEASE +
            "（API " + Build.VERSION.SDK_INT + "）\n裝置：" + Build.MANUFACTURER + " " + Build.MODEL +
            "\n套件：" + context.packageName + "\n模擬定位 AppOps：" + appOps
    }
}

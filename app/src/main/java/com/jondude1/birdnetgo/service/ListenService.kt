package com.jondude1.birdnetgo.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.MainActivity
import com.jondude1.birdnetgo.R
import com.jondude1.birdnetgo.engine.DetectionEngine
import com.jondude1.birdnetgo.engine.EngineStatus
import com.jondude1.birdnetgo.engine.SourceState
import com.jondude1.birdnetgo.server.BirdServer
import com.jondude1.birdnetgo.server.NetworkAddresses
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Foreground service: keeps the audio sources (camera streams, optionally the microphone) and the web server alive while the screen is off. */
class ListenService : Service() {

    private val app get() = application as BirdApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var engine: DetectionEngine? = null
    private var server: BirdServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (EngineStatus.value.running) return START_NOT_STICKY

        createChannel()
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification("Starting…"), foregroundTypes())
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
            EngineStatus.update { it.copy(running = false, message = "Could not start: ${t.message ?: t.javaClass.simpleName}") }
            stopSelf()
            return START_NOT_STICKY
        }
        EngineStatus.update { it.copy(running = true, listening = false, startedAtMs = System.currentTimeMillis(), message = null) }
        scope.launch { begin() }
        return START_NOT_STICKY
    }

    private fun begin() {
        acquireLocks()
        val e = DetectionEngine(app)
        val err = e.start()
        if (err != null) {
            EngineStatus.update { it.copy(running = false, message = err) }
            stopSelf()
            return
        }
        engine = e
        startServer()

        // Open, close or reopen audio sources when the camera list or a stream address changes.
        scope.launch {
            app.prefs.flow.map { st -> st.activeSources.map { it.connectionKey() + "|" + it.name } }
                .distinctUntilChanged().drop(1)
                .collect {
                    e.reconcile()
                    updateForegroundType()
                    refreshNotification()
                }
        }
        // Restart only the web server when its settings change.
        scope.launch {
            app.prefs.flow.map { Triple(it.port, it.bindAll, it.password) }
                .distinctUntilChanged().drop(1)
                .collect { stopServer(); startServer() }
        }
        // Housekeeping: notification text and clip retention.
        scope.launch {
            var tick = 0
            while (isActive) {
                if (tick % 15 == 0) {
                    runCatching {
                        val s = app.prefs.value
                        app.clips.prune(s.retentionDays, s.maxClipMb)
                    }
                }
                refreshNotification()
                tick++
                delay(60_000)
            }
        }
    }

    /** The microphone type is only allowed (and only needed) while the phone microphone is switched on and permitted. */
    private fun foregroundTypes(): Int {
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        val micWanted = app.prefs.value.sources.any { it.isMic && it.enabled }
        val micAllowed = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micWanted && micAllowed) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return type
    }

    private fun updateForegroundType() {
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification("Updating…"), foregroundTypes())
        } catch (t: Throwable) {
            Log.w(TAG, "could not change foreground type", t)
        }
    }

    private fun startServer() {
        val s = app.prefs.value
        try {
            val srv = BirdServer(app, if (s.bindAll) null else "127.0.0.1", s.port, s.password)
            srv.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
            server = srv
            val urls = if (s.bindAll) NetworkAddresses.urls(s.port) else listOf("http://127.0.0.1:${s.port}")
            EngineStatus.update { it.copy(serverUrls = urls) }
        } catch (t: Throwable) {
            Log.e(TAG, "server start failed", t)
            EngineStatus.update {
                it.copy(serverUrls = emptyList(), message = "Dashboard could not start on port ${s.port}: ${t.message}")
            }
        }
        refreshNotification()
    }

    private fun stopServer() {
        runCatching { server?.stop() }
        server = null
    }

    override fun onDestroy() {
        scope.cancel()
        stopServer()
        engine?.stop()
        engine = null
        releaseLocks()
        EngineStatus.update { it.copy(running = false, listening = false, serverUrls = emptyList(), levelDb = -90f) }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ notification

    private fun refreshNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val (start, end) = todayRange()
        val today = app.db.speciesAgg(start, end)
        val url = EngineStatus.value.serverUrls.firstOrNull()
        val sources = EngineStatus.value.sources
        val text = buildString {
            if (sources.isNotEmpty()) append("${sources.count { it.state == SourceState.LIVE }} of ${sources.size} sources live · ")
            append("${today.sumOf { it.count }} detections · ${today.size} species today")
            if (url != null) append(" · $url")
        }
        nm.notify(NOTIF_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ListenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bird)
            .setContentTitle("BirdNET-Go is listening")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Listening", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while BirdNET-Go is listening and serving the dashboard"
                }
            )
        }
    }

    private fun todayRange(): Pair<Long, Long> {
        val z = ZoneId.systemDefault()
        val d = LocalDate.now()
        return d.atStartOfDay(z).toInstant().toEpochMilli() to d.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
    }

    // ------------------------------------------------------------------ locks

    private fun acquireLocks() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "birdnetgo:listen").apply {
            setReferenceCounted(false)
            acquire()
        }
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "birdnetgo:wifi").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        wifiLock = null
    }

    companion object {
        private const val TAG = "ListenService"
        private const val CHANNEL_ID = "listening"
        private const val NOTIF_ID = 1
        const val ACTION_START = "com.jondude1.birdnetgo.START"
        const val ACTION_STOP = "com.jondude1.birdnetgo.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, ListenService::class.java).setAction(ACTION_START)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ListenService::class.java))
        }
    }
}

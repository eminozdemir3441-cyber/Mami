package com.autocolor.assistant

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CaptureService : Service() {

    companion object {
        const val ACTION_PREPARE = "com.autocolor.assistant.PREPARE"
        const val ACTION_START = "com.autocolor.assistant.START"
        const val ACTION_STOP = "com.autocolor.assistant.STOP"
        const val ACTION_PICK = "com.autocolor.assistant.PICK"
        const val ACTION_QUIT = "com.autocolor.assistant.QUIT"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_DELAY = "delay"
        private const val CHANNEL_ID = "autocolor_control"
        private const val NOTIF_ID = 1001

        @Volatile
        var instance: CaptureService? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: AppPrefs
    private var projection: MediaProjection? = null
    private var capturer: ScreenCapturer? = null
    private var engine: PaintEngine? = null
    private var quitting = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
        val ch = NotificationChannel(CHANNEL_ID, "AutoColor kontrolü", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_PREPARE) {
            prepare(intent)
            return START_NOT_STICKY
        }
        if (engine == null) {          // süreç yeniden doğduysa / hazırlık yoksa
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_START -> engine?.start()
            ACTION_STOP -> engine?.stop()
            ACTION_PICK -> startPicker(intent.getLongExtra(EXTRA_DELAY, 900L))
            ACTION_QUIT -> quit()
        }
        return START_NOT_STICKY
    }

    private fun prepare(intent: Intent) {
        if (projection != null) return
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        val note = buildNotification(EngineState.READY, "Ekran paylaşımı hazırlanıyor…")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, note)
        }
        if (data == null) { quit(); return }
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val p = mpm.getMediaProjection(code, data)
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { main.post { quit() } }
            }, main)
            projection = p
            val cap = ScreenCapturer(this, p)
            cap.start()
            capturer = cap
            engine = PaintEngine(this, scope, cap, prefs) { s, t -> onEngineState(s, t) }
            instance = this
            onEngineState(EngineState.READY, "Hazır. Boyama uygulamasına geçip bildirimden Başlat'a basın.")
        } catch (e: Exception) {
            toast("Ekran yakalama başlatılamadı: ${e.message}")
            quit()
        }
    }

    private fun onEngineState(s: EngineState, text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(s, text))
    }

    private fun pi(action: String): PendingIntent {
        val i = Intent(this, CaptureService::class.java).setAction(action)
        return PendingIntent.getService(
            this, action.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(s: EngineState, text: String): Notification {
        val running = s == EngineState.WAITING || s == EngineState.RUNNING || s == EngineState.PAUSED
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_brush)
            .setContentTitle("AutoColor Assistant")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (running) b.addAction(0, "Durdur", pi(ACTION_STOP)) else b.addAction(0, "Başlat", pi(ACTION_START))
        b.addAction(0, "Seç", pi(ACTION_PICK))
        b.addAction(0, "Kapat", pi(ACTION_QUIT))
        return b.build()
    }

    private fun startPicker(delayMs: Long) {
        val e = engine ?: return
        if (e.isBusy) { toast("Önce boyamayı durdurun"); return }
        val acc = PaintAccessibilityService.instance
        if (acc == null) { toast("Erişilebilirlik hizmeti kapalı"); return }
        scope.launch {
            delay(delayMs)   // bildirim panelinin kapanmasını bekle
            val bmp = capturer?.grabFrame()
            if (bmp == null) { toast("Ekran görüntüsü alınamadı"); return@launch }
            withContext(Dispatchers.Main) { acc.showPicker(bmp, prefs) }
        }
    }

    private fun toast(msg: String) {
        main.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }
    }

    private fun quit() {
        if (quitting) return
        quitting = true
        engine?.stop()
        PaintAccessibilityService.instance?.dismissPicker()
        capturer?.release(); capturer = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        instance = null
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        instance = null
        if (!quitting) {
            quitting = true
            capturer?.release()
            try { projection?.stop() } catch (_: Exception) {}
            scope.cancel()
        }
        super.onDestroy()
    }
}

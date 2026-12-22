package jp.qko.konomitvviewer

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

internal fun Context.requestRecordingNotifications() {
    if (this is Activity && Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 127)
    }
}

internal fun Context.recordingDirectory() = getExternalFilesDir(null)?.let { File(it, "iptv_recordings") }

class IptvRecordingService : Service() {
    companion object {
        internal val active = MutableStateFlow<List<IptvRecording>>(emptyList())
        private const val CHANNEL = "iptv_recording"

        private fun stopIntent(context: Context, item: IptvRecording) =
            Intent(context, IptvRecordingService::class.java).setAction(item.id)

        internal fun stop(context: Context, item: IptvRecording) {
            context.startService(stopIntent(context, item))
        }
    }

    private inner class Session(val item: IptvRecording) {
        val stream = IptvStream()
        val number = item.id.hashCode().or(1)
        val notification = Notification.Builder(this@IptvRecordingService, CHANNEL)
            .setSmallIcon(R.drawable.ic_nav_iptv)
            .setContentTitle("録画中 · ${item.channel}")
            .setContentText(item.title)
            .setOngoing(true).setUsesChronometer(true).setWhen(System.currentTimeMillis())
            .addAction(Notification.Action.Builder(null, "停止",
                PendingIntent.getService(this@IptvRecordingService, 0, stopIntent(this@IptvRecordingService, item),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        val deadline = Runnable { stop() }
        lateinit var worker: Thread
        var stopping = false

        fun stop() {
            stopping = true
            stream.stop()
            worker.interrupt()
        }

        fun start() {
            val duration = item.end - System.currentTimeMillis()
            if (item.end != Long.MAX_VALUE) handler.postDelayed(deadline, duration.coerceAtLeast(0))
            worker = thread(name = "IPTV recording") {
                val lock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KonomiTV:IPTV")
                val result = runCatching {
                    if (item.end == Long.MAX_VALUE) lock.acquire() else lock.acquire(duration.coerceAtLeast(1))
                    val dir = requireNotNull(recordingDirectory())
                    check(dir.isDirectory || dir.mkdirs())
                    val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                    fun safe(value: String) = value.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").take(33)
                    val file = File(dir, "${date}_${safe(item.channel)}_${safe(item.title)}_${item.id.take(8)}.ts")
                    val temp = File(dir, file.name + ".part")
                    try {
                        temp.outputStream().buffered().use { stream.write(item.stream, it) }
                    } finally {
                        if (temp.length() == 0L) temp.delete() else check(temp.renameTo(file))
                    }
                }
                if (lock.isHeld) runCatching { lock.release() }
                handler.post { finishSession(this, result.isFailure && !stopping) }
            }
        }
    }

    private val sessions = linkedMapOf<String, Session>()
    private val handler = Handler(Looper.getMainLooper())
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "IPTV録画", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val data = intent?.getStringExtra("recording")
        if (data == null) {
            sessions[intent?.action]?.stop()
            if (sessions.isEmpty()) stopSelf(startId)
            return START_NOT_STICKY
        }
        val item = Json.decodeFromString<IptvRecording>(data)
        if (item.id in sessions) return START_NOT_STICKY
        val session = Session(item)
        if (sessions.isEmpty()) startForeground(session.number, session.notification)
        else notifications.notify(session.number, session.notification)
        sessions[item.id] = session
        active.value = sessions.values.map { it.item }
        session.start()
        return START_NOT_STICKY
    }

    private fun finishSession(session: Session, failed: Boolean) {
        handler.removeCallbacks(session.deadline)
        if (sessions.remove(session.item.id) == null) return
        active.value = sessions.values.map { it.item }
        if (failed) Toast.makeText(this, "録画が中断されました", Toast.LENGTH_LONG).show()
        val remaining = sessions.values.firstOrNull()
        if (remaining == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            startForeground(remaining.number, remaining.notification)
            notifications.cancel(session.number)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        sessions.values.forEach {
            it.stop()
            notifications.cancel(it.number)
        }
        sessions.clear()
        handler.removeCallbacksAndMessages(null)
        active.value = emptyList()
        super.onDestroy()
    }
}

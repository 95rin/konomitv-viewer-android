package jp.qko.konomitvviewer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
internal data class IptvRecording(
    val channelId: String, val channel: String, val stream: String,
    val title: String, val start: Long, val end: Long,
    val id: String = UUID.randomUUID().toString(),
) {
    fun launch(context: Context): Boolean = runCatching {
        context.startForegroundService(Intent(context, IptvRecordingService::class.java)
            .putExtra("recording", Json.encodeToString(this)))
    }.onFailure {
        Toast.makeText(context, "録画を開始できませんでした", Toast.LENGTH_LONG).show()
    }.isSuccess

    fun alarm(context: Context): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, IptvAlarmReceiver::class.java).setAction(id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun schedule(context: Context): Boolean {
        val manager = context.getSystemService(AlarmManager::class.java)
        val operation = alarm(context)
        if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, start, operation)
                return true
            } catch (_: SecurityException) {
                // Access may have been revoked since the check.
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, start, operation)
        return false
    }
}

internal class IptvReservations(private val context: Context) {
    private val store = context.getSharedPreferences("iptv_reservations", Context.MODE_PRIVATE)

    fun list(): List<IptvRecording> {
        val now = System.currentTimeMillis()
        return store.all.mapNotNull { (id, value) ->
            val item = runCatching { Json.decodeFromString<IptvRecording>(value as String) }.getOrNull()
            if (item == null || item.end <= now) {
                remove(id)
                null
            } else item
        }.sortedBy { it.start }
    }

    fun reserve(item: IptvRecording) {
        store.edit().putString(item.id, Json.encodeToString(item)).apply()
        val message = try {
            if (item.schedule(context)) "録画を予約しました" else "予約しました。正確なアラームが許可されていないため開始が遅れる場合があります"
        } catch (_: RuntimeException) {
            store.edit().remove(item.id).apply()
            "予約できませんでした"
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun cancel(item: IptvRecording) {
        store.edit().remove(item.id).apply()
        context.getSystemService(AlarmManager::class.java).cancel(item.alarm(context))
    }

    fun remove(id: String) = store.edit().remove(id).apply()
}

class IptvAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reservations = IptvReservations(context)
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
            reservations.list().forEach { runCatching { it.schedule(context) } }
        } else {
            val item = reservations.list().firstOrNull { it.id == action } ?: return
            if (item.launch(context)) reservations.remove(item.id)
        }
    }
}

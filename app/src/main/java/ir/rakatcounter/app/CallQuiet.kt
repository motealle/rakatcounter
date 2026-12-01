package ir.rakatcounter.app

import android.app.AlarmManager
import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.service.notification.Condition
import android.service.notification.ZenPolicy

internal class CallQuiet(private val context: Context) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val alarm = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences("prayer-call-quiet", Context.MODE_PRIVATE)
    private val conditionId = Uri.parse("condition://${context.packageName}/prayer-call-quiet")
    val granted get() = notifications.isNotificationPolicyAccessGranted
    private val recovery get() = PendingIntent.getBroadcast(context, 71,
        Intent(context, CallQuietRecovery::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun begin(): Boolean {
        if (!granted) return false
        restore()
        if (prefs.contains("mode") || prefs.contains("rule")) return false
        val until = SystemClock.elapsedRealtime() + 46 * 60_000L
        return runCatching {
            alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, until, recovery)
            if (Build.VERSION.SDK_INT >= 29) {
                val policy = ZenPolicy.Builder().allowAllSounds()
                    .allowCalls(ZenPolicy.PEOPLE_TYPE_NONE).allowRepeatCallers(false).build()
                val rule = AutomaticZenRule("تماس بی‌صدا هنگام نماز", null,
                    ComponentName(context, MainActivity::class.java), conditionId, policy,
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY, true)
                val id = notifications.addAutomaticZenRule(rule)
                if (!prefs.edit().putString("rule", id).commit()) {
                    notifications.removeAutomaticZenRule(id)
                    error("Unable to record rule")
                }
                notifications.setAutomaticZenRuleState(id, Condition(conditionId, "جلسهٔ فعال", Condition.STATE_TRUE))
            } else {
                check(prefs.edit().putInt("mode", audio.ringerMode).commit())
                audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                check(audio.ringerMode == AudioManager.RINGER_MODE_SILENT)
            }
            true
        }.getOrElse { restore(); false }
    }

    fun restore() {
        val id = prefs.getString("rule", null)
        val prior = prefs.getInt("mode", -1)
        if ((id != null || prior != -1) && !granted) return
        val restored = runCatching {
            if (id != null) notifications.removeAutomaticZenRule(id)
            if (prior != -1 && audio.ringerMode == AudioManager.RINGER_MODE_SILENT) audio.ringerMode = prior
        }.isSuccess
        if (restored) {
            prefs.edit().remove("rule").remove("mode").apply()
            alarm.cancel(recovery)
        }
    }
}

class CallQuietRecovery : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CallQuiet(context).restore()
    }
}

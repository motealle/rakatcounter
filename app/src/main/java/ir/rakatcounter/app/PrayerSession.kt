package ir.rakatcounter.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZonedDateTime
import kotlin.math.sqrt

internal enum class SessionMode(val label: String) {
    Silent("شمارش بی‌صدا"), Shadow("آزمون خاموش مکبّر"), Bluetooth("مکبّر بلوتوث")
}

internal data class SessionRequest(
    val prayer: String, val target: Int, val pocket: String, val calibration: Map<Pose, Motion>,
    val mode: SessionMode, val device: Int?, val listen: Boolean
)

internal data class SessionView(
    val active: Boolean = false, val prayer: String = "", val completed: Int = 0,
    val position: String = "", val expected: String = "", val output: String = "",
    val mode: SessionMode = SessionMode.Silent, val microphone: Boolean = false,
    val history: List<String> = emptyList()
)

class PrayerSession : Service(), SensorEventListener {
    companion object {
        const val STOP = "ir.rakatcounter.app.STOP"
        const val MUTE = "ir.rakatcounter.app.MUTE"
        private const val channel = "prayer-session"
        private const val notificationId = 71
        private val state = MutableStateFlow(SessionView())
        internal val view = state.asStateFlow()
        internal var pending: SessionRequest? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private lateinit var sensors: SensorManager
    private lateinit var audio: AudioManager
    private var request: SessionRequest? = null
    private var engine: PrayerEngine? = null
    private var current: Motion? = null
    private var angularSpeed = 0f
    private var gyroAvailable = false
    private var proximity: Boolean? = null
    private var lowLight: Boolean? = null
    private var pocketSince = 0L
    private var lastMotion = 0L
    private var lastPhrase = 0L
    private var mutedUntil = 0L
    private var output: RoutedCueOutput? = null
    private var listener: CueListener? = null
    private var phase = 0
    private var shadowCues = 0
    private var melody: MelodyPlayer? = null
    private var acceptedMoves = 0
    private var voiceHits = 0
    private var startedAt = 0L
    private var lastCue = 0L
    private var clips = emptyMap<Cue, ShortArray>()
    private val watchdog = object : Runnable {
        override fun run() {
            val session = request ?: return
            val now = SystemClock.elapsedRealtime()
            if (now - lastMotion > 6000L) {
                finish(false, "جریان دادهٔ حسگر قطع شد.")
                return
            }
            if (output != null && audio.bluetoothOutputs().none { it.id == session.device }) {
                mute("بلوتوث قطع شد. شمارش بی‌صدا ادامه دارد.")
            }
            if (lock?.isHeld != true) {
                finish(false, "زمان جلسه به پایان رسید.")
                return
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensors = getSystemService(SensorManager::class.java)
        audio = getSystemService(AudioManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "جلسهٔ رکعت‌شمار", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> { finish(false, "جلسه پایان یافت"); return START_NOT_STICKY }
            MUTE -> { mute("صدای مکبّر قطع شد."); return START_NOT_STICKY }
        }
        if (request != null) return START_NOT_STICKY
        val session = pending
        pending = null
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val useMic = session.listen && checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        request = session
        startedAt = SystemClock.elapsedRealtime()
        if (session.mode == SessionMode.Silent && session.prayer != "نافله" &&
            getSharedPreferences("prayer", MODE_PRIVATE).getBoolean("melody-enabled", true)) {
            melody = MelodyPlayer(this)
        }
        state.value = SessionView(active = true, prayer = session.prayer, position = "جلسه آماده است",
            expected = Pose.Standing.title, mode = session.mode, microphone = useMic,
            output = if (session.mode == SessionMode.Bluetooth) "بلوتوث مسلح" else session.mode.label)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    if (useMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
                startForeground(notificationId, notification(), type)
            } else if (Build.VERSION.SDK_INT >= 30 && useMic) {
                startForeground(notificationId, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(notificationId, notification(), 0)
            } else startForeground(notificationId, notification())
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ir.rakatcounter.app:prayer").also {
                    it.setReferenceCounted(false)
                    it.acquire(45 * 60 * 1000L)
                }
            val motion = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (motion == null || !sensors.registerListener(this, motion, SensorManager.SENSOR_DELAY_GAME)) {
                finish(false, "حسگر حرکت فعال نشد.")
                return START_NOT_STICKY
            }
            val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            gyroAvailable = gyro != null && sensors.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
            listOf(Sensor.TYPE_PROXIMITY, Sensor.TYPE_LIGHT).forEach { type ->
                sensors.getDefaultSensor(type)?.let {
                    sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                }
            }
            engine = PrayerEngine(session.calibration, session.target)
            lastMotion = SystemClock.elapsedRealtime()
            val storage = CueClips(this)
            if (session.mode == SessionMode.Bluetooth && useMic && gyroAvailable && session.device != null) {
                clips = Cue.entries.mapNotNull { cue -> storage.input(cue)?.let { cue to it } }.toMap()
                if (clips.size == Cue.entries.size) output = RoutedCueOutput(audio, session.device)
            }
            if (session.mode == SessionMode.Bluetooth && output == null) mute("پخش برقرار نشد. شمارش بی‌صداست.")
            if (useMic) listener = CueListener(storage) { heard ->
                handler.post {
                    val now = SystemClock.elapsedRealtime()
                    if (request != null && now >= mutedUntil && heard != null) {
                        voiceHits++
                        lastPhrase = now
                        log("قرینهٔ صوتی · ${heard.label}")
                    }
                }
            }.also { it.start() }
            handler.post(watchdog)
        } catch (_: RuntimeException) {
            finish(false, "جلسه آغاز نشد. مجوزها و دسترسی حسگر را بررسی کنید.")
        }
        return START_NOT_STICKY
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val a = event.values
        val now = SystemClock.elapsedRealtime()
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> angularSpeed = sqrt(a[0]*a[0] + a[1]*a[1] + a[2]*a[2])
            Sensor.TYPE_PROXIMITY -> proximity = a[0] < event.sensor.maximumRange
            Sensor.TYPE_LIGHT -> lowLight = a[0] < 12
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                lastMotion = now
                val inPocket = proximity == true || lowLight == true
                pocketSince = if (!inPocket) 0 else if (pocketSince == 0L) now else pocketSince
                val v = Motion(a[0], a[1], a[2])
                val last = current
                val filtered = if (last != null && event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    Motion(last.x*.88f + v.x*.12f, last.y*.88f + v.y*.12f, last.z*.88f + v.z*.12f)
                } else v
                current = filtered
                val tracker = engine ?: return
                tracker.accept(filtered, angularSpeed, now)?.let { pose ->
                    accepted(pose, tracker, now)
                }
            }
        }
    }

    private fun accepted(pose: Pose, tracker: PrayerEngine, now: Long) {
        val session = request ?: return
        val name = when (phase) {
            2 -> "برخاستن از رکوع"
            3 -> "سجدهٔ اول"
            5 -> "سجدهٔ دوم"
            else -> pose.title
        }
        state.value = state.value.copy(completed = tracker.completed, position = name,
            expected = if (tracker.finished) "" else tracker.next.title)
        log(name)
        acceptedMoves++
        val tone = when (phase) {
            0 -> Melody.Begin.takeIf { acceptedMoves == 1 }
            1 -> Melody.Bow
            2 -> Melody.Rise
            3 -> Melody.Sajda
            4 -> Melody.Sit
            else -> if (tracker.finished) Melody.Done else Melody.Count
        }
        tone?.let { melody?.play(it) }
        val cue = when (phase) {
            0 -> null
            5 -> Cue.Takbir.takeUnless { tracker.finished }
            2 -> Cue.Rise
            else -> Cue.Takbir
        }
        phase = (phase + 1) % 6
        if (cue != null && session.prayer != "نافله") consider(cue, session.mode, now)
        if (tracker.finished) finish(true, "جلسه کامل شد")
        else notifyStatus()
    }

    private fun consider(cue: Cue, mode: SessionMode, now: Long) {
        if (mode == SessionMode.Silent) return
        val confirmed = gyroAvailable && pocketSince != 0L && now - pocketSince >= 1200L &&
            lastPhrase != 0L && now - lastPhrase in 0..1800 && now - lastCue >= 1200L
        if (mode == SessionMode.Shadow) {
            if (confirmed) {
                shadowCues++
                lastCue = now
                lastPhrase = 0
            }
            log(if (confirmed) "آزمون · ${cue.label}" else "آزمون · پخش رد شد، قرینه ناکافی")
            return
        }
        if (!confirmed) {
            log("مکبّر · سکوت، قرینه ناکافی")
            return
        }
        val player = output ?: return
        val clip = clips[cue] ?: return
        lastCue = now
        lastPhrase = 0
        mutedUntil = now + clip.size * 1000L / rate + 1000L
        log("مکبّر · ${cue.label}")
        player.play(clip) { success ->
            if (!success) handler.post {
                if (output === player) mute("مسیر صوتی تأیید نشد. مکبّر خاموش شد.")
            }
        }
    }

    private fun notification(): Notification {
        fun serviceAction(action: String, code: Int) = PendingIntent.getService(this, code,
            Intent(this, PrayerSession::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val snapshot = state.value
        return Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_app)
            .setContentTitle("رکعت‌شمار · ${snapshot.prayer}")
            .setContentText("رکعت کامل ${snapshot.completed} · ${snapshot.position}")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "قطع صدا", serviceAction(MUTE, 1)).build())
            .addAction(Notification.Action.Builder(null, "پایان جلسه", serviceAction(STOP, 2)).build())
            .build()
    }

    private fun notifyStatus() {
        getSystemService(NotificationManager::class.java).notify(notificationId, notification())
    }

    private fun log(event: String) {
        state.value = state.value.copy(history = (listOf(event) + state.value.history).take(80))
    }

    private fun mute(message: String) {
        output?.mute()
        output = null
        melody?.stop()
        melody = null
        state.value = state.value.copy(output = message)
        log(message)
        if (request != null) notifyStatus()
    }

    private fun finish(completed: Boolean, message: String) {
        val session = request
        if (session != null) {
            val prefs = getSharedPreferences("prayer", MODE_PRIVATE)
            if (prefs.getBoolean("feedback-auto", false)) runCatching {
                FeedbackOutbox.auto(this, completed, session.target, state.value.completed, acceptedMoves,
                    voiceHits, (SystemClock.elapsedRealtime() - startedAt) / 1000)
            }
            val edit = prefs.edit()
            if (completed && session.prayer != "نافله") {
                val key = "done-${ZonedDateTime.now(iranZone).toLocalDate()}"
                val done = prefs.getStringSet(key, emptySet()).orEmpty()
                edit.putStringSet(key, done + session.prayer)
            }
            if (completed && session.mode == SessionMode.Shadow && shadowCues >= 2) {
                edit.putLong("shadow-${session.pocket}", System.currentTimeMillis())
            }
            edit.putString("last-report", (listOf("${session.prayer} · ${state.value.completed} رکعت", message) +
                state.value.history.asReversed()).joinToString("\n")).apply()
        }
        shutdown(stopMelody = !completed)
        state.value = state.value.copy(active = false, position = message, expected = "", microphone = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun shutdown(stopMelody: Boolean = true) {
        if (stopMelody) melody?.stop()
        melody = null
        request = null
        engine = null
        sensors.unregisterListener(this)
        handler.removeCallbacksAndMessages(null)
        listener?.stop()
        listener = null
        output?.mute()
        output = null
        if (lock?.isHeld == true) lock?.release()
        lock = null
    }

    override fun onDestroy() {
        if (request != null) {
            state.value = state.value.copy(active = false, position = "جلسه متوقف شد", microphone = false)
        }
        shutdown()
        super.onDestroy()
    }
}

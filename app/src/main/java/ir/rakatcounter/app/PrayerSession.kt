package ir.rakatcounter.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.GeomagneticField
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
import android.os.Vibrator
import android.os.VibratorManager
import android.os.VibrationEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZonedDateTime
import kotlin.math.sqrt

internal enum class SessionMode(val label: String) {
    Silent("شمارش با نشانه‌های معمول"), Speaker("پخش اذکار از بلندگوی گوشی"), Shadow("آزمون خاموش مکبّر"), Bluetooth("مکبّر بلوتوث")
}

internal data class SessionRequest(
    val prayer: String, val target: Int, val pocket: String, val floor: Boolean,
    val mode: SessionMode, val device: Int?, val listen: Boolean,
    val autoPlacement: Boolean = false, val city: PrayerCity? = null, val silenceCalls: Boolean = false,
    val zone: java.time.ZoneId = iranZone, val pace: PaceSetting = PaceSetting(),
    val wrist: Boolean = false, val camera: Boolean = false, val preview: Boolean = false,
    val lockExposure: Boolean = false
)

internal data class SessionLogLine(val elapsed: Long, val text: String, val kind: String) {
    fun formatted(): String {
        val total = elapsed / 1000
        return String.format(java.util.Locale.ROOT, "%02d:%02d.%01d  %s",
            total / 60, total % 60, elapsed / 100 % 10, text)
    }
}

internal data class SpokenNotice(val word: PrayerWord, val receivedAt: Long)

internal data class SessionView(
    val active: Boolean = false, val prayer: String = "", val completed: Int = 0,
    val position: String = "", val expected: String = "", val output: String = "",
    val mode: SessionMode = SessionMode.Silent, val microphone: Boolean = false,
    val history: List<String> = emptyList(), val trace: LabRun? = null,
    val stage: Int = -1, val revision: Int = 0, val canUndo: Boolean = false,
    val canRedo: Boolean = false, val diagnostic: String = "",
    val clock: PrayerClock? = null, val recitation: FirstInterval? = null,
    val extension: String? = null, val transitionEvidence: String? = null, val speed: Int = 100,
    val cameraHint: String = "", val cameraPreview: Bitmap? = null, val framed: Boolean = false,
    val visualPriority: Boolean = false, val canConfirmSitting: Boolean = false,
    val takbirAt: Long = 0, val spokenNotice: SpokenNotice? = null,
    val timeline: List<Pair<Long, Int>> = emptyList(), val feedbackId: String? = null, val placementHint: String = "", val callsQuiet: Boolean = false, val lines: List<SessionLogLine> = emptyList()
)

class PrayerSession : Service(), SensorEventListener {
    companion object {
        const val STOP = "ir.rakatcounter.app.STOP"
        const val PREVIOUS = "ir.rakatcounter.app.PREVIOUS"
        const val NEXT = "ir.rakatcounter.app.NEXT"
        const val PACE = "ir.rakatcounter.app.PACE"
        const val PACE_PERCENT = "pace-percent"
        const val PACE_AUTO = "pace-auto"
        const val MUTE = "ir.rakatcounter.app.MUTE"
        private const val channel = "prayer-session"
        private const val notificationId = 71
        private const val closingDuration = 25_000L
        private val state = MutableStateFlow(SessionView())
        internal val view = state.asStateFlow()
        internal var pending: SessionRequest? = null
        internal fun clearDisplayedLog() {
            state.value = state.value.copy(history = emptyList(), lines = emptyList())
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private lateinit var sensors: SensorManager
    private lateinit var audio: AudioManager
    private var request: SessionRequest? = null
    private var paceSetting = PaceSetting()
    private var floor = false
    private var hasMotionSensor = false
    private var canUseCamera = false
    private var cameraProbe: PixelCamera? = null
    private var vision: VisualCue? = null
    @Volatile private var cameraZ = 0f
    @Volatile private var cameraStill = false
    @Volatile private var guidedCamera = false
    private var qibla: Double? = null
    private var heading: Double? = null
    private var declination = 0f
    private var callQuiet: CallQuiet? = null
    private val placement = PlacementLogic()
    private val closeSajda = CloseSajda()
    private var heardCloseSajda = false
    private var acousticAt = 0L
    private var engine: Fusion? = null
    private var current: Motion? = null
    private var angularSpeed = 0f
    private var gyroAt = 0L
    private var gyroNoise = .035f
    private val stableNear = StableReading(180)
    private val stableLight = StableReading(250)
    private var headingAt = 0L
    private var gyroAvailable = false
    private var proximity: Boolean? = null
    private var lowLight: Boolean? = null
    private var pocketSince = 0L
    private var lastMotion = 0L
    private var lastPhrase = 0L
    @Volatile private var mutedUntil = 0L
    private var output: RoutedCueOutput? = null
    private var wordsEnabled = false
    private data class Heard(val start: Long, val end: Long, val word: PrayerWord, val source: String)
    private val recentWords = ArrayDeque<Heard>()
    private var lastPulse: Pair<Long, Acoustic>? = null
    private var qunutActive = false
    private var closingClock: PrayerClock? = null
    private var waitingFor: String? = null
    private val finishGrace = Runnable { if (engine?.finished == true) finish(true, "جلسه کامل شد") }
    private var shadowCues = 0
    private var melody: MelodyPlayer? = null
    private var localTakbir: ShortArray? = null
    private var takbirOnTiming = true
    private var acceptedMoves = 0
    private var voiceHits = 0
    private var startedAt = 0L
    private var lastCue = 0L
    private var clips = emptyMap<Cue, ShortArray>()
    private var microphone: AcousticEvidence? = null
    private var lastFrame = 0L
    private var lastDiagnostic = ""
    private var lastDiagnosticAt = 0L
    private var a = Acoustic(0f, 0f, 0f, 0f)
    private var accelMotion = 0f
    private var latestAccelAt = 0L
    private var haptic = false
    private var traceId = ""
    private var replay: CameraReplay? = null
    private var learningRecording: PrayerRecording? = null
    @Volatile private var closeVoice: Pair<Long, Float>? = null
    private val cameraMoments = mutableListOf<LearningMoment>()

    private fun freshCloseVoice(): Float? = closeVoice?.takeIf {
        SystemClock.elapsedRealtime() - it.first in 0..350
    }?.second
    private val frames = mutableListOf<Evidence>()
    private val guesses = mutableListOf<Guess>()
    private var lastPoseCue: VisualCue? = null
    private var loggedTashahhud = -1L
    private val visualPhases = mutableListOf<Guess>()

    private fun trace(floor: Boolean, live: Boolean) = LabRun(traceId, floor,
        if (live) frames.takeLast(360) else frames.toList(), (guesses + visualPhases).sortedBy { it.elapsed }, target = request?.target ?: 4)

    private var tickFaults = 0
    private val belief = PostureBelief { paceSetting.percent }
    private var telemetry = SessionTelemetry()
    private var fusedStage = -1
    private val rhythm = AudioRhythm()
    private var beeper: MelodyPlayer? = null
    private val timeline = ArrayList<Pair<Long, Int>>()

    private val tick = object : Runnable {
        override fun run() {
            try {
                step()
            } catch (error: RuntimeException) {
                // یک خطای پیش‌بینی‌نشده در تحلیل نباید جلسه و برنامه را بیندازد؛ حلقه ادامه می‌یابد.
                tickFaults++
                if (tickFaults == 1 || tickFaults % 50 == 0)
                    log("خطای داخلی تحلیل · ${error.javaClass.simpleName}", "warn")
                if (tickFaults >= 400) { finish(false, "خطای داخلی تکرارشونده؛ جلسه بسته شد."); return }
                if (request != null) handler.postDelayed(this, 65)
            }
        }

        private fun step() {
            val session = request ?: return
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - startedAt
            replay?.flush(elapsed)
            val vector = current
            val tilt = vector?.angle(Motion(0f, 0f, 9.81f)) ?: 0f
            val motion = maxOf(if (now - gyroAt < 280) angularSpeed else 0f,
                if (now - latestAccelAt < 280) accelMotion else 0f)
            proximity = stableNear.read(now)
            lowLight = stableLight.read(now)
            pocketSince = if (proximity != true && lowLight != true) 0 else if (pocketSince == 0L) now else pocketSince
            val detected = placement.observe(elapsed, vector, motion, state.value.speed, canUseCamera)
            if (engine == null) {
                if (detected != null) configureEngine(session, detected)
                if (engine == null) {
                    handler.postDelayed(this, 65)
                    return
                }
            }
            val tracker = engine ?: return
            cameraZ = vector?.z ?: 0f
            // لرزش کف هنگام سجده نباید تصویر را قطع کند؛ رو به بالا بودن و نبود دست‌به‌گوشی کافی است.
            val faceUp = vector != null && tilt <= 48f && motion < .45f
            val monitoringAngle = placement.flatAndStill || faceUp
            cameraStill = floor && monitoringAngle && now - lastMotion < 1200
            val aligned = heading?.takeIf { now - headingAt < 2500 }?.let { direction ->
                qibla?.let { target -> QiblaGeometry.offset(direction, target) < 23 }
            } == true
            if (closeSajda.observe(elapsed, floor && tracker.expectsSajdaEnd && now >= mutedUntil &&
                now - acousticAt in 0..240, aligned, placement.flatAndStill, a.level, a.noise, a.voice)) {
                heardCloseSajda = true
                tracker.nearSajdaEnd(elapsed)
            }
            val placementHint = when {
                floor && heardCloseSajda -> "قرارگیری کنار مهر محتمل است"
                floor && aligned -> "روی سطح ثابت · هم‌جهت قبله"
                floor -> "روی سطح ثابت"
                else -> "حالت همراه بدن"
            }
            val sample = Evidence(elapsed, motion, tilt, a.level, a.voice, a.noise, proximity, lowLight,
                vision?.takeIf { cameraStill && elapsed - it.at in 0..500 })
            logVisualDwell(sample.visual, elapsed)
            val fused = belief.step(elapsed, motion, sample.visual)
            telemetry.vision(elapsed, sample.visual)
            if (fused.confidence >= .72f && fused.margin >= .35f && fused.sinceMs >= 500 && fused.stage != fusedStage) {
                val firstStand = fusedStage < 0 && fused.stage == 0
                fusedStage = fused.stage
                telemetry.fused(elapsed, fused, tracker.phase)
                timeline.add(now - fused.sinceMs to fused.stage)
                if (timeline.size > 120) timeline.removeAt(0)
                state.value = state.value.copy(timeline = timeline.toList())
                if (!firstStand && now >= mutedUntil) beeper?.let {
                    // بوق خودش از میکروفن شنیده نشود.
                    mutedUntil = now + 520
                    it.play(beepFor(fused.stage))
                    log("بوق موضع · ${fused.name}", "info")
                }
                log("ترکیب شواهد · ${fused.name} · ${(fused.confidence * 100).toInt()}٪ (${fused.sources})" +
                    if (fused.stage != tracker.phase) " · موتور شمارش: ${stages[tracker.phase]}" else "", "phase")
            }
            val old = state.value
            val reading = tracker.measuredPartAt(elapsed)
            val clock = tracker.clock(elapsed)?.absolute(startedAt) ?: closingClock
            val extension = tracker.extensionEvidence(elapsed)
            if (clock != old.clock || reading != old.recitation || placementHint != old.placementHint ||
                extension != old.extension) {
                state.value = old.copy(clock = clock, recitation = reading, placementHint = placementHint, extension = extension)
            }
            if (extension != old.extension) {
                if (extension != null) log("شاهد تمدید · $extension", "voice")
                notifyStatus()
            }
            val waiting = clock?.takeIf { it.deadline != null && now >= it.normalEnd }?.title
            if (waiting != waitingFor) {
                waitingFor = waiting
                if (waiting != null) log(if (tracker.visualPriority) "$waiting · زمان معمول تمام شد؛ بررسی قرائن تا سقف انتظار"
                    else "$waiting · زمان معمول تمام شد؛ انتظار قرینه", "phase")
            }
            if (reading != old.recitation) {
                if (reading != null) {
                    val source = if (tracker.recitationConfirmed(reading)) "قرینهٔ صوتی" else "زمان‌بندی"
                    log("${reading.title} · $source", "phase")
                }
                notifyStatus()
            }
            val qunut = tracker.isQunutActive(elapsed)
            if (qunut && !qunutActive) {
                sample.visual?.takeIf { tracker.visualPriority && it.sees(CameraPose.Qunut) }?.let {
                    addReviewEvent(7, "قنوت", elapsed, it)
                }
                log("قنوت · منتظر تکبیر پایان قنوت یا ذکر رکوع",
                    if (sample.visual?.pose == CameraPose.Qunut) "visual" else "phase")
                notifyStatus()
            }
            qunutActive = qunut
            if (elapsed - lastFrame >= 180) {
                lastFrame = elapsed
                frames.add(sample)
                if (frames.size % 3 == 0) state.value = state.value.copy(trace = trace(floor, true), diagnostic = tracker.diagnostic)
            }
            tracker.endFinalSajda(elapsed, sample.visual)?.let { reason ->
                enterClosing(tracker, now, reason, sample.visual?.takeIf { reason.contains("تصویر") })
            }
            val guess = tracker.update(sample, vector) ?: tracker.timedFallback(elapsed)
            val middle = tracker.middleTashahhudSince
            if (middle >= 0 && middle != loggedTashahhud) {
                loggedTashahhud = middle
                addReviewEvent(8, "تشهد رکعت دوم", elapsed, sample.visual)
                log("تصویر · نشستن برای تشهد رکعت دوم", "visual")
                state.value = state.value.copy(position = "تشهد رکعت دوم")
            }
            if (guess != null) {
                lastDiagnostic = ""
                accepted(guess, tracker, now)
            } else if (tracker.diagnostic.isNotBlank() && tracker.diagnostic != lastDiagnostic &&
                elapsed - lastDiagnosticAt >= 2200) {
                lastDiagnostic = tracker.diagnostic
                lastDiagnosticAt = elapsed
                log("${tracker.expected} · ${tracker.diagnostic}", "warn")
            }
            if (request != null) handler.postDelayed(this, 65)
        }
    }
    private val watchdog = object : Runnable {
        override fun run() {
            val session = request ?: return
            val now = SystemClock.elapsedRealtime()
            if (!floor && hasMotionSensor && now - lastMotion > 6000L) {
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
            STOP -> { finish(engine?.finished == true, "جلسه پایان یافت"); return START_NOT_STICKY }
            PACE -> {
                if (request != null) changePace(PaceSetting(intent.getIntExtra(PACE_PERCENT, 100),
                    intent.getBooleanExtra(PACE_AUTO, true)))
                else stopSelf()
                return START_NOT_STICKY
            }
            PREVIOUS, NEXT -> { correct(intent.action == NEXT); return START_NOT_STICKY }
            MUTE -> { mute("صدای مکبّر قطع شد."); return START_NOT_STICKY }
        }
        if (request != null) return START_NOT_STICKY
        val session = pending
        pending = null
        if (session == null) {
            // اندروید پس از startForegroundService انتظار startForeground دارد؛ بدون آن برنامه می‌افتد.
            runCatching {
                val idle = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_app)
                    .setContentTitle("رکعت‌شمار").build()
                if (Build.VERSION.SDK_INT >= 34)
                    startForeground(notificationId, idle, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                else startForeground(notificationId, idle)
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
            stopSelf()
            return START_NOT_STICKY
        }
        canUseCamera = session.camera && !session.wrist && hasPrayerCamera() &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val useMic = session.listen && checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        request = session
        tickFaults = 0
        paceSetting = session.pace.bounded()
        floor = session.floor
        session.city?.let { city ->
            qibla = QiblaGeometry.bearing(city.latitude, city.longitude)
            declination = GeomagneticField(city.latitude.toFloat(), city.longitude.toFloat(), 0f,
                System.currentTimeMillis()).declination
        }
        startedAt = SystemClock.elapsedRealtime()
        belief.reset()
        telemetry = SessionTelemetry()
        rhythm.reset()
        timeline.clear()
        fusedStage = -1
        beeper = if (session.prayer != "نافله" && session.mode != SessionMode.Shadow &&
            getSharedPreferences("prayer", MODE_PRIVATE).getBoolean("pose-beep", true)) MelodyPlayer(this) else null
        traceId = System.currentTimeMillis().toString()
        val collect = canUseCamera && !session.wrist && session.mode != SessionMode.Shadow &&
            !LearningReview.pending(this)
        if (collect) learningRecording = PrayerRecording(this, traceId)
        else replay = CameraReplay(cacheDir, traceId)
        recentWords.clear()
        lastPulse = null
        qunutActive = false
        closingClock = null
        waitingFor = null
        wordsEnabled = false
        haptic = getSharedPreferences("prayer", MODE_PRIVATE).getBoolean("haptic-moves", true)
        if (session.prayer != "نافله" && (session.mode == SessionMode.Speaker ||
                session.mode == SessionMode.Silent && getSharedPreferences("prayer", MODE_PRIVATE).getBoolean("melody-enabled", true))) {
            melody = MelodyPlayer(this)
            val prefs = getSharedPreferences("prayer", MODE_PRIVATE)
            takbirOnTiming = prefs.getBoolean("takbir-timed", true)
            if (session.mode == SessionMode.Speaker || prefs.getBoolean("session-takbir", true)) {
                localTakbir = CueClips(this).let { it.sample(PrayerWord.Takbir) ?: it.input(Cue.Takbir) }
                    ?: bundledTakbir(this)
            }
        }
        state.value = SessionView(active = true, prayer = session.prayer, position = "جلسه آماده است",
            expected = stages[0], mode = session.mode, microphone = useMic,
            clock = openingClock(), speed = paceSetting.percent,
            cameraHint = if (canUseCamera) "قرینهٔ تصویر · منتظر قرارگیری روی سطح ثابت" else "",
            output = if (session.mode == SessionMode.Bluetooth) "بلوتوث مسلح" else session.mode.label,
            placementHint = if (session.autoPlacement) "در حال تشخیص قرارگیری" else "")
        val paceMode = if (paceSetting.automatic) "خودکار" else "دستی"
        log("شروع جلسه · ${session.prayer} · ${session.target} رکعت · سرعت $paceMode ${paceText(paceSetting.percent)}", "start")
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val mic = if (useMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
                val camera = if (canUseCamera) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
                val special = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                startForeground(notificationId, notification(), mic or camera or special)
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(notificationId, notification(), 0)
            } else startForeground(notificationId, notification())
            if (session.silenceCalls) {
                callQuiet = CallQuiet(this)
                val success = callQuiet?.begin() == true
                state.value = state.value.copy(callsQuiet = success)
                if (!success) log("تماس بی‌صدا نشد؛ دسترسی مزاحم نشوید را بررسی کنید.")
            }
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ir.rakatcounter.app:prayer").also {
                    it.setReferenceCounted(false)
                    it.acquire(45 * 60 * 1000L)
                }
            val motion = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val hasMotion = motion != null && sensors.registerListener(this, motion, SensorManager.SENSOR_DELAY_GAME)
            hasMotionSensor = hasMotion
            if (!session.floor && !session.wrist && !hasMotion) {
                finish(false, "حسگر حرکت فعال نشد.")
                return START_NOT_STICKY
            }
            if (motion?.type != Sensor.TYPE_ACCELEROMETER) sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            gyroAvailable = gyro != null && sensors.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
            listOf(Sensor.TYPE_PROXIMITY, Sensor.TYPE_LIGHT).forEach { type ->
                sensors.getDefaultSensor(type)?.let {
                    sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                }
            }
            if (qibla != null) sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            lastMotion = SystemClock.elapsedRealtime()
            val storage = CueClips(this)
            if (session.mode == SessionMode.Bluetooth && useMic && gyroAvailable && session.device != null) {
                clips = Cue.entries.mapNotNull { cue -> storage.input(cue)?.let { cue to it } }.toMap()
                if (Cue.required.all(clips::containsKey)) output = RoutedCueOutput(audio, session.device)
            }
            if (session.mode == SessionMode.Bluetooth && output == null) mute("پخش برقرار نشد. شمارش بی‌صداست.")
            val prefs = getSharedPreferences("prayer", MODE_PRIVATE)
            val strategy = VoiceMode.read(prefs.getString("voice-strategy", null))
            val matcher = if (useMic && strategy.samples) PersonalSpeech(storage).takeIf { it.ready } else null
            wordsEnabled = matcher != null
            if (useMic) {
                log("شیوهٔ تشخیص صدا · ${strategy.title}", "start")
                if (strategy.samples && matcher == null) log("برای تطبیق صدا، نمونهٔ تکبیر یا ذکر ضبط کنید", "warn")
            }
            if (!session.autoPlacement) configureEngine(session, session.floor)
            val segment = matcher?.let { pattern ->
                { utterance: Utterance ->
                    if (utterance.started >= mutedUntil) pattern.match(utterance)?.let { matched ->
                        handler.post {
                            if (request === session && utterance.started >= mutedUntil)
                                hear(utterance.started, utterance.ended, matched, "تطبیق نمونهٔ صوتی")
                        }
                    }
                    Unit
                }
            }
            val recording = learningRecording
            if (useMic) microphone = AcousticEvidence(segment, captureAllowed = { it >= mutedUntil },
                record = recording?.let { { pcm, at -> it.sound(pcm, at - startedAt) } }) { acoustic ->
                handler.post {
                    if (request !== session) return@post
                    a = acoustic
                    val now = SystemClock.elapsedRealtime()
                    closeVoice = FloorImage.nearVoice(acoustic)?.let { now to it }
                    acousticAt = now
                    if (now >= mutedUntil) when (rhythm.observe(now - startedAt, acoustic.level, acoustic.noise)) {
                        RhythmEvent.Tasbih -> { belief.tasbih(now - startedAt); telemetry.sound(now - startedAt, 1); log("الگوی ذکر سه‌گانه شنیده شد", "voice") }
                        RhythmEvent.Impact -> { belief.impact(now - startedAt); telemetry.sound(now - startedAt, 0) }
                        null -> Unit
                    }
                    if (acoustic.peak > 0f && now >= mutedUntil) {
                        voiceHits++
                        lastPhrase = now
                        if (engine == null) lastPulse = (now - startedAt) to acoustic
                        else engine?.voice(now - startedAt, acoustic.peak, acoustic.timbre)
                    }
                }
            }.also { it.start() }
            handler.post(tick)
            handler.post(watchdog)
        } catch (_: RuntimeException) {
            finish(false, "جلسه آغاز نشد. مجوزها و دسترسی حسگر را بررسی کنید.")
        }
        return START_NOT_STICKY
    }

    private fun hear(start: Long, end: Long, word: PrayerWord, source: String) {
        if (end < startedAt) return
        val heard = Heard((start - startedAt).coerceAtLeast(0L), end - startedAt, word, source)
        val duplicate = recentWords.any {
            it.word == word && (kotlin.math.abs(it.end - heard.end) < 260 ||
                it.source != source && word != PrayerWord.Tasbih && it.start <= heard.end && heard.start <= it.end)
        }
        if (duplicate) return
        recentWords.addLast(heard)
        if (recentWords.size > 24) recentWords.removeFirst()
        val receivedAt = SystemClock.elapsedRealtime()
        val previous = state.value
        state.value = if (word == PrayerWord.Takbir) previous.copy(takbirAt = receivedAt)
            else previous.copy(spokenNotice = SpokenNotice(word, receivedAt))
        val delayed = (receivedAt - startedAt - heard.end).coerceAtLeast(0L)
        log("صدا · ${word.title} · $source · ثبت صدا در ${SessionLogLine(heard.end, "", "").formatted().trim()}",
            "voice")
        val closing = closingClock
        if (word == PrayerWord.Salam && closing != null && end - closing.start >= 3000 && delayed < 4500) {
            finish(true, "پایان نماز · الگوی سلام")
            return
        }
        belief.word(heard.end, word)
        engine?.speech(heard.start, heard.end, word, source)
    }

    private fun openingClock() = PrayerClock("شروع نماز", startedAt,
        startedAt + 4200L.atPace(paceSetting.percent), startedAt + 7000L.atPace(paceSetting.percent),
        listOf("حمد", "سوره"))

    private fun changePace(value: PaceSetting) {
        paceSetting = value.bounded()
        val tracker = engine
        tracker?.setPace(paceSetting)
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        closingClock?.let { clock ->
            val now = elapsed + startedAt
            val end = clock.start + closingDuration.atPace(paceSetting.percent)
            closingClock = clock.copy(normalEnd = end)
            handler.removeCallbacks(finishGrace)
            handler.postDelayed(finishGrace, (end - now).coerceAtLeast(0))
        }
        state.value = state.value.copy(speed = paceSetting.percent, clock =
            if (tracker == null) openingClock() else tracker.clock(elapsed)?.absolute(startedAt) ?: closingClock)
        val mode = if (paceSetting.automatic) "خودکار" else "دستی"
        log("سرعت $mode · ${paceText(paceSetting.percent)}", "phase")
        notifyStatus()
    }

    private fun configureEngine(session: SessionRequest, resolvedFloor: Boolean) {
        floor = resolvedFloor
        val store = LabTrace(this)
        val (movement, voice) = store.weights(floor)
        val prefs = getSharedPreferences("prayer", MODE_PRIVATE)
        val recordedTiming = if (floor) runCatching { PrayerLearning(this).use { it.timing() } }
            .getOrDefault(emptyMap()) else emptyMap()
        val timings = FirstInterval.entries.associateWith { it.load(prefs) }
        val postureTimes = store.postureProfile(floor, timings)
        val tracker = Fusion(floor, session.target, movement, voice, store.profile(floor), timings,
            wordsEnabled, postureTimes, paceSetting, wrist = session.wrist, visualPriority = canUseCamera && floor,
            floorLearnedTiming = recordedTiming.filterKeys { !prefs.contains(it.key) },
            floorLimits = if (floor) FloorPeriod.entries.mapNotNull { period ->
                val minimum = prefs.getLong(period.minKey, 0)
                val maximum = prefs.getLong(period.maxKey, 0)
                if (minimum in 500..60000 && maximum in (minimum + 500)..120000)
                    period to FloorLimits(minimum, maximum) else null
            }.toMap() else emptyMap())
        state.value = state.value.copy(visualPriority = tracker.visualPriority)
        postureTimes.forEach { (posture, ms) ->
            log("زمان‌بندی آموخته‌شده · ${posture.title} · ${ms / 1000.0} ثانیه", "phase")
        }
        engine = tracker
        recentWords.sortedBy { it.end }.forEach { tracker.speech(it.start, it.end, it.word, it.source) }
        lastPulse?.let { (at, acoustic) -> tracker.voice(at, acoustic.peak, acoustic.timbre) }
        lastPulse = null
        log(when {
            session.wrist -> "حالت تشخیص · حسگرهای مچ"
            floor -> "حالت تشخیص · سطح ثابت"
            else -> "حالت تشخیص · همراه بدن"
        }, "start")
        guidedCamera = canUseCamera && floor && PoseSamples(this).guided
        if (canUseCamera && floor) startCamera(session)
        if (!floor) {
            learningRecording?.abandon()
            learningRecording = null
        }
        else if (canUseCamera) state.value = state.value.copy(cameraHint = "قرینهٔ تصویر فقط روی سطح ثابت فعال می‌شود.")
        if (floor && !state.value.microphone) log("روی سطح ثابت · برای ترکیب تصویر و گفتار، میکروفن را مجاز کنید.")
        if (session.wrist && !hasMotionSensor) log("حسگر مچ در دسترس نیست؛ قرینهٔ صوتی و زمان‌بندی فعال می‌ماند.")
    }

    private fun startCamera(session: SessionRequest) {
        if (cameraProbe != null) return
        val learned = runCatching { PrayerLearning(this).use { it.model() } }.getOrNull()
        if (learned?.ready == true) {
            guidedCamera = true
            log("الگوهای آموخته‌شده از نمازهای تأییدشده فعال‌اند", "visual")
        }
        cameraProbe = PixelCamera(this, session.preview, {
            cameraStill && cameraZ > (if (guidedCamera) 3.7f else 6.3f)
        }, { cue, bitmap, luma ->
            handler.post {
                if (request !== session) return@post
                if (!cue.analysed) {
                    vision = null
                    val view = state.value
                    state.value = view.copy(cameraHint = cue.reason, cameraPreview = bitmap ?: view.cameraPreview, framed = false)
                    return@post
                }
                val cueElapsed = cue.copy(at = cue.at - startedAt, changedAt = cue.changedAt - startedAt)
                learningRecording?.let { recording ->
                    val pose = cueElapsed.pose
                    val observedAt = cueElapsed.changedAt
                    val last = cameraMoments.lastOrNull()
                    val newPose = pose != null && cueElapsed.sees(pose) && observedAt >= 0 &&
                        (last == null || last.pose != pose && observedAt - last.at >= 440)
                    if (newPose && cameraMoments.size < 96) {
                        cameraMoments.add(LearningMoment(observedAt, requireNotNull(pose), estimated = true))
                    }
                    if (cueElapsed.at >= 0)
                        recording.image(cueElapsed.at, luma, freshCloseVoice(), cue.motion, newPose)
                }
                replay?.frame(cueElapsed.at, luma)
                engine?.let { replay?.reviewFrame(cueElapsed, it.reviewClock(cueElapsed.at), luma) }
                vision = cueElapsed
                val share = (cue.coverage * 100).toInt()
                val title = when {
                    cue.pose != null && cue.stableFor >= 350 -> "${cue.pose.title} · ${cue.model} · پوشش $share٪"
                    cue.pose != null -> "${cue.pose.title}؟ · در حال سنجش · پوشش $share٪"
                    cue.reason.isNotEmpty() -> "${cue.reason} · پوشش $share٪"
                    !cue.framing -> "قاب نامطمئن · گوشی رو به بدن باشد"
                    else -> "دوربین فعال · پوشش $share٪"
                }
                val view = state.value
                if (view.cameraHint != title || view.framed != cue.framing || bitmap != null) {
                    state.value = view.copy(cameraHint = title, cameraPreview = bitmap, framed = cue.framing)
                }
            }
        }, { label ->
            handler.post {
                if (request === session) {
                    vision = null
                    state.value = state.value.copy(cameraHint = label, cameraPreview = null)
                }
            }
        }, learned, ::freshCloseVoice, { proximity == true }, session.lockExposure).also { it.start() }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val a = event.values
        val now = SystemClock.elapsedRealtime()
        if (a.isEmpty() || a.any { !it.isFinite() }) return
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                if (event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                    (a.size >= 5 && a[4] >= 0 && a[4] > .44f)) {
                    heading = null
                } else {
                    val matrix = FloatArray(9)
                    SensorManager.getRotationMatrixFromVector(matrix, a)
                    val azimuth = SensorManager.getOrientation(matrix, FloatArray(3))[0]
                    val observed = QiblaGeometry.normalize(Math.toDegrees(azimuth.toDouble()) + declination)
                    heading = heading?.let { previous ->
                        QiblaGeometry.normalize(previous + (QiblaGeometry.normalize(observed - previous + 180) - 180) * .28)
                    } ?: observed
                    headingAt = now
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                val speed = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
                if (speed < .18f) gyroNoise = .96f * gyroNoise + .04f * speed
                val corrected = (speed - gyroNoise).coerceIn(0f, 8f)
                angularSpeed = .57f * angularSpeed + .43f * corrected
                gyroAt = now
            }
            Sensor.TYPE_PROXIMITY -> stableNear.offer(a[0] < event.sensor.maximumRange, now)
            Sensor.TYPE_LIGHT -> stableLight.offer(a[0] < if (lowLight == true) 16 else 10, now)
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                lastMotion = now
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    val gravity = sqrt(a[0]*a[0] + a[1]*a[1] + a[2]*a[2])
                    accelMotion = .72f * accelMotion + .28f * ((kotlin.math.abs(gravity - 9.81f) - .18f) / 2f).coerceIn(0f, 3f)
                    latestAccelAt = now
                    if (sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) != null) return
                }
                val v = Motion(a[0], a[1], a[2])
                val last = current
                val alpha = if (event.sensor.type == Sensor.TYPE_GRAVITY) .34f else .16f
                val filtered = if (last != null) {
                    Motion(last.x + alpha * (v.x - last.x), last.y + alpha * (v.y - last.y),
                        last.z + alpha * (v.z - last.z))
                } else v
                current = filtered
            }
        }
    }

    private fun correct(forward: Boolean) {
        val session = request ?: return
        val now = SystemClock.elapsedRealtime()
        if (engine == null && forward) configureEngine(session, placement.flatAndStill)
        val tracker = engine ?: return
        if (forward) {
            if (tracker.manualFinalSajda()) enterClosing(tracker, now, "اصلاح دستی", null)
            else tracker.manual(now - startedAt)?.let { accepted(it, tracker, now) }
        } else {
            tracker.undo(now - startedAt) ?: return
            handler.removeCallbacks(finishGrace)
            closingClock = null
            guesses.removeLastOrNull()?.let { removed ->
                visualPhases.removeAll { it.elapsed >= removed.elapsed }
            }
            acceptedMoves = guesses.size
            val previous = guesses.lastOrNull()
            state.value = state.value.copy(completed = tracker.completed, position = previous?.name ?: "جلسه آماده است",
                expected = tracker.expected, canConfirmSitting = false, trace = trace(floor, true), stage = previous?.stage ?: -1, extension = null, transitionEvidence = "اصلاح دستی", clock = tracker.clock(now - startedAt)?.absolute(startedAt),
                revision = state.value.revision + 1, canUndo = tracker.canUndo, canRedo = tracker.canRedo, speed = tracker.speed)
            log("اصلاح دستی · بازگشت", "manual")
            notifyStatus()
        }
    }

    private fun addReviewEvent(stage: Int, title: String, elapsed: Long, cue: VisualCue?) {
        val guess = Guess(elapsed, stage, title, cue?.confidence ?: 0f, cue?.motion ?: 0f, 0f, 0f,
            false, false, words = if (cue != null) "تصویر · ${cue.pose?.title.orEmpty()}" else "",
            pace = state.value.speed, visualAt = cue?.at)
        visualPhases.add(guess)
        replay?.event(elapsed, elapsed)
        state.value = state.value.copy(trace = trace(floor, true))
    }

    private fun enterClosing(tracker: Fusion, now: Long, reason: String, cue: VisualCue?) {
        val estimated = reason == "گذار زمانی"
        val manual = reason == "اصلاح دستی"
        if (cue != null) addReviewEvent(6, "تشهد و سلام", now - startedAt, cue)
        log("پایان سجدهٔ پایانی · $reason", if (estimated) "warn" else if (manual) "manual" else if (cue != null) "visual" else "detected")
        if (!manual && !(estimated && tracker.visualPriority)) playLocalCue(Melody.Rise, now, estimated, Cue.Sit, cue != null)
        val endingDuration = closingDuration.atPace(tracker.speed)
        closingClock = PrayerClock("تشهد و سلام", now, now + endingDuration)
        state.value = state.value.copy(position = "تشهد و سلام", expected = "پایان نماز", clock = closingClock,
            extension = null, transitionEvidence = reason, canConfirmSitting = false)
        handler.removeCallbacks(finishGrace)
        handler.postDelayed(finishGrace, endingDuration)
        notifyStatus()
    }

    private fun accepted(guess: Guess, tracker: Fusion, now: Long) {
        val session = request ?: return
        val phase = guess.stage
        val inferred = tracker.takeRecoveredSteps()
        if (inferred.isNotEmpty()) {
            guesses.addAll(inferred)
            log("همگام‌سازی · ${inferred.size} گذار بازسازی شد", "warn")
        }
        replay?.event(guess.elapsed, now - startedAt)
        guesses.add(guess)
        val paceUpdated = state.value.speed != tracker.speed
        state.value = state.value.copy(completed = tracker.completed, position = guess.name,
            expected = tracker.expected, trace = trace(floor, true), stage = phase, clock = tracker.clock(now - startedAt)?.absolute(startedAt),
            revision = state.value.revision + 1, canUndo = tracker.canUndo, canRedo = tracker.canRedo, speed = tracker.speed,
            canConfirmSitting = tracker.visualPriority && tracker.finalSajdaActive)
        if (paceUpdated) log("سرعت تشخیصی · ${paceText(tracker.speed)} · بر اساس فاصلهٔ گذارهای تأییدشده", "phase")
        val evidence = when {
            guess.timed -> "هشدار · گذار پس از پایان مهلت؛ قرینهٔ کافی نبود"
            guess.manual -> "دستی"
            guess.words.isNotBlank() -> guess.words
            else -> "حسگر"
        }
        state.value = state.value.copy(transitionEvidence = evidence, extension = null)
        log("${guess.name} · $evidence", when {
            guess.timed -> "warn"
            guess.manual -> "manual"
            guess.visualAt != null -> "visual"
            guess.voice >= .8f -> "voice"
            else -> "detected"
        })
        acceptedMoves++
        if (!guess.manual && !guess.timed && haptic && session.mode == SessionMode.Silent && session.prayer != "نافله") {
            runCatching {
                val vibrator = if (Build.VERSION.SDK_INT >= 31)
                    getSystemService(VibratorManager::class.java).defaultVibrator
                else getSystemService(Vibrator::class.java)
                if (vibrator.hasVibrator()) vibrator.vibrate(
                    VibrationEffect.createOneShot(if (phase == 5) 48 else 22, 90))
            }
        }
        val tone = when (phase) {
            0 -> if (acceptedMoves == 1) Melody.Begin else Melody.Rise
            1 -> Melody.Bow
            2 -> Melody.Rise
            3 -> Melody.Sajda
            4 -> Melody.Sit
            else -> Melody.Count
        }
        val cue = when (phase) {
            0 -> if (tracker.completed > 0) Cue.Stand else Cue.Takbir
            1 -> Cue.Bow
            2 -> {
                val standing = vision?.let { now - startedAt - it.at in 0..500 && it.sees(CameraPose.Stand) } == true
                val lifted = !floor && hasMotionSensor && guess.movement >= .48f && guess.score >= .79f
                if (!guess.manual && !guess.timed && (standing || lifted) &&
                    recentWords.none { it.word == PrayerWord.Rise && now - startedAt - it.end in 0..2200 }) Cue.Rise else Cue.Takbir
            }
            3 -> Cue.Sajda
            4 -> Cue.Sit
            else -> Cue.Sajda
        }
        val cameraConfirmed = guess.words.startsWith("تصویر ·")
        if (!(tracker.visualPriority && (guess.timed || inferred.isNotEmpty() ||
                guess.words.contains("زمان شروع"))))
            playLocalCue(tone, now, guess.timed, cue, cameraConfirmed)
        if (!guess.manual && !guess.timed && session.prayer != "نافله") consider(cue, session.mode, now, guess)
        if (tracker.finalSajdaActive) state.value = state.value.copy(expected = "تشهد و سلام")
        notifyStatus()
    }

    private fun playLocalCue(tone: Melody, now: Long, estimated: Boolean, cue: Cue, cameraConfirmed: Boolean = false) {
        val player = melody ?: return
        var spokenCue = cue
        val recording = localTakbir?.let {
            val storage = CueClips(this)
            val backup = if (cameraConfirmed) storage.sample(PrayerWord.Takbir) ?: storage.input(Cue.Takbir) ?: it else it
            storage.input(cue) ?: when (cue) {
                Cue.Rise -> storage.sample(PrayerWord.Rise)
                Cue.Stand -> storage.sample(PrayerWord.Rising)
                else -> null
            } ?: backup.also { spokenCue = Cue.Takbir }
        }
        if (recording != null && (!estimated || takbirOnTiming)) {
            val percent = state.value.speed.coerceAtLeast(100)
            mutedUntil = now + (recording.size * 1000L / rate).atPace(percent) + 350
            player.play(recording, percent / 100f)
            val phrase = spokenCue.label
            log("پخش $phrase · ${if (estimated) "گذار زمانی" else "گذار تأییدشده"}", "info")
        } else if (!estimated) {
            mutedUntil = now + 680
            player.play(tone)
            if (cameraConfirmed) log("بوق گذار · تأیید تصویر", "info")
        }
    }

    private fun consider(cue: Cue, mode: SessionMode, now: Long, guess: Guess) {
        if (mode != SessionMode.Shadow && mode != SessionMode.Bluetooth) return
        val confirmed = guess.score >= .79f && guess.movement >= .45f && guess.voice >= .65f && gyroAvailable && pocketSince != 0L && now - pocketSince >= 1200L &&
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
        val clip = clips[cue] ?: clips[Cue.Takbir] ?: return
        lastCue = now
        lastPhrase = 0
        val percent = state.value.speed.coerceAtLeast(100)
        mutedUntil = now + (clip.size * 1000L / rate).atPace(percent) + 1000L
        log("مکبّر · ${cue.label}")
        player.play(clip, percent / 100f) { success ->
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
        val rakat = displayedRakat(snapshot.completed, request?.target ?: 1, snapshot.stage == 5)
        val evidence = snapshot.extension?.let { "شاهد تمدید · $it" }
            ?: snapshot.transitionEvidence?.let { "شاهد گذار · $it" }
        return Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_app)
            .setContentTitle("رکعت‌شمار · ${snapshot.prayer} · ${paceText(snapshot.speed)}")
            .setContentText(evidence ?: "رکعت $rakat · ${snapshot.clock?.title ?: snapshot.recitation?.title ?: snapshot.position}")
            .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(snapshot.position, evidence).joinToString("\n")))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "قطع صدا", serviceAction(MUTE, 1)).build())
            .addAction(Notification.Action.Builder(null, "پایان نماز", serviceAction(STOP, 2)).build())
            .build()
    }

    private fun notifyStatus() {
        getSystemService(NotificationManager::class.java).notify(notificationId, notification())
    }

    private fun logVisualDwell(cue: VisualCue?, now: Long) {
        val last = lastPoseCue
        if (cue?.pose != null && cue.usable && cue.stableFor >= 245 && cue.at - cue.changedAt >= 0) {
            if (last == null || last.pose != cue.pose || cue.changedAt > last.changedAt) {
                lastPoseCue = null
                logDwell(last)
            }
            lastPoseCue = cue
        } else if (last != null && (cue == null || now - last.at > 900)) {
            lastPoseCue = null
            logDwell(last)
        }
    }

    private fun logDwell(cue: VisualCue?) {
        if (cue?.pose == null || cue.stableFor < 245) return
        val duration = String.format(java.util.Locale.ROOT, "%.1f", cue.stableFor / 1000.0)
        log("تصویر · ماندگاری ${cue.pose.title} · $duration ثانیه", "visual")
    }

    private fun log(event: String, kind: String = "info") {
        val now = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0)
        val old = state.value
        state.value = old.copy(history = (listOf(event) + old.history).take(80),
            lines = (old.lines + SessionLogLine(now, event, kind)).takeLast(480))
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
            logVisualDwell(null, SystemClock.elapsedRealtime() - startedAt)
            log(message, "start")
            val result = trace(floor, false)
            learningRecording?.let { recording ->
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                val moments = result.guesses.filter { it.stage in 0..8 && it.elapsed in 0..elapsed }.map {
                    LearningMoment(it.elapsed, if (it.stage == 8) CameraPose.Sit else CameraPose.fromStage(it.stage),
                        it.timed || it.words.contains("زمان شروع") || it.visualAt == null && !it.manual, phase = it.stage)
                }
                val missing = cameraMoments.filter { visual ->
                    visual.at in 0..elapsed &&
                        moments.none { kotlin.math.abs(it.at - visual.at) < if (it.pose == visual.pose) 1500 else 700 }
                }
                recording.finish(elapsed, moments + missing)
                learningRecording = null
            }
            runCatching { LabTrace(this).save(result) }
            state.value = state.value.copy(trace = result)
            val prefs = getSharedPreferences("prayer", MODE_PRIVATE)
            if (prefs.getBoolean("feedback-auto-v2", true)) runCatching {
                FeedbackOutbox.auto(this, completed, session.target, state.value.completed, acceptedMoves,
                    voiceHits, (SystemClock.elapsedRealtime() - startedAt) / 1000)
                if (!telemetry.isEmpty()) FeedbackOutbox.timeline(this, completed, session.target, state.value.completed,
                    (SystemClock.elapsedRealtime() - startedAt) / 1000, telemetry)
            }
            val edit = prefs.edit().putString("last-session-log", state.value.lines.joinToString("\n") { it.formatted() })
                .putString("last-session-lines", org.json.JSONArray(state.value.lines.map {
                    org.json.JSONArray(listOf(it.elapsed, it.text, it.kind))
                }).toString())
            if (completed && session.prayer != "نافله") {
                val key = "done-${ZonedDateTime.now(session.zone).toLocalDate()}"
                val done = prefs.getStringSet(key, emptySet()).orEmpty()
                edit.putStringSet(key, done + session.prayer)
            }
            if (completed && !floor && session.mode == SessionMode.Shadow && shadowCues >= 2) {
                edit.putLong("shadow-${session.pocket}", System.currentTimeMillis())
            }
            edit.putString("last-report", (listOf("${session.prayer} · ${state.value.completed} رکعت", message) +
                state.value.history.asReversed()).joinToString("\n")).apply()
        }
        shutdown(stopMelody = !completed)
        state.value = state.value.copy(active = false, position = message, expected = "", microphone = false,
            clock = null, recitation = null, extension = null, callsQuiet = false, feedbackId = traceId.takeIf { session != null && (guesses.isNotEmpty() || frames.isNotEmpty()) })
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun shutdown(stopMelody: Boolean = true) {
        if (stopMelody) melody?.stop()
        melody = null
        beeper?.stop()
        beeper = null
        localTakbir = null
        callQuiet?.restore()
        callQuiet = null
        request = null
        engine = null
        sensors.unregisterListener(this)
        replay?.flush(SystemClock.elapsedRealtime() - startedAt, finished = true)
        replay = null
        learningRecording?.abandon()
        learningRecording = null
        cameraProbe?.stop()
        cameraProbe = null
        vision = null
        state.value = state.value.copy(cameraPreview = null, cameraHint = "")
        handler.removeCallbacksAndMessages(null)
        microphone?.stop()
        microphone = null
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

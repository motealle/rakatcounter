package ir.rakatcounter.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import java.util.Locale
import androidx.compose.foundation.Image
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.zIndex
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread
import kotlin.math.sqrt

private var darkPalette by mutableStateOf(true)
private val Ink get() = if (darkPalette) Color(0xFF0A1418) else Color(0xFFF7F2E7)
private val Panel get() = if (darkPalette) Color(0xFF12232B) else Color(0xFFFFFDF8)
private val Line get() = if (darkPalette) Color(0xFF254650) else Color(0xFFE2D6BB)
private val Cream get() = if (darkPalette) Color(0xFFF4EFE3) else Color(0xFF1B2A30)
private val Gold get() = if (darkPalette) Color(0xFFE3BB62) else Color(0xFF86600F)
private val GoldLight get() = if (darkPalette) Color(0xFFF6DC9A) else Color(0xFFB88A25)
private val Muted get() = if (darkPalette) Color(0xFFA9B9BD) else Color(0xFF5A686C)
private val Mint get() = if (darkPalette) Color(0xFF66DCBB) else Color(0xFF0B7A62)
private val Amber get() = if (darkPalette) Color(0xFFFFD66E) else Color(0xFF855600)
private val Orange get() = if (darkPalette) Color(0xFFFFAB5E) else Color(0xFF944700)
private val Red get() = if (darkPalette) Color(0xFFFF9585) else Color(0xFFA33A2E)
private val Blue get() = if (darkPalette) Color(0xFF8FC6EE) else Color(0xFF245D81)
private val Purple get() = if (darkPalette) Color(0xFFCBAEE6) else Color(0xFF70508A)
private val Lime get() = if (darkPalette) Color(0xFFBCD9A2) else Color(0xFF466936)
private val Sahel = FontFamily(Font(R.font.sahel), Font(R.font.sahel_bold, FontWeight.Bold))
private val corners = RoundedCornerShape(24.dp)
private val prayers = linkedMapOf("صبح" to 2, "ظهر" to 4, "عصر" to 4,
    "مغرب" to 3, "عشا" to 4, "نافله" to 2)
private val places = listOf("جیب شلوار", "جیب پیراهن", "جیب عبا")

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var sensors: SensorManager
    private val preferences by lazy { getSharedPreferences("prayer", Context.MODE_PRIVATE) }
    private var tab by mutableIntStateOf(0)
    private var prayer by mutableStateOf("ظهر")
    private var pocket by mutableStateOf(places.first())
    private var movement by mutableStateOf<Motion?>(null)
    private var covered by mutableStateOf<Boolean?>(null)
    private var dark by mutableStateOf<Boolean?>(null)
    private var microphone by mutableStateOf(false)
    private var sound by mutableStateOf("خاموش")
    private var active by mutableStateOf(false)
    private var demo by mutableStateOf(false)
    private var completed by mutableIntStateOf(0)
    private var position by mutableStateOf("آماده")
    private var notice by mutableStateOf("")
    private val log = mutableStateListOf<String>()
    private var expected by mutableStateOf("")
    private var status by mutableStateOf("")
    private var mode by mutableStateOf(SessionMode.Silent)
    private var compactMode by mutableStateOf(false)
    private var showAudioSamples by mutableStateOf(false)
    private var city by mutableIntStateOf(0)
    private var offset by mutableIntStateOf(0)
    private var cityChosen by mutableStateOf(false)
    private var clock by mutableStateOf(ZonedDateTime.now())
    private var device by mutableStateOf<Int?>(null)
    private var previewed by mutableStateOf<Int?>(null)
    private var previewAt = 0L
    private var recording by mutableStateOf<Cue?>(null)
    private var beepEnabled by mutableStateOf(true)
    private var autoFeedback by mutableStateOf(false)
    private var feedbackText by mutableStateOf("")
    private var rating by mutableIntStateOf(0)
    private var feedbackMessage by mutableStateOf("")
    private var waitingFeedback by mutableIntStateOf(0)
    private var soundGuide: MelodyPlayer? = null
    private var startAfterNotification: (() -> Unit)? = null
    private var autoPrayer by mutableStateOf(false)
    private var manualPrayer = false
    private var previewBusy by mutableStateOf(false)
    private var audioGeneration = 0
    private var setupOutput: RoutedCueOutput? = null
    private var audioAction: (() -> Unit)? = null
    private var clipCount by mutableIntStateOf(0)
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val clips by lazy { CueClips(this) }
    private val times get() = PrayerTimes.calculate(clock, selectedCity ?: prayerCities[city], offset)
    private val suggestion get() = defaultPrayer(clock.hour * 60 + clock.minute,
        if (cityChosen) times else null,
        preferences.getStringSet("done-${clock.toLocalDate()}", emptySet()).orEmpty())
    private val rakatLabel get() = "رکعت ${fa(displayedRakat(completed, goal, active && !demo && stage == 5))} از ${fa(goal)}"
    private var demoIndex = 0
    private var stage by mutableIntStateOf(-1)
    private var revision by mutableIntStateOf(0)
    private var takbirAt by mutableLongStateOf(0)
    private var spokenNotice by mutableStateOf<SpokenNotice?>(null)
    private var canUndo by mutableStateOf(false)
    private var canRedo by mutableStateOf(false)
    private var paceSetting by mutableStateOf(PaceSetting())
    private var detectedPace by mutableIntStateOf(100)
    private var showPace by mutableStateOf(false)
    private var prayerClock by mutableStateOf<PrayerClock?>(null)
    private var waitingForTrigger by mutableStateOf(false)
    private var extensionEvidence by mutableStateOf<String?>(null)
    private var transitionEvidence by mutableStateOf<String?>(null)
    private var sessionRatingId by mutableStateOf<String?>(null)
    private var sessionTakbir by mutableStateOf(true)
    private var takbirOnTiming by mutableStateOf(true)
    private var diagnostic by mutableStateOf("")
    private var voiceMode by mutableStateOf(VoiceMode.Samples)
    private var recordingWord by mutableStateOf<PrayerWord?>(null)
    private var sampleRevision by mutableIntStateOf(0)
    private val updater by lazy { AppUpdate(applicationContext) }
    private var updateStatus by mutableStateOf("")
    private var updateBusy by mutableStateOf(false)
    private var availableUpdate by mutableStateOf<AvailableUpdate?>(null)
    private var downloadedUpdate by mutableStateOf<java.io.File?>(null)
    private val updatePermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        downloadedUpdate?.let { if (packageManager.canRequestPackageInstalls()) installUpdate(it) }
    }
    private var gpsCity by mutableStateOf<PrayerCity?>(null)
    private var locating by mutableStateOf(false)
    private var locationNote by mutableStateOf("")
    private val locator by lazy { CityLocator(this) }
    private val prayerZone get() = java.time.ZoneId.systemDefault()
    private val selectedCity get() = gpsCity ?: prayerCities[city].takeIf { cityChosen }
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.any { granted -> granted }) locateCity()
        else locationNote = "دسترسی موقعیت داده نشد. شهر را دستی انتخاب کنید."
    }
    private var latestManual by mutableStateOf(false)
    private var latestTimed by mutableStateOf(false)
    private var archiveLogRevision by mutableIntStateOf(0)
    private var liveLines by mutableStateOf<List<SessionLogLine>>(emptyList())
    private var logToSave: String? = null
    private val saveLogDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val snapshot = logToSave
        logToSave = null
        if (uri != null && snapshot != null) {
            val result = runCatching {
                val stream = requireNotNull(contentResolver.openOutputStream(uri))
                stream.use { it.write(snapshot.toByteArray(Charsets.UTF_8)) }
            }
            toast(if (result.isSuccess) "لاگ ذخیره شد." else "ذخیرهٔ لاگ ممکن نشد.")
        }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }
    private var cameraEnabled by mutableStateOf(false)
    private var previewEnabled by mutableStateOf(false)
    private var lockExposure by mutableStateOf(false)
    private var calibrationProposal by mutableStateOf<ByteArray?>(null)
    private var calibrationWarning by mutableStateOf("")
    private var framed by mutableStateOf(false)
    private var cameraHint by mutableStateOf("")
    private var visualPriority by mutableStateOf(false)
    private var canConfirmSitting by mutableStateOf(false)
    private var cameraPreview by mutableStateOf<android.graphics.Bitmap?>(null)
    private var poseTimeline by mutableStateOf<List<Pair<Long, Int>>>(emptyList())
    private var poseBeep by mutableStateOf(true)
    private val wearable by lazy { isWearable() }
    private var retryCameraStart = false
    private var testCameraPending = false
    private var testCamera by mutableStateOf<PixelCamera?>(null)
    private var testFrame by mutableStateOf<android.graphics.Bitmap?>(null)
    private var testStatus by mutableStateOf("")
    private var lab = PoseLab()
    private var labCue by mutableStateOf<VisualCue?>(null)
    private var poseCalibration by mutableStateOf<PoseCalibration?>(null)
    private var poseStep by mutableIntStateOf(0)
    private var poseCountdown by mutableIntStateOf(3)
    private var calibrationSaving by mutableStateOf(false)
    private var calibrationReady by mutableStateOf(false)
    private var labLuma: ByteArray? = null
    private var labItems by mutableStateOf<List<PoseLabEntry>>(emptyList())
    private var labUpdatedAt = 0L
    private var labSample by mutableStateOf<CameraPose?>(null)
    private var labNote by mutableStateOf("")
    private var labExporting by mutableStateOf(false)
    private var labPlayback by mutableStateOf(false)
    private var labAudio: AcousticEvidence? = null
    private var labListening by mutableStateOf(false)
    private var labWord by mutableStateOf("")
    private var voiceRecording by mutableStateOf<DetectionVoice?>(null)
    private var voiceRevision by mutableIntStateOf(0)
    private var voiceStatus by mutableStateOf("")
    @Volatile private var stopVoice = false
    @Volatile private var labMuteUntil = 0L

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val retry = retryCameraStart
        val testing = testCameraPending
        retryCameraStart = false
        testCameraPending = false
        if (testing) {
            if (granted && tab == 2 && !active) startCameraTest()
            else testStatus = "اجازهٔ دوربین داده نشد."
            return@registerForActivityResult
        }
        if (!granted) {
            cameraEnabled = false
            preferences.edit().putBoolean("visual-enabled", false).apply()
            toast("مجوز دوربین داده نشد. شمارش با قرینه‌های دیگر ادامه دارد.")
        }
        if (retry) startSession(false)
    }
    private var autoPlacement by mutableStateOf(true)
    private var placementHint by mutableStateOf("")
    private var quietCalls by mutableStateOf(false)
    private var quietGranted by mutableStateOf(false)
    private var callsQuiet by mutableStateOf(false)
    private var takbirStatus by mutableStateOf("")
    private var floor by mutableStateOf(false)
    private var useVoice by mutableStateOf(true)
    private var hapticMoves by mutableStateOf(true)
    private var trace by mutableStateOf<LabRun?>(null)
    private val traces by lazy { LabTrace(this) }
    @Volatile private var recorder: AudioRecord? = null
    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val action = audioAction
        audioAction = null
        if (it) action?.invoke() else {
            sound = "مجوز داده نشد"
            notice = "برای این قابلیت، مجوز میکروفن لازم است."
            if (tab == 0 && (wearable || autoPlacement || !floor || cameraEnabled) && mode in setOf(SessionMode.Silent, SessionMode.Speaker)) action?.invoke()
        }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val continuation = startAfterNotification
        startAfterNotification = null
        continuation?.invoke()
    }
    private val goal get() = prayers.getValue(prayer)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        compactMode = preferences.getBoolean("compact-mode", false)
        if (preferences.getBoolean("phone-cues", false)) mode = SessionMode.Speaker
        darkPalette = preferences.getBoolean("dark-palette", true)
        updateBars()
        sensors = getSystemService(SensorManager::class.java)
        pocket = preferences.getString("selected-pocket", null)?.takeIf { it in places } ?: places.first()
        floor = preferences.getBoolean("lab-floor", false)
        autoPlacement = preferences.getBoolean("lab-auto-placement", true)
        cameraEnabled = !wearable && hasPrayerCamera() && preferences.getBoolean("visual-enabled", true)
        previewEnabled = preferences.getBoolean("visual-preview-v2", true)
        lockExposure = preferences.getBoolean("camera-ae-lock", false)
        quietCalls = preferences.getBoolean("quiet-calls", false)
        quietGranted = CallQuiet(this).granted
        useVoice = preferences.getBoolean("lab-voice", true)
        hapticMoves = preferences.getBoolean("haptic-moves", true)
        trace = traces.latest()
        voiceMode = VoiceMode.read(preferences.getString("voice-strategy", null))
        gpsCity = preferences.getString("gps-city-name", null)?.let {
            PrayerCity(it, preferences.getFloat("gps-lat", 0f).toDouble(),
                preferences.getFloat("gps-lon", 0f).toDouble())
        }
        city = preferences.getInt("city", 0).coerceIn(prayerCities.indices)
        cityChosen = gpsCity != null || preferences.contains("city")
        offset = preferences.getInt("time-offset", 0).coerceIn(-30, 30)
        refreshClips()
        beepEnabled = preferences.getBoolean("melody-enabled", true)
        poseBeep = preferences.getBoolean("pose-beep", true)
        sessionTakbir = preferences.getBoolean("session-takbir", true)
        takbirOnTiming = preferences.getBoolean("takbir-timed", true)
        autoFeedback = preferences.getBoolean("feedback-auto-v2", true)
        autoPrayer = preferences.getBoolean("auto-prayer", true)
        paceSetting = PaceSetting(preferences.getInt("prayer-pace", 100),
            preferences.getBoolean("prayer-pace-auto", true)).bounded()
        runCatching { FeedbackOutbox.schedule(this) }
        if (autoPrayer) prayer = suggestion
        setContent {
            LaunchedEffect(Unit) {
                PrayerSession.view.collect { session ->
                    if (session.prayer.isNotBlank() && !demo) {
                        session.trace?.let { trace = it }
                        stage = session.stage
                        revision = session.revision
                        takbirAt = session.takbirAt
                        spokenNotice = session.spokenNotice
                        canUndo = session.canUndo
                        canRedo = session.canRedo
                        diagnostic = session.diagnostic
                        prayerClock = session.clock
                        detectedPace = session.speed
                        extensionEvidence = session.extension
                        transitionEvidence = session.transitionEvidence
                        waitingForTrigger = session.clock?.let {
                            it.deadline != null && SystemClock.elapsedRealtime() >= it.normalEnd
                        } == true
                        if (!wearable && !session.active && session.feedbackId != null &&
                            session.feedbackId != preferences.getString("last-rated-run", null)) {
                            sessionRatingId = session.feedbackId
                        }
                        latestManual = session.trace?.guesses?.lastOrNull()?.manual == true
                        latestTimed = session.trace?.guesses?.lastOrNull()?.timed == true
                        liveLines = session.lines
                        placementHint = session.placementHint
                        framed = session.framed
                        cameraHint = session.cameraHint
                        visualPriority = session.visualPriority
                        canConfirmSitting = session.canConfirmSitting
                        cameraPreview = session.cameraPreview
                        poseTimeline = session.timeline
                        callsQuiet = session.callsQuiet
                        active = session.active
                        if (session.active || active) prayer = session.prayer
                        completed = session.completed
                        position = session.position
                        expected = session.expected
                        status = session.output
                        if (log != session.history) {
                            log.clear()
                            log.addAll(session.history)
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                while (true) {
                    clock = ZonedDateTime.now(prayerZone)
                    if (autoPrayer && !manualPrayer && !active && PrayerSession.pending == null) prayer = suggestion
                    delay(15_000)
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                val palette = if (darkPalette) darkColorScheme(primary = Gold, onPrimary = Ink,
                    surface = Panel, onSurface = Cream, background = Ink, onBackground = Cream)
                    else lightColorScheme(primary = Gold, onPrimary = Color.White, surface = Panel,
                        onSurface = Cream, background = Ink, onBackground = Cream)
                MaterialTheme(colorScheme = palette,
                    typography = Typography(bodyLarge = TextStyle(fontFamily = Sahel, fontSize = 16.sp),
                        bodyMedium = TextStyle(fontFamily = Sahel, fontSize = 14.sp),
                        labelLarge = TextStyle(fontFamily = Sahel, fontWeight = FontWeight.Bold, fontSize = 14.sp))) {
                    Screen()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val quiet = CallQuiet(this)
        quietGranted = quiet.granted
        if (!PrayerSession.view.value.active && PrayerSession.pending == null) quiet.restore()
        if (tab == 2 && !wearable && !active) startSensorPreview()
        autoCheckUpdate()
    }

    private fun startSensorPreview() {
        val motion = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        listOfNotNull(motion, sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY),
            sensors.getDefaultSensor(Sensor.TYPE_LIGHT)).forEach {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        stopVoice = true
        if (locating) { locator.cancel(); locating = false; locationNote = "یافتن موقعیت متوقف شد؛ دوباره بزنید." }
        stopCameraTest()
        sensors.unregisterListener(this)
        movement = null
        stopMicrophone()
        setupOutput?.mute()
        setupOutput = null
        soundGuide?.stop()
        soundGuide = null
        previewBusy = false
        audioGeneration++
        super.onPause()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> covered = values[0] < event.sensor.maximumRange
            Sensor.TYPE_LIGHT -> dark = values[0] < 10f
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                val old = movement
                val vector = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER && old != null) {
                    Motion(old.x * .88f + values[0] * .12f, old.y * .88f + values[1] * .12f,
                        old.z * .88f + values[2] * .12f)
                } else Motion(values[0], values[1], values[2])
                movement = vector
            }
        }
    }

    private fun withMicrophone(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else {
            audioAction = action
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private var reviewOpen by mutableStateOf(false)

    private fun startSession(practice: Boolean) {
        if (!practice && LearningReview.pending(this)) {
            reviewOpen = true
            return
        }
        if (active || PrayerSession.pending != null || recording != null || recordingWord != null || voiceRecording != null) return
        if (practice) {
            demo = true
            active = true
            completed = 0
            demoIndex = 0
            log.clear()
            position = "قیام"
            return
        }
        if (autoPrayer && !manualPrayer) {
            clock = ZonedDateTime.now(prayerZone)
            prayer = suggestion
        }
        val selected = if (wearable || prayer == "نافله" || !autoPlacement && floor && mode == SessionMode.Bluetooth)
            SessionMode.Silent else mode
        val explicitFloor = !wearable && !autoPlacement && floor
        val detectPlacement = !wearable && autoPlacement && selected in setOf(SessionMode.Silent, SessionMode.Speaker)
        val useCamera = !wearable && cameraEnabled && (explicitFloor || detectPlacement)
        if (useCamera && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            retryCameraStart = true
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        if (selected == SessionMode.Bluetooth && !readyForBluetooth()) {
            tab = 3
            notice = "ابتدا آزمون خاموش را با همین جیب کامل کنید و صدای بلندگوی بلوتوث را بیازمایید."
            return
        }
        val begin = {
            stopMicrophone()
            demo = false
            if (explicitFloor && !useCamera && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                position = "حالت روی زمین به میکروفن نیاز دارد."
            } else {
                PrayerSession.pending = SessionRequest(prayer, goal, pocket, explicitFloor, selected, device,
                    explicitFloor || detectPlacement || useVoice || selected != SessionMode.Silent,
                    detectPlacement, selectedCity, quietCalls, prayerZone, paceSetting, wearable,
                    useCamera, useCamera && previewEnabled, lockExposure)
                trace = null
                try {
                    startForegroundService(Intent(this, PrayerSession::class.java))
                    manualPrayer = false
                } catch (_: RuntimeException) {
                    PrayerSession.pending = null
                    position = "جلسه آغاز نشد. دوباره از صفحهٔ شمارش امتحان کنید."
                }
            }
        }
        val prepare = {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !preferences.getBoolean("asked-notification", false)) {
                startAfterNotification = begin
                preferences.edit().putBoolean("asked-notification", true).apply()
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else begin()
        }
        if ((explicitFloor || detectPlacement || useVoice || selected != SessionMode.Silent) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
            (explicitFloor || selected != SessionMode.Silent || !preferences.getBoolean("asked-fusion-mic", false))) {
            preferences.edit().putBoolean("asked-fusion-mic", true).apply()
            audioAction = prepare
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else prepare()
    }

    private fun command(action: String) {
        if (!PrayerSession.view.value.active) return
        startService(Intent(this, PrayerSession::class.java).setAction(action))
    }

    private fun finishSession() {
        if (!demo) {
            command(PrayerSession.STOP)
            return
        }
        active = false
        position = if (completed == goal) "جلسه کامل شد" else "جلسه پایان یافت"
    }

    private fun refreshClips() { clipCount = Cue.required.count { clips.input(it) != null } }

    private fun readyForBluetooth(): Boolean {
        val now = System.currentTimeMillis()
        val validation = preferences.getLong("shadow-$pocket", 0)
        return clipCount == 2 && device != null && device == previewed &&
            SystemClock.elapsedRealtime() - previewAt < 10 * 60 * 1000 &&
            now - validation in 0..(7 * 24 * 60 * 60 * 1000L) &&
            audioManager.bluetoothOutputs().any { it.id == device }
    }

    private fun locateCity() {
        locating = true
        locationNote = "در حال یافتن موقعیت…"
        locator.find { found ->
            locating = false
            if (found == null) {
                locationNote = "موقعیت پیدا نشد. تنظیمات مکان را بررسی کنید یا شهر را دستی انتخاب کنید."
            } else {
                gpsCity = found
                cityChosen = true
                clock = ZonedDateTime.now(prayerZone)
                preferences.edit().putString("gps-city-name", found.name)
                    .putFloat("gps-lat", found.latitude.toFloat())
                    .putFloat("gps-lon", found.longitude.toFloat()).apply()
                locationNote = if (found.name == "موقعیت فعلی") "زمان‌ها از مختصات محاسبه شد. نام شهر در دسترس نبود."
                    else "زمان‌ها برای ${found.name} محاسبه شد."
            }
        }
    }

    private fun requestCity() {
        val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (permissions.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) locateCity()
        else locationPermission.launch(permissions)
    }

    private fun captureWord(word: PrayerWord) {
        withMicrophone {
            if (recording != null || recordingWord != null || voiceRecording != null || previewBusy) return@withMicrophone
            stopMicrophone()
            stopLabListening()
            stopVoice = false
            soundGuide?.stop()
            recordingWord = word
            thread(name = "record-prayer-word") {
                val sample = runCatching { recordCue(8) { !stopVoice } }.getOrNull()
                val saved = sample != null && runCatching { clips.saveSample(word, sample) }.isSuccess
                runOnUiThread {
                    recordingWord = null
                    if (saved) {
                        sampleRevision++

                    }
                    takbirStatus = if (saved) "${word.title} · نمونهٔ تشخیص ذخیره شد."
                        else "نمونه واضح نبود. دوباره در جای آرام ضبط کنید."
                }
            }
        }
    }

    private fun captureCue(cue: Cue) {
        withMicrophone {
            if (recording != null || recordingWord != null || voiceRecording != null || previewBusy) return@withMicrophone
            stopMicrophone()
            stopLabListening()
            soundGuide?.stop()
            stopVoice = false
            recording = cue
            notice = "ذکر را بگویید و دکمهٔ توقف را بزنید."
            thread(name = "record-cue") {
                val sample = runCatching { recordCue(8) { !stopVoice } }.getOrNull()
                val saved = sample != null && runCatching { clips.save(cue, sample) }.isSuccess
                runOnUiThread {
                    recording = null
                    if (saved) {
                        previewed = null
                        val edit = preferences.edit()
                        places.forEach { edit.remove("shadow-$it") }
                        edit.apply()
                        refreshClips()
                    }
                    notice = if (saved) "نمونه ذخیره شد." else "نمونه واضح نبود. دوباره تلاش کنید."

                }
            }
        }
    }

    private fun previewSpeaker() {
        val chosen = device ?: return
        val sample = clips.input(Cue.Takbir) ?: return
        setupOutput = RoutedCueOutput(audioManager, chosen)
        previewBusy = true
        val generation = ++audioGeneration
        setupOutput?.play(sample) { ok ->
            runOnUiThread {
                if (generation != audioGeneration) return@runOnUiThread
                previewBusy = false
                previewed = chosen.takeIf { ok }
                previewAt = SystemClock.elapsedRealtime()
                notice = if (ok) "ارسال صدا به بلوتوث تأیید شد. صدای بلندگو را هم بررسی کنید."
                    else "خروجی بلوتوث تأیید نشد."
            }
        }
    }

    private fun shareReport() {
        val report = preferences.getString("last-report", null) ?: return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, report)
        }, "گزارش رکعت‌شمار"))
    }

    private fun nextDemo() {
        val steps = listOf("رکوع", "برخاستن از رکوع", "سجدهٔ اول", "نشستن", "سجدهٔ دوم")
        val step = demoIndex++ % steps.size
        position = steps[step]
        addLog(position)
        if (step == steps.lastIndex) completed++
        if (completed == goal) finishSession()
    }

    private fun addLog(message: String) {
        log.add(0, message)
    }

    private fun startMicrophone() {
        if (recorder != null || isFinishing) return
        val buffer = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        val input = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(buffer, 4096))
        }.getOrNull()
        if (input == null || runCatching { input.startRecording() }.isFailure ||
            input.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            input?.release()
            sound = "دسترس‌ناپذیر"
            return
        }
        recorder = input
        microphone = true
        sound = "در حال سنجش"
        thread(name = "microphone-level") {
            val pcm = ShortArray(2048)
            try {
                while (recorder === input) {
                    val received = input.read(pcm, 0, pcm.size)
                    if (received <= 0) break
                    val power = sqrt((0 until received).sumOf { i ->
                        val v = pcm[i].toDouble() / 32768
                        v * v
                    } / received)
                    runOnUiThread { if (recorder === input) sound =
                        if (power > 0.025) "صدا دریافت شد" else "صدای کم" }
                }
            } finally {
                input.release()
                runOnUiThread { if (recorder === input) stopMicrophone() }
            }
        }
    }

    private fun stopMicrophone() {
        val input = recorder
        recorder = null
        runCatching { input?.stop() }
        microphone = false
        sound = "خاموش"
    }

    private fun changePace(setting: PaceSetting) {
        paceSetting = setting.bounded()
        preferences.edit().putInt("prayer-pace", paceSetting.percent)
            .putBoolean("prayer-pace-auto", paceSetting.automatic).apply()
        if (active && !demo) {
            startService(Intent(this, PrayerSession::class.java).setAction(PrayerSession.PACE)
                .putExtra(PrayerSession.PACE_PERCENT, paceSetting.percent)
                .putExtra(PrayerSession.PACE_AUTO, paceSetting.automatic))
        }
    }

    @Composable
    private fun WearScreen() {
        val config = LocalConfiguration.current
        val compact = config.screenWidthDp < 220
        val side = if (config.isScreenRound) 25.dp else 12.dp
        val green = Color(0xFF276443)
        val glow = remember { Animatable(0f) }
        LaunchedEffect(takbirAt) {
            if (active && takbirAt > 0 && SystemClock.elapsedRealtime() - takbirAt in 0..1100) {
                glow.snapTo(.86f)
                glow.animateTo(0f, tween(740))
            }
        }
        Box(Modifier.fillMaxSize().background(Ink)) {
            if (active && glow.value > 0) Box(Modifier.fillMaxSize().background(green.copy(alpha = glow.value)))
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = side,
                vertical = if (config.isScreenRound) 22.dp else 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("تشخیص با حرکت مچ", Muted, 11)
                    TextButton(onClick = ::toggleTheme) { Label(if (darkPalette) "☀" else "☾", Gold, 17) }
                }
                if (active) {
                    Label(rakatLabel, Gold, if (compact) 19 else 23, true)
                    Label(prayerClock?.title ?: position, Cream, 15, true, align = TextAlign.Center)
                    prayerClock?.let { clock -> WearProgress(clock) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        TextButton(onClick = { command(PrayerSession.PREVIOUS) }, enabled = canUndo,
                            modifier = Modifier.weight(1f)) { Label("عقب", Gold, 13) }
                        TextButton(onClick = { command(PrayerSession.NEXT) }, enabled = completed < goal,
                            modifier = Modifier.weight(1f)) { Label("جلو", Gold, 13) }
                    }
                    TextButton(onClick = ::finishSession) { Label("پایان نماز", Gold, 13) }
                } else {
                    val options = prayers.keys.toList()
                    OutlinedButton(onClick = {
                        prayer = options[(options.indexOf(prayer) + 1) % options.size]
                        manualPrayer = true
                        completed = 0
                    }) { Label("نماز $prayer", Cream, 15, true) }
                    TextButton(onClick = {
                        changePace(if (paceSetting.automatic) PaceSetting(200, false) else PaceSetting(100, true))
                    }) { Label(if (paceSetting.automatic) "سرعت خودکار" else "سرعت ۲×", Gold, 13) }
                    Primary("شروع نماز واقعی") { startSession(false) }
                    if (liveLines.isNotEmpty() || preferences.contains("last-session-log")) {
                        TextButton(onClick = ::clearPrayerLog) { Label("پاک‌کردن لاگ", Gold, 13) }
                    }
                }
            }
        }
    }

    @Composable
    private fun WearProgress(clock: PrayerClock) {
        var now by remember(clock) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(clock) {
            while (now < (clock.deadline ?: clock.normalEnd)) {
                delay(120)
                now = SystemClock.elapsedRealtime()
            }
        }
        val span = (clock.normalEnd - clock.start).coerceAtLeast(1)
        val fraction = ((now - clock.start).toFloat() / span).coerceIn(0f, 1f)
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(.77f),
            color = if (fraction < 1f) Mint else Gold, trackColor = Line)
    }

    @Composable
    private fun PaceDialog() {
        var speed by remember { mutableIntStateOf(if (active) detectedPace else paceSetting.percent) }
        var automatic by remember { mutableStateOf(paceSetting.automatic) }
        fun apply(setting: PaceSetting) {
            changePace(setting)
            showPace = false
        }
        AlertDialog(onDismissRequest = { showPace = false },
            title = { Label("سرعت نماز", Cream, 20, true) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = automatic, onCheckedChange = { automatic = it })
                        Label("تشخیص خودکار سرعت", Cream, 14)
                    }
                    Label(fa(paceText(speed)), Gold, 24, true)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Slider(value = speed.toFloat(), onValueChange = {
                            speed = ((it.toInt() + 2) / 5) * 5
                            automatic = false
                        }, valueRange = 75f..200f, steps = 24)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { apply(PaceSetting(100, true)) }) { Label("خودکار از ۱×", Gold, 13) }
                        TextButton(onClick = { apply(PaceSetting(200, false)) }) { Label("نماز سریع ۲×", Gold, 13) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { apply(PaceSetting(speed, automatic)) }) { Label("اعمال", Gold, 15, true) }
            })
    }

    private fun updateBars() {
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(statusBarStyle = if (darkPalette) SystemBarStyle.dark(transparent)
            else SystemBarStyle.light(transparent, transparent))
    }

    private fun toggleTheme() {
        darkPalette = !darkPalette
        preferences.edit().putBoolean("dark-palette", darkPalette).apply()
        updateBars()
    }

    @Composable
    private fun Screen() {
        var review by remember { mutableStateOf<LearningReview?>(null) }
        LaunchedEffect(active, reviewOpen) {
            if (!active && !wearable && (reviewOpen || LearningReview.pending(this@MainActivity))) {
                review = withContext(Dispatchers.IO) { LearningReview.read(this@MainActivity) }
            }
        }
        review?.let { pending ->
            PrayerReviewDialog(pending, onClose = { review = null; reviewOpen = false }) { discarded ->
                review = null
                reviewOpen = false
                notice = if (discarded) "ضبط پاک شد." else "الگوهای تأییدشده ذخیره و ضبط پاک شد."
            }
        }
        if (wearable) { WearScreen(); return }
        if (compactMode) { CompactScreen(); return }
        if (showAudioSamples) AudioSampleDialog()
        if (showPace) PaceDialog()
        val flash = remember { Animatable(0f) }
        val takbirFlash = remember { Animatable(0f) }
        val spokenFlash = remember { Animatable(0f) }
        LaunchedEffect(takbirAt) {
            if (active && takbirAt > 0 && SystemClock.elapsedRealtime() - takbirAt in 0..1100) {
                takbirFlash.snapTo(.76f)
                delay(180)
                takbirFlash.animateTo(0f, tween(640))
            } else takbirFlash.snapTo(0f)
        }
        LaunchedEffect(spokenNotice) {
            val notice = spokenNotice
            if (active && notice != null && SystemClock.elapsedRealtime() - notice.receivedAt in 0..1100) {
                spokenFlash.snapTo(.62f)
                delay(140)
                spokenFlash.animateTo(0f, tween(520))
            } else spokenFlash.snapTo(0f)
        }
        LaunchedEffect(revision) {
            if (revision > 0 && active && !latestManual) {
                flash.snapTo(.44f)
                flash.animateTo(0f, tween(610))
            }
        }
        sessionRatingId?.takeUnless { LearningReview.pending(this) || review != null }?.let { id ->
            SessionSatisfaction { score, note ->
                if (score != null && !runCatching { FeedbackOutbox.manual(this@MainActivity, score, note, "session") }.isSuccess)
                    false
                else {
                    preferences.edit().putString("last-rated-run", id).apply()
                    sessionRatingId = null
                    if (score != null) android.widget.Toast.makeText(this@MainActivity,
                        "بازخورد ثبت شد و در صف ارسال است.", android.widget.Toast.LENGTH_SHORT).show()
                    true
                }
            }
        }
        BackHandler(tab != 0 && !active) { if (microphone) stopMicrophone(); tab = 0 }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(if (darkPalette) Color(0xFF173039) else Color(0xFFEFE3C6), Ink, Ink)))
            .starLattice(Gold.copy(alpha = if (darkPalette) .075f else .09f))) {
            if (active && !demo) prayerClock?.let { WaitingGlow(it) }
            if (flash.value > 0f && takbirFlash.value == 0f && spokenFlash.value == 0f) {
                val color = Color(0xFFFF901F)
                Box(Modifier.fillMaxSize().zIndex(1f).background(
                    Brush.verticalGradient(listOf(color.copy(alpha = flash.value), Color.Transparent,
                        color.copy(alpha = flash.value * .45f)))))
            }
            if (active && !demo) {
                val green = takbirFlash.value > 0f
                val notice = spokenNotice
                val pulse = if (green) takbirFlash.value else spokenFlash.value
                if (pulse > 0f && (green || notice != null)) {
                    val color = if (green) Color(0xFF39F486) else Color(0xFF5BE3FF)
                    Box(Modifier.fillMaxSize().zIndex(2f).background(Brush.verticalGradient(listOf(
                        color.copy(alpha = pulse), Color.Transparent, color.copy(alpha = pulse * .55f))))) {
                        Surface(modifier = Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 12.dp),
                            color = Ink.copy(alpha = pulse), shape = CircleShape) {
                            Label(if (green) "الله‌اکبر شنیده شد" else "شنیده شد · ${notice?.word?.title.orEmpty()}",
                                color.copy(alpha = (pulse * 2).coerceAtMost(1f)), 15, true,
                                Modifier.padding(horizontal = 15.dp, vertical = 7.dp))
                        }
                    }
                }
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().widthIn(max = 620.dp)
                .align(Alignment.TopCenter).padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Emblem(Gold, GoldLight, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Label("رکعت‌شمار", GoldLight, 25, true)
                        Label("همراه نماز · مکبّر هوشمند", Muted, 13)
                    }
                    IconButton(onClick = ::toggleTheme, modifier = Modifier.semantics {
                        contentDescription = if (darkPalette) "تم روشن" else "تم تیره"
                    }) { Label(if (darkPalette) "☀" else "☾", Gold, 24) }
                    Surface(shape = CircleShape, color = Panel, border = androidx.compose.foundation.BorderStroke(1.dp, Gold.copy(alpha = .45f))) {
                        Label("نسخهٔ ${fa(getString(R.string.snapshot_number))}", Gold, 12, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
                key(tab) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        when (tab) {
                            0 -> Counter()
                            1 -> Timeline()
                            2 -> Sensors()
                            else -> Setup()
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).background(Panel.copy(alpha = .94f), RoundedCornerShape(28.dp))
                    .border(1.dp, Line, RoundedCornerShape(28.dp)).padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("شمارش", "تایم‌لاین", "حسگرها", "تنظیمات").forEachIndexed { index, title ->
                        TextButton(modifier = Modifier.weight(1f), enabled = !active || index <= 1,
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.textButtonColors(containerColor = if (tab == index) Gold.copy(alpha = .17f) else Color.Transparent),
                            onClick = {
                                if (tab == 2 && index != 2) stopMicrophone()
                                if (tab == 3 && index != 3) {
                                    soundGuide?.stop()
                                    setupOutput?.mute()
                                    previewBusy = false
                                    audioGeneration++
                                }
                                tab = index
                            }) { Label(title, if (tab == index) Gold else Muted, 13, tab == index) }
                    }
                }
            }
        }
    }

    @Composable
    private fun WaitingGlow(clock: PrayerClock) {
        val gate = clock.triggerFrom ?: return
        var now by remember(clock) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(clock) {
            delay((gate - now).coerceAtLeast(0))
            now = SystemClock.elapsedRealtime()
            while (now < clock.normalEnd) {
                delay(65)
                now = SystemClock.elapsedRealtime()
            }
        }
        if (now < gate) return
        val approach = ((now - gate).toFloat() / (clock.normalEnd - gate).coerceAtLeast(1)).coerceIn(0f, 1f)
        Canvas(Modifier.fillMaxSize()) {
            val pulse = .5f + .5f * kotlin.math.cos((now - gate) * .007f)
            val alpha = if (approach == 1f) .64f else .08f + .56f * approach * (.50f + .50f * pulse)
            drawRect(Brush.verticalGradient(listOf(Color(0xFF987021).copy(alpha = alpha),
                Color(0xFF624A19).copy(alpha = alpha * .44f), Color.Transparent)))
        }
    }

    @Composable
    private fun PrayerPie(clock: PrayerClock, icon: Int, modifier: Modifier) {
        var now by remember(clock) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(clock) {
            while (now < clock.normalEnd) {
                delay(65)
                now = SystemClock.elapsedRealtime()
            }
        }
        val span = (clock.normalEnd - clock.start).coerceAtLeast(1)
        val progress = ((now - clock.start).toFloat() / span).coerceIn(0f, 1f)
        val waiting = clock.deadline != null && progress >= 1f
        val color = if (waiting) Amber else Mint
        Column(Modifier.width(110.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(modifier, contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize().semantics { contentDescription = "زمان‌سنج موضع" }) {
                    val inset = 4.dp.toPx()
                    val edge = size.width - 2 * inset
                    drawCircle(Line, radius = edge / 2)
                    if (progress > 0f) drawArc(color.copy(alpha = .33f), -90f, 360f * progress,
                        true, Offset(inset, inset), Size(edge, edge))
                    drawArc(color, -90f, 360f * progress, false,
                        Offset(inset, inset), Size(edge, edge), style = Stroke(2.dp.toPx()))
                }
                AnimatedContent(targetState = icon, transitionSpec = {
                    (fadeIn(tween(190)) + scaleIn(tween(250), initialScale = .72f))
                        .togetherWith(fadeOut(tween(140)))
                }, label = "prayer posture") { pose ->
                    Image(painterResource(pose), contentDescription = null, modifier = Modifier.size(58.dp))
                }
            }
            Label(clock.title, color, 12, true, align = TextAlign.Center)
        }
    }

    @Composable
    private fun TriggerCountdown(clock: PrayerClock) {
        val deadline = clock.deadline ?: return
        var now by remember(clock) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(clock) {
            while (now < deadline) {
                delay(65)
                now = SystemClock.elapsedRealtime()
            }
        }
        val remaining = (deadline - now).coerceAtLeast(0)
        val fraction = (remaining.toFloat() / (deadline - clock.normalEnd).coerceAtLeast(1)).coerceIn(0f, 1f)
        val yellow = Amber
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Canvas(Modifier.size(25.dp)) {
                val inset = 2.dp.toPx()
                val edge = size.width - 2 * inset
                drawCircle(Line, radius = edge / 2)
                if (fraction > 0f) drawArc(yellow, -90f, fraction * 360f, true,
                    Offset(inset, inset), Size(edge, edge))
            }
            Label("${if (visualPriority) "مهلت بررسی" else "انتظار قرینه"} · ${fa(((remaining + 999) / 1000).toInt())} ثانیه", yellow, 13, true)
        }
    }

    @Composable
    private fun UpcomingPrayerTimers(clock: PrayerClock) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            for (title in clock.upcoming) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Canvas(Modifier.size(15.dp)) {
                        drawCircle(Line)
                        drawCircle(Muted.copy(alpha = .45f), radius = size.minDimension / 2 - 1.dp.toPx(),
                            style = Stroke(1.dp.toPx()))
                    }
                    Label(title, Muted, 11)
                }
            }
        }
    }

    private fun setCompact(value: Boolean) {
        compactMode = value
        preferences.edit().putBoolean("compact-mode", value).apply()
    }

    @Composable
    private fun CompactSwitch() {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Switch(checked = compactMode, onCheckedChange = ::setCompact,
                modifier = Modifier.semantics { contentDescription = "حالت جمع‌وجور" })
            Label("حالت جمع‌وجور", Cream, 15, true)
        }
    }

    @Composable
    private fun CompactScreen() {
        Column(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("رکعت‌شمار", Cream, 25, true, Modifier.weight(1f))
                if (!active) TextButton(onClick = { tab = 3 }) { Label("تنظیمات", Gold, 14) }
            }
            if (!active && tab == 3) {
                PanelCard {
                    CompactSwitch()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = mode == SessionMode.Speaker, onCheckedChange = {
                            mode = if (it) SessionMode.Speaker else SessionMode.Silent
                            preferences.edit().putBoolean("phone-cues", it).apply()
                        })
                        Label("پخش اذکار از بلندگوی گوشی", Cream, 13)
                    }
                }
                TextButton(onClick = { tab = 0 }) { Label("بازگشت", Gold, 14) }
            } else if (active) {
                Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Label(rakatLabel, Gold, 34, true)
                    Label(position, Cream, 22, true)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(modifier = Modifier.weight(1f), enabled = canUndo,
                        onClick = { command(PrayerSession.PREVIOUS) }) { Label("عقب", Gold, 16) }
                    Button(modifier = Modifier.weight(1f), enabled = completed < goal || canRedo || canConfirmSitting,
                        onClick = { command(PrayerSession.NEXT) }) { Label("جلو", Ink, 16) }
                }
                Primary("پایان نماز", action = ::finishSession)
            } else {
                PanelCard { PrayerPicker() }
                if (cameraEnabled) Label("روی زمین · ثبت موقت صدا و تصویر", Muted, 12)
                Primary("شروع نماز واقعی") { startSession(false) }
                if (position != "آماده") Label(position, Muted, 14)
            }
        }
    }

    @Composable
    private fun UpdateBanner() {
        val update = availableUpdate
        if (update == null || active) return
        PanelCard {
            Label("نسخهٔ تازهٔ رکعت‌شمار (${fa(update.snapshot)}) موجود است", Gold, 16, true)
            Label(if (downloadedUpdate != null) "فایل دریافت و راستی‌آزمایی شده است." else "برای نصب، دانلود را بزنید.", Muted, 13)
            Primary(if (downloadedUpdate == null) "دانلود و نصب" else "نصب نسخهٔ تازه", enabled = !updateBusy) { getUpdate(update) }
            if (updateStatus.isNotBlank()) Label(updateStatus, Mint, 12)
        }
    }

    @Composable
    private fun Counter() {
        UpdateBanner()
        if (active && !demo) {
            PanelCard {
                val icon = if (prayerClock?.title == "قنوت") R.drawable.pose_qunut else when (stage) {
                    1 -> R.drawable.pose_ruku
                    3, 5 -> if (position.startsWith("تشهد")) R.drawable.pose_quud else R.drawable.pose_sajda
                    4 -> R.drawable.pose_quud
                    else -> R.drawable.pose_qiyam
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Label(position, Cream, 29, true)
                        Label("$rakatLabel · $prayer", Gold, 17, true)
                    }
                    val clock = prayerClock
                    if (clock != null) PrayerPie(clock, icon, Modifier.size(88.dp))
                    else Image(painterResource(icon), contentDescription = position, modifier = Modifier.size(88.dp))
                }
                Row(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(16.dp)).padding(9.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Label(if (visualPriority) "تأیید با دوربین" else "دوربین جلو", Cream, 13, true)
                        Label(cameraHint.ifBlank { "تصویر در دسترس نیست" }, if (visualPriority) Amber else Muted, 12, visualPriority)
                    }
                    FramedCamera(cameraPreview, Modifier.width(112.dp))
                }
                PoseTimeline(poseTimeline)
                val poses = trace?.guesses.orEmpty()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val onSecondSajda = stage == 5 && !position.startsWith("تشهد")
                    PoseCount(R.drawable.pose_qiyam, "رکعت", (completed - if (onSecondSajda) 1 else 0).coerceAtLeast(0))
                    PoseCount(R.drawable.pose_ruku, "رکوع", poses.count { it.stage == 2 })
                    PoseCount(R.drawable.pose_sajda, "سجده", (poses.count { it.stage == 3 || it.stage == 5 } -
                        if (stage == 3 || stage == 5 && !position.startsWith("تشهد")) 1 else 0).coerceAtLeast(0))
                }
                prayerClock?.let { UpcomingPrayerTimers(it) }
                if (waitingForTrigger) prayerClock?.let { TriggerCountdown(it) }
                else Label(if (expected == "پایان نماز") "شمارش کامل شد" else "در انتظار $expected", Muted, 14)
                extensionEvidence?.let { Label("شاهد تمدید · $it", Gold, 13, true) }
                if (!latestTimed) transitionEvidence?.let { Label("شاهد گذار · $it", Muted, 12) }
                if (latestTimed) Label("برآورد زمانی · بدون تأیید حسگر", Gold, 13, true)
                if (placementHint.isNotBlank()) Label(placementHint, Mint, 13)
                if (callsQuiet) Label("زنگ و لرزش تماس بی‌صداست", Mint, 13)
                else if (quietCalls) Label("سکوت تماس اعمال نشده است.", Gold, 13)
                if (diagnostic.isNotBlank() && (completed < goal || canConfirmSitting)) Label(diagnostic, Muted, 12)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { command(PrayerSession.PREVIOUS) }, enabled = canUndo,
                        modifier = Modifier.weight(1f).heightIn(min = 60.dp)) { Label("عقب", Gold, 20, true) }
                    Button(onClick = { command(PrayerSession.NEXT) },
                        enabled = completed < goal || canRedo || canConfirmSitting,
                        modifier = Modifier.weight(1f).heightIn(min = 60.dp)) {
                        Label(when { canRedo -> "انجام دوباره"; canConfirmSitting -> "تأیید نشستن"; else -> "جلو" },
                            if (completed < goal || canRedo || canConfirmSitting) Ink else Muted, 18, true)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { tab = 1 }) { Label("تایم‌لاین زنده", Gold, 14) }
                TextButton(onClick = { showPace = true }) {
                    Label("${if (visualPriority) "ریتم" else "سرعت"} ${fa(paceText(detectedPace))}", Gold, 13)
                }
                TextButton(onClick = ::finishSession) { Label("پایان نماز", Gold, 14) }
            }
            if (mode == SessionMode.Bluetooth) {
                OutlinedButton(onClick = { command(PrayerSession.MUTE) }) { Label("قطع صدای مکبّر", Gold, 14) }
            }
            SessionLogPanel()
            return
        }
        PanelCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label(if (active && demo) "تمرین دستی" else "نماز $prayer", Cream, 18, true)
                if (active) Label("● جلسهٔ فعال", Mint, 12)
                else TextButton(onClick = { showPace = true }) {
                    Label(if (paceSetting.automatic) "سرعت خودکار" else "سرعت ${fa(paceText(paceSetting.percent))}", Gold, 13)
                }
            }
            Box(Modifier.fillMaxWidth().height(153.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(144.dp)) {
                    val inset = 7.dp.toPx()
                    val edge = size.width - inset * 2
                    for (part in 0 until goal) {
                        drawArc(if (part < completed) Gold else Line, -90f + part * (360f / goal),
                            360f / goal - 10f, false, Offset(inset, inset), Size(edge, edge),
                            style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
                    }
                    drawCircle(Color(0xFF36414A), radius = size.width * .41f, style = Stroke(1.dp.toPx()))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(fa(if (active) displayedRakat(completed, goal, false) else goal), Cream, 49, true)
                    Label(if (active) "رکعت جاری از ${fa(goal)}" else "تعداد رکعت", Muted, 14)
                }
            }
            Label(position, Gold, 15, true,
                Modifier.fillMaxWidth(), TextAlign.Center)
        }
        if (!active) {
            PanelCard {
                Label("انتخاب نماز", Cream, 16, true)
                PrayerPicker()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("خودکار", "داخل جیب", "روی زمین").forEachIndexed { index, title ->
                    FilterChip(selected = if (index == 0) autoPlacement else !autoPlacement && floor == (index == 2),
                        onClick = {
                            autoPlacement = index == 0
                            floor = index == 2
                            preferences.edit().putBoolean("lab-floor", floor)
                                .putBoolean("lab-auto-placement", autoPlacement).apply()
                        }, label = { Label(title, Cream, 12) })
                }
            }
            Primary("شروع نماز واقعی") { startSession(false) }
            if (cameraEnabled) Label("روی زمین · ثبت موقت صدا و تصویر برای بازبینی بعد از نماز", Muted, 12)
            if (hasPrayerCamera()) TextButton(onClick = { tab = 2; startCameraTest() }) {
                Label("آزمون تشخیص پیش از نماز", Gold, 14)
            }
            TextButton(onClick = { tab = 3 }) { Label("تنظیم زمان‌بندی رکعت اول", Gold, 14) }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { startSession(true) }) {
                Label("تمرین بدون حسگر", Gold, 14)
            }
            if (autoPrayer) Label("پیشنهاد ${if (cityChosen) "اوقات محلی" else "تقریبی با ساعت گوشی"} · $suggestion", Muted, 13)
            if (preferences.contains("last-session-log")) SessionLogPanel()
            if (preferences.contains("last-report")) {
                TextButton(onClick = ::shareReport) { Label("اشتراک گزارش آخرین جلسه", Gold, 13) }
            }
        } else {
            if (demo) Primary("حرکت بعدی") { nextDemo() }
            else {
                Label("در انتظار $expected", Muted, 14)
                if (status.isNotBlank()) Label(status, Mint, 13)
                TextButton(onClick = { tab = 1 }) { Label("تایم‌لاین زنده", Gold, 14) }
                if (mode == SessionMode.Bluetooth) {
                    OutlinedButton(onClick = { command(PrayerSession.MUTE) }) { Label("قطع صدای مکبّر", Gold, 14) }
                }
            }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { finishSession() }) {
                Label("پایان نماز", Gold, 14)
            }
        }
        if (log.isNotEmpty()) PanelCard {
            Label("آخرین حرکت‌ها", Cream, 16, true)
            log.take(6).forEach { Label(it, Muted, 14) }
        }
    }

    private fun clearPrayerLog() {
        preferences.edit().remove("last-session-log").remove("last-session-lines").remove("last-report").apply()
        PrayerSession.clearDisplayedLog()
        liveLines = emptyList()
        archiveLogRevision++
        log.clear()
        toast("لاگ پاک شد.")
    }

    @Composable
    private fun PoseCount(icon: Int, title: String, count: Int) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(icon), null, modifier = Modifier.size(22.dp))
            Label("$title ${fa(count)}", Muted, 11)
        }
    }

    @Composable
    private fun PrayerPicker() {
        val shape = RoundedCornerShape(14.dp)
        Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, Line, shape).selectableGroup()) {
            prayers.keys.chunked(3).forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(color = Line)
                Row {
                    group.forEachIndexed { cell, name ->
                        if (cell > 0) Spacer(Modifier.width(1.dp).height(48.dp).background(Line))
                        val selected = prayer == name
                        val background = if (selected) {
                            Brush.verticalGradient(listOf(
                                if (darkPalette) Color(0xFF121C20) else Color(0xFFD1E5E3),
                                if (darkPalette) Color(0xFF203630) else Color(0xFFE7F3F0)))
                        } else Brush.verticalGradient(listOf(Panel, Panel))
                        Box(Modifier.weight(1f).height(48.dp).background(background)
                            .selectable(selected, role = Role.RadioButton, onClick = {
                                manualPrayer = true
                                if (prayer != name) { prayer = name; completed = 0; position = "آماده"; log.clear() }
                            }), contentAlignment = Alignment.Center) {
                            Label(name, if (selected) Gold else Cream, 14, selected)
                        }
                    }
                }
            }
        }
    }

    /** کل قاب دوربین به‌صورت مستطیل؛ مربع روشن همان ناحیه‌ای است که به الگوریتم تحلیل می‌رسد. */
    @Composable
    private fun FramedCamera(bitmap: android.graphics.Bitmap?, modifier: Modifier) {
        val image = remember(bitmap) { bitmap?.asImageBitmap() }
        val glow = if (framed) Color(0xFF5AF79C) else Color(0xFF71DCA3)
        val ratio = bitmap?.let { it.width.toFloat() / it.height } ?: 1f
        Box(modifier.aspectRatio(ratio).clip(RoundedCornerShape(10.dp)).background(Color.Black)
            .border(2.dp, if (image != null) glow else Line, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            if (image == null) CameraPlaceholder()
            else {
                Image(image, contentDescription = "کل قاب دوربین جلو", modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.FillBounds)
                Canvas(Modifier.matchParentSize()) {
                    val side = minOf(size.width, size.height)
                    val left = (size.width - side) / 2
                    val top = (size.height - side) / 2
                    val shade = Color.Black.copy(alpha = .55f)
                    if (left > 0f) {
                        drawRect(shade, Offset.Zero, Size(left, size.height))
                        drawRect(shade, Offset(left + side, 0f), Size(left, size.height))
                    }
                    if (top > 0f) {
                        drawRect(shade, Offset.Zero, Size(size.width, top))
                        drawRect(shade, Offset(0f, top + side), Size(size.width, top))
                    }
                    drawRect(glow, Offset(left, top), Size(side, side), style = Stroke(1.6.dp.toPx()))
                }
            }
        }
    }

    /** نوار زمانیِ نشانک‌دار: رنگ هر قطعه موضع احرازشده است و پایان نوار همین لحظه. */
    @Composable
    private fun PoseTimeline(marks: List<Pair<Long, Int>>) {
        if (marks.isEmpty()) return
        var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(marks.size) { while (true) { now = SystemClock.elapsedRealtime(); delay(1000) } }
        val colors = listOf(Mint, Amber, Blue, Purple, Orange, Purple)
        val names = listOf("قیام", "رکوع", "برخاستن", "سجده", "نشستن", "سجده")
        val windowMs = 180_000L
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label("خط زمان موضع · ${names[marks.last().second]}", Cream, 12, true)
            Canvas(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(8.dp)).background(Ink)) {
                val start = maxOf(marks.first().first, now - windowMs)
                val span = (now - start).coerceAtLeast(1L).toFloat()
                marks.forEachIndexed { i, (at, stage) ->
                    val end = if (i + 1 < marks.size) marks[i + 1].first else now
                    if (end <= start) return@forEachIndexed
                    val x0 = ((maxOf(at, start) - start) / span) * size.width
                    val x1 = ((end - start) / span) * size.width
                    drawRect(colors[stage.coerceIn(0, 5)], Offset(x0, 0f), Size((x1 - x0 - 1.5f).coerceAtLeast(1f), size.height))
                }
            }
        }
    }

    @Composable
    private fun CameraPlaceholder() {
        val iconInk = Color(0xFF9DAAB2)
        Canvas(Modifier.size(28.dp).semantics { contentDescription = "تصویر در دسترس نیست" }) {
            drawRoundRect(iconInk, Offset(size.width * .10f, size.height * .25f),
                Size(size.width * .80f, size.height * .56f), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                style = Stroke(1.6.dp.toPx()))
            drawCircle(iconInk, size.minDimension * .14f, Offset(size.width * .50f, size.height * .53f),
                style = Stroke(1.6.dp.toPx()))
            drawLine(iconInk, Offset(size.width * .37f, size.height * .15f),
                Offset(size.width * .63f, size.height * .15f), 1.6.dp.toPx(), StrokeCap.Round)
        }
    }

    @Composable
    private fun TransitionReplay(run: String, guess: Guess) {
        val at = guess.elapsed
        var visible by remember { mutableStateOf(false) }
        var frames by remember(run, at) { mutableStateOf(emptyList<ReplayFrame>()) }
        var image by remember(run, at) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        var trigger by remember(run, at) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        LaunchedEffect(visible, active, run, at) {
            if (!visible) return@LaunchedEffect
            if (frames.isEmpty()) {
                repeat(if (active) 6 else 3) {
                    if (frames.isEmpty()) {
                        frames = withContext(Dispatchers.IO) { CameraReplay.read(cacheDir, run, at) }
                        if (frames.isEmpty()) delay(450L)
                    }
                }
            }
            if (frames.isEmpty()) return@LaunchedEffect
            val clip = frames
            val bitmaps = withContext(Dispatchers.Default) {
                clip.map { replayBitmap(it.luma) }
            }
            trigger = guess.visualAt?.let { stamp ->
                val offset = stamp - at + CameraReplay.halfWindow
                val index = clip.indexOfFirst { it.at == offset }
                bitmaps.getOrNull(index)
            }
            val epoch = SystemClock.elapsedRealtime()
            while (true) {
                val time = (SystemClock.elapsedRealtime() - epoch) % (2 * CameraReplay.halfWindow)
                val index = clip.indexOfLast { it.at <= time }.coerceAtLeast(0)
                image = bitmaps[index]
                val next = clip.getOrNull(index + 1)?.at ?: 2 * CameraReplay.halfWindow
                delay((next - time).coerceAtLeast(1))
            }
        }
        Row(Modifier.fillMaxWidth().onGloballyPositioned { visible = !it.boundsInWindow().isEmpty },
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReplayTile(image, "بازپخش گذار", when {
                frames.isEmpty() -> "بدون تصویر"
                frames.first().at > 250 || frames.last().at < 1750 -> "بخشی از ۲ ثانیه"
                else -> "۲ ثانیه · تکرار"
            }, Modifier.weight(1f))
            ReplayTile(trigger, "فریم تأیید دوربین",
                if (guess.visualAt == null) "گذار بدون تأیید تصویر"
                else if (trigger == null) "فریم در دسترس نیست" else "فریم ثبت‌شده",
                Modifier.weight(1f))
        }
    }

    @Composable
    private fun ReplayTile(image: androidx.compose.ui.graphics.ImageBitmap?, title: String, caption: String, modifier: Modifier) {
        Column(modifier.background(Ink, RoundedCornerShape(12.dp)).padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.34f).clip(RoundedCornerShape(8.dp)).background(Color.Black),
                contentAlignment = Alignment.Center) {
                if (image == null) CameraPlaceholder()
                else Image(image, title, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
            Label(title, Cream, 11, true)
            Label(caption, Muted, 10)
        }
    }

    @Composable
    private fun SessionLogPanel() {
        val lines = if (active || liveLines.isNotEmpty()) liveLines else remember(archiveLogRevision) {
            runCatching {
                val saved = org.json.JSONArray(preferences.getString("last-session-lines", "[]"))
                List(saved.length()) { index ->
                    val entry = saved.getJSONArray(index)
                    SessionLogLine(entry.getLong(0), entry.getString(1), entry.getString(2))
                }
            }.getOrDefault(emptyList())
        }
        val plain = if (lines.isNotEmpty()) lines.joinToString("\n") { it.formatted() }
            else if (!active) preferences.getString("last-session-log", "").orEmpty() else ""
        if (plain.isBlank()) return
        val scroll = rememberScrollState()
        LaunchedEffect(lines.lastOrNull()?.elapsed) { if (active) scroll.scrollTo(scroll.maxValue) }
        PanelCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Label(if (active) "لاگ زنده" else "لاگ آخرین جلسه", Cream, 14, true,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("لاگ رکعت‌شمار", plain))
                    toast("لاگ کپی شد.")
                }) { Label("کپی", Gold, 13) }
                TextButton(onClick = {
                    logToSave = plain
                    saveLogDocument.launch("RakatCounter-session.txt")
                }) { Label("ذخیره", Gold, 13) }
            }
            TextButton(onClick = ::clearPrayerLog) { Label("پاک‌کردن لاگ", Gold, 13) }
            Column(Modifier.fillMaxWidth().heightIn(max = 155.dp).verticalScroll(scroll)
                .background(Ink, RoundedCornerShape(10.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (lines.isEmpty()) plain.lineSequence().forEach { line -> Label(fa(line), Muted, 11) }
                else for (line in lines) {
                    val color = when (line.kind) {
                        "detected" -> Mint
                        "timed" -> Orange
                        "manual" -> Blue
                        "warn" -> Red
                        "visual" -> Blue
                        "voice" -> Purple
                        "phase" -> Gold
                        "start" -> Gold
                        else -> Cream
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (line.kind == "visual" || line.kind == "voice") LogSourceIcon(line.kind == "visual", color)
                        Label(fa(line.formatted()), color, 11)
                    }
                }
            }
        }
    }

    @Composable
    private fun SnapshotMosaic(run: String) {
        var entries by remember(run) { mutableStateOf(emptyList<ReviewFrame>()) }
        var expanded by remember(run) { mutableStateOf(false) }
        LaunchedEffect(run, active) {
            do {
                entries = withContext(Dispatchers.IO) { CameraReplay.reviewFrames(cacheDir, run) }
                if (!active && entries.isEmpty()) {
                    delay(450)
                    entries = withContext(Dispatchers.IO) { CameraReplay.reviewFrames(cacheDir, run) }
                }
                if (active) delay(1500)
            } while (active)
        }
        if (entries.isEmpty()) return
        PanelCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("موزاییک تشخیص · ${fa(entries.size)} فریم", Cream, 16, true, Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) {
                    Label(if (expanded) "جمع‌کردن" else "نمایش", Gold, 13)
                }
            }
            if (expanded) entries.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { frame -> key(frame.at) { SnapshotTile(frame, Modifier.weight(1f)) } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    @Composable
    private fun SnapshotTile(frame: ReviewFrame, modifier: Modifier) {
        val image = remember(frame.at) { replayBitmap(frame.luma) }
        val ink = Color(0xFFF4F6F7)
        val shape = RoundedCornerShape(12.dp)
        Column(modifier.clip(shape).background(Color(0xFF20252B)).border(1.dp, Color(0xFF434D53), shape)) {
            Image(image, "فریم ${frame.reading}", Modifier.fillMaxWidth().aspectRatio(4f / 3), contentScale = ContentScale.Crop)
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Label(frame.reading, Color(0xFFFFD35C), 12, true)
                Label("زمان ${shortClock(frame.at)}", ink, 11)
                Label("زمان‌بند · ${frame.scheduled}", ink, 11)
                Label("ماندگاری · ${fa(String.format(Locale.ROOT, "%.1f", frame.dwell / 1000.0))} ثانیه", ink, 11)
            }
        }
    }

    private fun shortClock(millis: Long): String {
        val sec = millis / 1000
        return fa(String.format(Locale.ROOT, "%02d:%02d.%01d", sec / 60, sec % 60, millis / 100 % 10))
    }

    private fun replayBitmap(luma: ByteArray): androidx.compose.ui.graphics.ImageBitmap {
        val colors = IntArray(luma.size) { i ->
            val y = ((luma[i].toInt() and 255) - 16).coerceIn(0, 219) * 255 / 219
            android.graphics.Color.rgb(y, y, y)
        }
        return android.graphics.Bitmap.createBitmap(colors, CameraReplay.width, CameraReplay.height,
            android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    @Composable
    private fun Timeline() {
        val run = trace
        PanelCard {
            Label(if (active) "تایم‌لاین زنده" else "تایم‌لاین آخرین جلسه", Cream, 19, true)
            if (run == null || run.samples.isEmpty()) {
                Label("پس از شروع شمارش، داده‌ها و حدس‌ها اینجا نمایش داده می‌شوند.", Muted, 13)
            } else {
                val all = run.samples
                var slice by remember(run.id) { mutableFloatStateOf(1f) }
                var follow by remember(run.id) { mutableStateOf(true) }
                val maxTime = maxOf(all.last().elapsed, run.guesses.lastOrNull()?.elapsed ?: 0L)
                val end = if (follow) maxTime else (maxTime * slice).toLong()
                val begin = (end - 30_000L).coerceAtLeast(0)
                val window = all.filter { it.elapsed in begin..end }
                val visible = run.guesses.filter { it.elapsed in begin..end }
                val audioTop = window.maxOfOrNull { maxOf(it.sound, it.noise) }?.coerceAtLeast(.015f) ?: .015f
                LayoutDirectionTimeline {
                    TimelineLane("حرکت", Mint, begin, end, window, visible) { it.motion / 2f }
                    TimelineLane("زاویه", Blue, begin, end, window, visible) { it.tilt / 180f }
                    TimelineLane("شدت صدا", Gold, begin, end, window, visible) { it.sound / audioTop }
                    TimelineLane("کف نویز", Purple, begin, end, window, visible) { it.noise / audioTop }
                    TimelineLane("دوره‌مندی", Orange, begin, end, window, visible) { it.voice }
                    TimelineLane("مجاورت", Lime, begin, end, window, visible) { if (it.near == true) 1f else 0f }
                    TimelineLane("نور کم · حسگر روشنایی گوشی", Purple, begin, end, window, visible) {
                        it.dark?.let { dark -> if (dark) 1f else 0f }
                    }
                    if (all.any { it.visual != null }) {
                        TimelineLane("حرکت در تصویر · دوربین جلو", Mint, begin, end, window, visible) { it.visual?.motion }
                        TimelineLane("اطمینان تشخیص وضعیت · دوربین جلو", Blue, begin, end, window, visible) {
                            it.visual?.takeIf { cue -> cue.usable }?.confidence
                        }
                    }
                }
                Label("${fa((begin/1000).toInt())} تا ${fa((end/1000).toInt())} ثانیه", Muted, 13)
                val earliest = maxOf(30_000L, all.first().elapsed)
                if (maxTime > earliest) Slider(value = if (follow) 1f else slice.coerceAtLeast(earliest.toFloat()/maxTime),
                    onValueChange = { slice = it; follow = it >= .999f },
                    valueRange = earliest.toFloat()/maxTime..1f)
                if (active && !follow) TextButton(onClick = { follow = true }) { Label("بازگشت به دادهٔ زنده", Gold, 13) }
                if (!active) TextButton(onClick = {
                    val raw = runCatching { traces.export(run) }.getOrNull() ?: return@TextButton
                    val file = java.io.File(cacheDir, "exports/trace-${run.id}.json")
                    file.parentFile?.mkdirs()
                    file.writeText(raw)
                    val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity,
                        "${packageName}.exports", file)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "خروجی تایم‌لاین"))
                }) { Label("خروجی داده و رخدادها", Gold, 14) }
            }
        }
        if (run != null) SnapshotMosaic(run.id)
        if (run != null) run.guesses.asReversed().forEach { guess -> key(run.id, guess.elapsed, guess.stage) {
            PanelCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Label(guess.name, Cream, 16, true)
                        Label("ثانیهٔ ${fa((guess.elapsed / 1000.0).toString())}", Muted, 12)
                    }
                }
                TransitionReplay(run.id, guess)
                Label("امتیاز ${fa((guess.score*100).toInt())} از ۱۰۰ · حرکت ${fa((guess.movement*100).toInt())} · صدا ${fa((guess.voice*100).toInt())} · زمان ${fa((guess.timing*100).toInt())}", Muted, 12)
                if (guess.repeat) Label("الگوی سه پالس هم‌شکل صوتی", Mint, 12)
                if (guess.manual) Label("اصلاح دستی", Gold, 12)
                if (guess.timed) Label("برآورد زمانی · بدون تأیید حسگر", Orange, 12)
                if (guess.words.isNotBlank()) Label(if (guess.visualAt != null) guess.words else "قرینهٔ صوتی · ${guess.words}", Mint, 12)
                if (guess.dwell > 0) Label("مکث ${fa((guess.dwell / 1000.0).toString().take(5))} ثانیه", Muted, 12)
                if (guess.stage in listOf(2, 4) && !guess.timed && !guess.manual) {
                    val title = if (guess.stage == 2) "رکوع" else "سجده"
                    Label("تأیید این گذار، مدت $title قبلی را به نمونه‌های زمان‌بندی اضافه می‌کند.", Muted, 11)
                }
                if (!active) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "درست بود", -1 to "خطا بود").forEach { (vote, title) ->
                        FilterChip(selected = run.votes[guess.elapsed.toString()] == vote,
                            onClick = { runCatching { traces.label(run, guess, vote) }.onSuccess { trace = it } },
                            label = { Label(title, Cream, 13) })
                    }
                }
            }
        } }
    }

    /** بررسی بی‌صدای نسخهٔ تازه هنگام باز شدن برنامه (حداکثر هر ۶ ساعت)؛ در صورت وجود، فایل هم از پیش دریافت و راستی‌آزمایی می‌شود. */
    private fun autoCheckUpdate() {
        val now = System.currentTimeMillis()
        if (updateBusy || active || now - preferences.getLong("update-checked-at", 0L) < 6 * 3600_000L) return
        updateBusy = true
        thread(name = "auto-app-update") {
            val found = runCatching { updater.latest() }
            runOnUiThread {
                updateBusy = false
                found.onSuccess { preferences.edit().putLong("update-checked-at", System.currentTimeMillis()).apply() }
                val update = found.getOrNull() ?: return@runOnUiThread
                availableUpdate = update
                updateStatus = "نسخهٔ ${fa(update.snapshot)} آمادهٔ دانلود است."
            }
            if (found.getOrNull() != null) {
                val file = runCatching { updater.download(found.getOrNull()!!) }.getOrNull()
                runOnUiThread { if (file != null) { downloadedUpdate = file; updateStatus = "نسخهٔ تازه دریافت و بررسی شد؛ آمادهٔ نصب است." } }
            }
        }
    }

    private fun checkUpdate() {
        updateBusy = true
        updateStatus = "در حال بررسی نسخهٔ تازه…"
        availableUpdate = null
        downloadedUpdate = null
        thread(name = "check-app-update") {
            val result = runCatching { updater.latest() }
            runOnUiThread {
                updateBusy = false
                result.onSuccess {
                    availableUpdate = it
                    updateStatus = if (it == null) "آخرین نسخه نصب است." else "نسخهٔ ${fa(it.snapshot)} آمادهٔ دانلود است."
                }.onFailure { updateStatus = (it as? UpdateException)?.let { e -> "بررسی نسخه ممکن نشد: ${e.reason}" }
                    ?: "بررسی نسخه ممکن نشد. اتصال اینترنت را بررسی کنید و دوباره بزنید." }
            }
        }
    }

    private fun installUpdate(file: java.io.File) {
        if (PrayerSession.view.value.active) {
            updateStatus = "نصب در حین نماز انجام نمی‌شود؛ پس از پایان جلسه دوباره بزنید."
            return
        }
        if (!file.isFile) {
            downloadedUpdate = null
            updateStatus = "فایل دریافتی پاک شده است؛ دوباره دریافت کنید."
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            updateStatus = "برای نصب، در صفحهٔ اندروید اجازهٔ نصب از رکعت‌شمار را بدهید."
            runCatching {
                updatePermission.launch(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:$packageName")))
            }.onFailure { updateStatus = "تنظیم اجازهٔ نصب روی این گوشی باز نشد." }
            return
        }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.exports", file)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            updateStatus = "برای ادامه، نصب نسخهٔ تازه را در اندروید تأیید کنید."
        }.onFailure { updateStatus = "نصب‌کنندهٔ اندروید باز نشد." }
    }

    private fun getUpdate(update: AvailableUpdate) {
        downloadedUpdate?.takeIf { it.isFile }?.let { installUpdate(it); return }
        updateBusy = true
        updateStatus = "در حال دریافت و بررسی فایل…"
        thread(name = "download-app-update") {
            val result = runCatching { updater.download(update) }
            runOnUiThread {
                updateBusy = false
                result.onSuccess {
                    downloadedUpdate = it
                    updateStatus = "فایل بررسی و آمادهٔ نصب شد."
                    if (!isFinishing && !isDestroyed && tab == 3 && !active) installUpdate(it)
                }.onFailure { updateStatus = (it as? UpdateException)?.let { e -> "دریافت یا تأیید فایل موفق نبود: ${e.reason}" }
                    ?: "دریافت فایل قطع شد. اتصال اینترنت را بررسی کنید و دوباره تلاش کنید." }
            }
        }
    }

    @Composable
    private fun UpdatePanel() {
        PanelCard {
            Label("به‌روزرسانی برنامه", Cream, 18, true)
            Label("نسخهٔ نصب‌شده ${fa(getString(R.string.snapshot_number))}", Muted, 13)
            OutlinedButton(onClick = ::checkUpdate, enabled = !updateBusy) { Label("بررسی نسخهٔ تازه", Gold, 14) }
            availableUpdate?.let { update ->
                Primary(if (downloadedUpdate == null) "دانلود و نصب نسخهٔ ${fa(update.snapshot)}" else "نصب به‌روزرسانی",
                    enabled = !updateBusy) { getUpdate(update) }
            }
            if (updateStatus.isNotBlank()) Label(updateStatus, Mint, 13)
        }
    }

    @Composable
    private fun Setup() {
        PanelCard { CompactSwitch() }
        FirstRakatSettings()
        FloorLimitsSettings()
        PanelCard {
            Label("تکبیر و تماس", Cream, 18, true)
            val take = remember(clipCount, sampleRevision, recordingWord) {
                clips.sample(PrayerWord.Takbir) ?: clips.input(Cue.Takbir) ?: bundledTakbir(this@MainActivity)
            }
            if (recording == null && recordingWord == null) TextButton(onClick = {
                if (soundGuide == null) soundGuide = MelodyPlayer(this@MainActivity)
                soundGuide?.play(take)
            }) { Label("شنیدن تکبیرِ گذار", Gold, 14) }
            if (takbirStatus.isNotBlank()) Label(takbirStatus, Muted, 13)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = quietCalls, modifier = Modifier.semantics {
                    contentDescription = "سکوت تماس"
                }, onCheckedChange = {
                    quietCalls = it
                    preferences.edit().putBoolean("quiet-calls", it).apply()
                })
                Label("تماس بی‌صدا و بدون لرزش در نماز", Cream, 13)
            }
            if (quietCalls && !quietGranted) {
                TextButton(onClick = {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                }) { Label("دادن دسترسی مزاحم نشوید", Gold, 14) }
                Label("تا دسترسی داده نشود، حالت تماس تغییر نمی‌کند.", Muted, 12)
            }
        }
        PanelCard {
            Label("قرار دادن گوشی کنار مهر", Cream, 17, true)
            val direction = selectedCity?.let {
                QiblaGeometry.bearing(it.latitude, it.longitude).toInt()
            }
            if (direction == null) Label("برای محاسبهٔ جهت قبله، شهر را در اوقات شرعی انتخاب کنید.", Muted, 13)
            else Label("قبلهٔ ${selectedCity?.name} · ${fa(direction)} درجه از شمال حقیقی", Mint, 14)
            Label("سرِ گوشی را رو به قبله بگذارید و راه میکروفن را باز بگذارید. گوشی کنار مهر باشد، بیرون از محل فشار پیشانی.", Muted, 13)
        }
        var showCities by remember { mutableStateOf(false) }
        var lastConnected by remember { mutableStateOf(audioManager.bluetoothOutputs()) }
        LaunchedEffect(Unit) {
            while (true) {
                lastConnected = audioManager.bluetoothOutputs()
                if (lastConnected.none { it.id == device }) { device = null; previewed = null }
                delay(1200)
            }
        }
        PanelCard {
            Label("اوقات شرعی آفلاین", Cream, 20, true)
            OutlinedButton(onClick = ::requestCity, enabled = !locating) {
                Label(if (locating) "در حال یافتن شهر…" else "تشخیص شهر با موقعیت گوشی", Gold, 14)
            }
            if (locationNote.isNotBlank()) Label(locationNote, Muted, 13)
            Box {
                OutlinedButton(onClick = { showCities = true }) {
                    Label(selectedCity?.name ?: "انتخاب شهر", Gold, 14)
                }
                DropdownMenu(expanded = showCities, onDismissRequest = { showCities = false }) {
                    prayerCities.forEachIndexed { index, choice ->
                        DropdownMenuItem(text = { Label(choice.name, Cream, 14) }, onClick = {
                            locator.cancel()
                            locating = false
                            locationNote = ""
                            gpsCity = null
                            clock = ZonedDateTime.now(prayerZone)
                            city = index
                            cityChosen = true
                            preferences.edit().putInt("city", index).remove("gps-city-name")
                                .remove("gps-lat").remove("gps-lon").apply()
                            showCities = false
                        })
                    }
                }
            }
            if (cityChosen) {
                val today = times
                Label("صبح ${fa(PrayerTimes.display(today.dawn))}   ظهر ${fa(PrayerTimes.display(today.noon))}   مغرب ${fa(PrayerTimes.display(today.sunset))}", Cream, 13)
                Label("اختلاف با تقویم مسجد · ${fa(offset)} دقیقه", Muted, 13)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (delta in listOf(-1, 1)) OutlinedButton(onClick = {
                        offset = (offset + delta).coerceIn(-30, 30)
                        preferences.edit().putInt("time-offset", offset).apply()
                    }) { Label(if (delta > 0) "+۱" else "−۱", Gold, 14) }
                }
                Label("زمان‌های محاسباتی را با تقویم مسجد تطبیق دهید.", Muted, 13)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = autoPrayer, onCheckedChange = {
                    autoPrayer = it
                    manualPrayer = false
                    preferences.edit().putBoolean("auto-prayer", it).apply()
                    if (it) prayer = suggestion
                })
                Label("پیش‌انتخاب نماز با ساعت گوشی", Cream, 13)
            }
        }
        PanelCard {
            Label("شیوهٔ جلسه", Cream, 18, true)
            SessionMode.entries.forEach { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == choice, onClick = {
                        mode = choice
                        preferences.edit().putBoolean("phone-cues", choice == SessionMode.Speaker).apply()
                    })
                    Label(choice.label, Cream, 14)
                }
            }
            Label("نافله همیشه بی‌صداست. آزمون خاموش فقط گزارش می‌دهد.", Muted, 13)
        }
        PanelCard {
            Label("نمونه‌های صوتی مکبّر", Cream, 18, true)
            Cue.entries.forEach { cue ->
                val pcm = remember(cue, clipCount, recording) { clips.input(cue) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(cue.label, Cream, 13, modifier = Modifier.weight(1f))
                    RecordControl(recording == cue, recording == null && recordingWord == null &&
                        voiceRecording == null && !previewBusy || recording == cue) {
                        if (recording == cue) stopVoice = true else captureCue(cue)
                    }
                    if (pcm != null) TextButton(enabled = recording == null && recordingWord == null, onClick = {
                        if (soundGuide == null) soundGuide = MelodyPlayer(this@MainActivity)
                        soundGuide?.play(pcm)
                    }) { Label("پخش", Mint, 13) }
                }
            }
            Label("${fa(clipCount)} از ۲ صدای پایه آماده است. صداهای هر حرکت اختیاری‌اند.", Muted, 13)
        }
        PanelCard {
            Label("بلندگوی بلوتوث", Cream, 18, true)
            if (lastConnected.isEmpty()) Label("بلندگو را از تنظیمات بلوتوث گوشی وصل کنید.", Muted, 13)
            lastConnected.forEach { candidate ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = device == candidate.id, onClick = {
                        device = candidate.id; previewed = null
                    }, enabled = !previewBusy)
                    Label(candidate.productName.toString(), Cream, 14)
                }
            }
            Primary(if (previewBusy) "در حال آزمایش خروجی" else "آزمایش خروجی بلوتوث",
                enabled = device != null && clipCount == 2 && !previewBusy && recording == null && recordingWord == null,
                action = ::previewSpeaker)
            val passed = preferences.contains("shadow-$pocket")
            Label(if (passed) "آزمون خاموش این جیب ثبت شده است."
                else "ابتدا آزمون خاموش را با همین جیب کامل کنید.", Muted, 13)
        }
        PanelCard {
            var showGuide by remember { mutableStateOf(false) }
            Label("الگوی صوتی و بازخورد", Cream, 18, true)
            VoiceMode.entries.forEach { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = voiceMode == choice, onClick = {
                        voiceMode = choice
                        preferences.edit().putString("voice-strategy", choice.name).apply()
                    })
                    Label(choice.title, Cream, 13)
                }
            }
            Label("نمونه‌های تشخیص صدای من", Cream, 17, true)
            Label("هر ذکر را مطابق عنوان بخوانید. «سبحان‌الله» را یک‌بار و «سه بار سبحان‌الله» را پیوسته ضبط کنید. نمونه‌ها روی گوشی می‌مانند.", Muted, 13)
            for (word in PrayerWord.samples) {
                val saved = remember(word, sampleRevision) { clips.sample(word) != null }
                OutlinedButton(onClick = { captureWord(word) },
                    enabled = recordingWord == null && recording == null && !previewBusy) {
                    Label(when {
                        recordingWord == word -> "در حال ضبط ${word.title}…"
                        saved -> "${word.title} · ضبط دوباره"
                        else -> "ضبط ${word.title}"
                    }, Gold, 14)
                }
            }
            Label("نشانه‌های ملودیک", Cream, 18, true)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = useVoice, onCheckedChange = {
                    useVoice = it
                    preferences.edit().putBoolean("lab-voice", it).apply()
                })
                Label("قرینهٔ صوتی در جیب", Cream, 14)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = hapticMoves, onCheckedChange = {
                    hapticMoves = it
                    preferences.edit().putBoolean("haptic-moves", it).apply()
                })
                Label("لرزش کوتاه برای حرکت‌های تشخیص‌داده‌شده", Cream, 13)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = poseBeep, onCheckedChange = {
                    poseBeep = it
                    preferences.edit().putBoolean("pose-beep", it).apply()
                })
                Label("بوق کوتاه پس از احراز هر موضع (قیام، رکوع، سجده، نشستن)", Cream, 13)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = beepEnabled, onCheckedChange = {
                    beepEnabled = it
                    preferences.edit().putBoolean("melody-enabled", it).apply()
                })
                Label("اعلان صوتی همراه شمارش", Cream, 14)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = sessionTakbir, onCheckedChange = {
                    sessionTakbir = it
                    preferences.edit().putBoolean("session-takbir", it).apply()
                })
                Label("پخش الله‌اکبر هنگام تغییر وضعیت", Cream, 13)
            }
            if (sessionTakbir) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(checked = takbirOnTiming, onCheckedChange = {
                        takbirOnTiming = it
                        preferences.edit().putBoolean("takbir-timed", it).apply()
                    })
                    Label("تکبیر در گذار تخمینی", Cream, 13)
                }
                Label("اگر تکبیر خودتان را ضبط کرده باشید، همان صدا پخش می‌شود.", Muted, 13)
            }
            Label("فقط از بلندگوی گوشی و در حالت شمارش. نافله و آزمون خاموش صدا ندارند.", Muted, 13)
            TextButton(onClick = { showGuide = !showGuide }) {
                Label(if (showGuide) "بستن راهنما" else "شنیدن نمونهٔ هر نشانه", Gold, 14)
            }
            if (showGuide) Melody.entries.forEach { tone ->
                OutlinedButton(onClick = {
                    if (soundGuide == null) soundGuide = MelodyPlayer(this@MainActivity)
                    soundGuide?.play(tone)
                }) { Label(tone.label, Gold, 13) }
            }
        }
        if (hasPrayerCamera()) PanelCard {
            Label("افزایش دقت به کمک دوربین جلو", Cream, 18, true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = cameraEnabled, onCheckedChange = {
                    cameraEnabled = it
                    preferences.edit().putBoolean("visual-enabled", it).apply()
                })
                Label("کمک به تشخیص هنگام نماز", Cream, 14)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = previewEnabled, enabled = cameraEnabled, onCheckedChange = {
                    previewEnabled = it
                    preferences.edit().putBoolean("visual-preview-v2", it).apply()
                })
                Label("نمایش تصویر حین نماز", Muted, 13)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = lockExposure, enabled = cameraEnabled, onCheckedChange = {
                    lockExposure = it
                    preferences.edit().putBoolean("camera-ae-lock", it).apply()
                })
                Label("قفل نوردهی (آزمایشی؛ پیش‌فرض خاموش = دیافراگم خودکار)", Muted, 13)
            }
            if (cameraEnabled) Label("گوشی را روی سطح ثابت، بین پا و مهر و با دوربین رو به بالا بگذارید. تصویر روی دستگاه پردازش می‌شود.", Muted, 13)
        }
        UpdatePanel()
        FeedbackPanel()
        if (notice.isNotBlank()) Label(notice, Gold, 14)
    }

    @Composable
    private fun FirstRakatSettings() {
        fun seconds(ms: Long) = String.format(Locale.ROOT, "%.2f", ms / 1000.0)
        val fields = remember { mutableStateMapOf<FirstInterval, String>().apply {
            for (part in FirstInterval.entries) put(part, seconds(part.load(preferences)))
        } }
        var expanded by remember { mutableStateOf(false) }
        var saved by remember { mutableStateOf(false) }
        var measuring by remember { mutableStateOf<FirstInterval?>(null) }
        var startAt by remember { mutableStateOf(0L) }
        var elapsed by remember { mutableStateOf(0L) }
        var measureStatus by remember { mutableStateOf("") }
        LaunchedEffect(measuring) {
            while (measuring != null) {
                elapsed = SystemClock.elapsedRealtime() - startAt
                delay(100)
            }
        }
        PanelCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Label("زمان‌بندی رکعت اول", Cream, 18, true)
                TextButton(enabled = measuring == null, onClick = { expanded = !expanded }) { Label(if (expanded) "بستن" else "ویرایش", Gold, 14) }
            }
            if (expanded) {
                Label("برای هر بخش «شروع» را بزنید، به روال معمول انجامش دهید و «توقف» را بزنید. زمان همان‌جا ذخیره می‌شود.", Muted, 13)
                for (part in FirstInterval.entries) {
                    val current = fields.getValue(part)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label(part.title, Cream, 14, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = current, onValueChange = { raw ->
                            if (raw.length <= 8) { fields[part] = raw; saved = false }
                        }, singleLine = true, modifier = Modifier.width(102.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            label = { Label("ثانیه", Muted, 11) }, isError = parseTiming(current) == null,
                            enabled = measuring == null)
                    }
                    val running = measuring == part
                    OutlinedButton(enabled = measuring == null || running, onClick = {
                        if (running) {
                            val duration = SystemClock.elapsedRealtime() - startAt
                            measuring = null
                            if (duration in 500L..180000L) {
                                fields[part] = seconds(duration)
                                preferences.edit().putLong(part.key, duration).apply()
                                measureStatus = "${part.title} · ${fa(seconds(duration))} ثانیه ذخیره شد."
                            } else measureStatus = "زمان خارج از محدوده بود. دوباره اندازه بگیرید."
                        } else {
                            measureStatus = ""
                            startAt = SystemClock.elapsedRealtime()
                            elapsed = 0L
                            measuring = part
                        }
                    }) { Label(if (running) "توقف اندازه‌گیری" else "شروع اندازه‌گیری", Gold, 13) }
                    if (running) Label("${fa(seconds(elapsed))} ثانیه", Mint, 13,
                        modifier = Modifier.clearAndSetSemantics { })
                }
                if (measureStatus.isNotBlank()) Label(measureStatus, Mint, 13)
                Label("مقدار ۴۲٫۲۹ ثانیه برای رسیدن به قیام رکعت دوم تخمینی است.", Muted, 12)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = measuring == null, onClick = {
                        for (part in FirstInterval.entries) fields[part] = seconds(part.defaultMs)
                        saved = false
                    }) { Label("اعداد مرجع", Gold, 13) }
                    Button(enabled = measuring == null && FirstInterval.entries.all { parseTiming(fields.getValue(it)) != null }, onClick = {
                        val edit = preferences.edit()
                        for (part in FirstInterval.entries) edit.putLong(part.key, requireNotNull(parseTiming(fields.getValue(part))))
                        edit.apply()
                        saved = true
                    }) { Label("ذخیره", Ink, 14, true) }
                }
                if (saved) Label("برای جلسهٔ بعد ذخیره شد.", Mint, 13)
            }
        }
    }

    @Composable
    private fun FloorLimitsSettings() {
        var expanded by remember { mutableStateOf(false) }
        val fields = remember { mutableStateMapOf<String, String>().apply {
            for (period in FloorPeriod.entries) for (key in listOf(period.minKey, period.maxKey)) {
                val value = preferences.getLong(key, 0)
                put(key, if (value > 0) (value / 1000.0).toString() else "")
            }
        } }
        PanelCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Label("حدود مکث روی زمین", Cream, 17, true)
                TextButton(onClick = { expanded = !expanded }) { Label(if (expanded) "بستن" else "ویرایش", Gold, 14) }
            }
            if (expanded) {
                Label("هر دو کادر خالی باشند، اپ بر اساس شواهد و زمان آموخته‌شده عمل می‌کند.", Muted, 12)
                for (period in FloorPeriod.entries) {
                    val minText = fields.getValue(period.minKey)
                    val maxText = fields.getValue(period.maxKey)
                    val low = parseTiming(minText)
                    val high = parseTiming(maxText)
                    val clear = minText.isBlank() && maxText.isBlank()
                    val valid = low != null && high != null && low <= 60000 && high in (low + 500)..120000
                    Label(period.interval.title, Cream, 14)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((key, title) in listOf(period.minKey to "حداقل ثانیه", period.maxKey to "حداکثر ثانیه")) {
                            OutlinedTextField(fields.getValue(key), { if (it.length <= 8) fields[key] = it },
                                Modifier.weight(1f), singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                label = { Label(title, Muted, 11) }, isError = !clear && !valid)
                        }
                    }
                    TextButton(enabled = clear || valid, onClick = {
                        val edit = preferences.edit()
                        if (clear) edit.remove(period.minKey).remove(period.maxKey)
                        else edit.putLong(period.minKey, requireNotNull(low)).putLong(period.maxKey, requireNotNull(high))
                        edit.apply()
                        notice = "حدود مکث برای نماز بعد ذخیره شد."
                    }) { Label("ذخیرهٔ حدود", Gold, 13) }
                }
            }
        }
    }

    private fun parseTiming(text: String): Long? {
        val normalized = text.trim().map { ch -> when (ch) {
            in '۰'..'۹' -> '0' + (ch - '۰')
            in '٠'..'٩' -> '0' + (ch - '٠')
            '٫', ',' -> '.'
            else -> ch
        } }.joinToString("")
        return normalized.toDoubleOrNull()?.takeIf { it in .5..180.0 }?.let { kotlin.math.round(it * 1000).toLong() }
    }

    @Composable
    private fun SessionSatisfaction(submit: (Int?, String) -> Boolean) {
        var score by remember { mutableIntStateOf(0) }
        var note by remember { mutableStateOf("") }
        var error by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { submit(null, "") }, title = { Label("این جلسه چطور بود؟", Cream, 20, true) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("رضایت از تشخیص · نسخهٔ ${fa(getString(R.string.snapshot_number))}", Muted, 13)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (value in 1..5) FilterChip(selected = score == value, onClick = { score = value },
                            modifier = Modifier.weight(1f), label = { Label(fa(value), Gold, 12) })
                    }
                    OutlinedTextField(value = note, onValueChange = { if (it.length <= 1400) note = it },
                        label = { Label("چه چیزی خوب کار نکرد؟", Muted, 13) }, minLines = 2)
                    if (error) Label("بازخورد ثبت نشد. دوباره امتحان کنید.", Gold, 13)
                }
            },
            confirmButton = { TextButton(enabled = score in 1..5, onClick = { error = !submit(score, note.trim()) }) {
                Label("ارسال بازخورد", Gold, 14, true)
            } },
            dismissButton = { TextButton(onClick = { submit(null, "") }) { Label("فعلاً نه", Muted, 14) } })
    }

    @Composable
    private fun FeedbackPanel() {
        LaunchedEffect(Unit) {
            while (true) {
                waitingFeedback = FeedbackOutbox.pending(this@MainActivity)
                delay(1800)
            }
        }
        PanelCard {
            Label("بازخورد و عیب‌یابی", Cream, 18, true)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = autoFeedback, onCheckedChange = {
                    autoFeedback = it
                    preferences.edit().putBoolean("feedback-auto-v2", it).apply()
                    if (!it) FeedbackOutbox.discardDiagnostics(this@MainActivity)
                })
                Label("ارسال خودکار گزارش فنی جلسه (برای بهبود تشخیص)", Cream, 13)
            }
            Label("پیش‌فرض روشن و هر زمان خاموش‌شدنی. فقط عددهای مشتق‌شده فرستاده می‌شود: تعداد رکعت، مدت، موضع‌های برآوردشده با زمانشان، ویژگی‌های عددیِ ماسک تصویر و شمار ضربه‌های صدا. هیچ عکس، ویدیو، صدا یا موقعیتی ارسال نمی‌شود.", Muted, 13)
            Label("رضایت از این نسخه", Cream, 14)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (score in 1..5) FilterChip(selected = rating == score, onClick = { rating = score },
                    modifier = Modifier.weight(1f), label = { Label(fa(score), Gold, 12) })
            }
            OutlinedTextField(value = feedbackText, onValueChange = { if (it.length <= 1400) feedbackText = it },
                label = { Label("چه چیزی را اصلاح کنیم؟", Muted, 13) }, modifier = Modifier.fillMaxWidth(),
                minLines = 2, maxLines = 5)
            Primary("ارسال بازخورد", enabled = rating in 1..5) {
                val queued = runCatching { FeedbackOutbox.manual(this@MainActivity, rating, feedbackText.trim()) }.isSuccess
                if (queued) {
                    rating = 0
                    feedbackText = ""
                    waitingFeedback = FeedbackOutbox.pending(this@MainActivity)
                }
                feedbackMessage = if (queued) "بازخورد در صف ارسال ثبت شد." else "بازخورد ثبت نشد. دوباره امتحان کنید."
            }
            if (feedbackMessage.isNotBlank()) Label(feedbackMessage, Mint, 13)
            if (waitingFeedback > 0) Label("${fa(waitingFeedback)} گزارش در صف شبکه", Muted, 13)
        }
    }

    private fun stopCameraTest() {
        poseCalibration = null
        testCamera?.stop()
        testCamera = null
        stopLabListening()
        lab.stop()
        labItems = lab.items()
        labLuma = null
        if (testFrame != null) testStatus = "آزمون متوقف شد"
        testFrame = null
    }

    private fun startCameraTest() {
        if (active || testCamera != null || !hasPrayerCamera()) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            testCameraPending = true
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        calibrationReady = PoseSamples(this).guided
        lab = PoseLab()
        labItems = emptyList()
        labLuma = null
        labCue = null
        labNote = ""
        labWord = ""
        testStatus = "در حال آماده‌سازی تطبیق تصویر…"
        lateinit var probe: PixelCamera
        probe = PixelCamera(this, true, { true }, { cue, bitmap, luma ->
            runOnUiThread {
                if (testCamera === probe && tab == 2 && !active) {
                    testFrame = bitmap
                    labCue = cue
                    labLuma = luma
                    if (poseCalibration != null) {
                        captureCalibrationFrame(cue.at, luma)
                        return@runOnUiThread
                    }
                    val pose = lab.add(cue, luma)
                    if (pose != null || cue.at - labUpdatedAt >= 500) {
                        labUpdatedAt = cue.at
                        labItems = lab.items()
                    }
                    if (pose != null && labPlayback && voiceRecording == null) {
                        clips.announcement(DetectionVoice.forPose(pose))?.let { pcm ->
                            if (soundGuide == null) soundGuide = MelodyPlayer(this)
                            labMuteUntil = SystemClock.elapsedRealtime() + pcm.size * 1000L / rate + 350
                            soundGuide?.play(pcm)
                        }
                    }
                    testStatus = "تطبیق الگوی تصویر · روی دستگاه"
                }
            }
        }, { message ->
            runOnUiThread {
                if (testCamera === probe) {
                    testStatus = message
                    if (message == PixelCamera.unavailable) {
                        stopCameraTest()
                        testStatus = "دوربین جلو باز نشد. دسترسی یا استفادهٔ برنامه‌های دیگر را بررسی کنید."
                    }
                }
            }
        }, lockExposure = lockExposure)
        testCamera = probe
        probe.start()
    }

    private fun startPoseCalibration(qunutOnly: Boolean = false) {
        if (testCamera == null || testFrame == null || calibrationSaving) return
        stopLabListening()
        poseStep = 0
        poseCountdown = 0
        labNote = ""
        poseCalibration = PoseCalibration(qunutOnly)
    }

    private fun calibrationTone(tone: Melody) {
        if (soundGuide == null) soundGuide = MelodyPlayer(this)
        soundGuide?.play(tone)
    }

    private fun captureCalibrationFrame(at: Long, luma: ByteArray) {
        val training = poseCalibration ?: return
        if (training.waiting) return
        training.offer(at, luma)
        if (!training.waiting) return
        // نمونه تا تأیید کاربر ذخیره نمی‌شود: تصویر نشان داده می‌شود و کاربر «تأیید» یا «تکرار» می‌زند.
        calibrationProposal = training.proposal?.get(1)
        calibrationWarning = training.warning()
        poseCountdown = 0
        calibrationTone(Melody.Sit)
    }

    private fun confirmCalibration() {
        val training = poseCalibration ?: return
        if (!training.waiting) return
        training.confirm()
        calibrationProposal = null
        calibrationWarning = ""
        poseStep = training.index
        poseCountdown = 0
        if (!training.complete) return
        poseCalibration = null
        calibrationProposal = null
        calibrationSaving = true
        labNote = "در حال بررسی تفاوت پنج نمونه…"
        val camera = testCamera
        val samples = training.frames()
        thread(name = "validate-pose-calibration") {
            val result = runCatching { PoseSamples(applicationContext).saveGuided(samples, training.qunutOnly) }
            runOnUiThread {
                calibrationSaving = false
                result.onSuccess { uncertain ->
                    if (uncertain == null || uncertain == CameraPose.Qunut) {
                        calibrationReady = true
                        if (testCamera === camera && camera != null) {
                            camera.refreshPatterns()
                            lab = PoseLab()
                            labItems = emptyList()
                            calibrationTone(Melody.Done)
                        }
                        labNote = when {
                            uncertain == CameraPose.Qunut && training.qunutOnly ->
                                "قنوت از موضع‌های دیگر جدا نشد. زاویهٔ گوشی را کمی مایل کنید و قنوت را دوباره بگیرید."
                            uncertain == CameraPose.Qunut ->
                                "چهار موضع اصلی ذخیره شد. قنوت را می‌توانید جداگانه دوباره بگیرید."
                            training.qunutOnly -> "نمونهٔ قنوت ذخیره شد."
                            else -> "پنج موضع ثبت شد. حالا با همین قاب حرکت‌ها را امتحان کنید."
                        }
                    } else {
                        labNote = "نمونهٔ ${uncertain.title} قابل تفکیک نبود. نمونه‌های قبلی حفظ شدند."
                    }
                }.onFailure { labNote = "ذخیرهٔ نمونه‌ها انجام نشد." }
            }
        }
    }

    @Composable
    private fun GuidedPosePanel() {
        val training = poseCalibration
        LaunchedEffect(training) {
            if (training == null) return@LaunchedEffect
            while (poseCalibration === training) {
                val now = SystemClock.elapsedRealtime()
                poseCountdown = if (training.armed) training.remaining(now).toInt() else 0
                if (training.expired(now)) {
                    training.retry()
                    poseCountdown = 0
                    labNote = "برای ${training.pose?.title.orEmpty()} تصویر ثابت کافی نبود. همین موضع را دوباره آماده کنید."
                }
                delay(100)
            }
        }
        val pose = training?.steps?.getOrNull(poseStep)
        if (training != null && pose != null) {
            Column(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(16.dp)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Label("${fa(poseStep + 1)} از ${fa(training.steps.size)}", Muted, 13)
                Label(pose.title, Mint, 34, true, Modifier.fillMaxWidth(), TextAlign.Center)
                val proposal = calibrationProposal
                if (training.waiting && proposal != null) {
                    Label("این تصویر برای ${pose.title} ثبت شود؟", Cream, 15, true)
                    Image(remember(proposal) { replayBitmap(proposal) }, contentDescription = "نمونهٔ گرفته‌شده",
                        modifier = Modifier.fillMaxWidth(.7f).aspectRatio(CameraReplay.width.toFloat() / CameraReplay.height)
                            .clip(RoundedCornerShape(10.dp)).border(1.dp, Line, RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Fit)
                    if (calibrationWarning.isNotBlank()) Label(calibrationWarning, Amber, 13)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Primary("تأیید و ادامه") { confirmCalibration() }
                        OutlinedButton(onClick = {
                            training.discard(); calibrationProposal = null; calibrationWarning = ""
                            labNote = "همان موضع را دوباره آماده کنید."
                        }) { Label("تکرار", Gold, 14) }
                    }
                } else if (!training.armed && poseCountdown == 0) {
                    if (labNote.isNotBlank()) Label(labNote, Muted, 13)
                    Primary("شروع شمارش معکوس · ${fa(training.preparationSeconds)} ثانیه") {
                        labNote = ""
                        training.arm(SystemClock.elapsedRealtime())
                        poseCountdown = training.preparationSeconds
                        calibrationTone(Melody.Begin)
                    }
                } else Label(if (poseCountdown > 0) "${fa(poseCountdown)} ثانیه تا ثبت" else "همین‌طور ثابت بمانید",
                    Amber, 18, true)
                TextButton(onClick = { poseCalibration = null; labNote = "نمونه‌گیری لغو شد." }) {
                    Label("لغو نمونه‌گیری", Gold, 13)
                }
            }
        } else {
            Label("ترتیب نمونه‌ها · قیام، رکوع، سجده، نشستن، قنوت", Muted, 12)
            Primary(if (calibrationReady) "تکرار نمونه‌گیری پنج موضع" else "نمونه‌گیری پنج موضع",
                enabled = !calibrationSaving) { startPoseCalibration() }
            if (calibrationReady) TextButton(enabled = !calibrationSaving, onClick = { startPoseCalibration(true) }) {
                Label("نمونه‌گیری فقط قنوت", Gold, 14)
            }
        }
    }

    private fun stopLabListening() {
        labAudio?.stop()
        labAudio = null
        labListening = false
    }

    private fun startLabListening() = withMicrophone {
        if (labListening || voiceRecording != null || recordingWord != null) return@withMicrophone
        val matcher = PersonalSpeech(clips)
        if (!matcher.ready) {
            labWord = "ابتدا دست‌کم یک ذکر را ضبط کنید."
            return@withMicrophone
        }
        stopMicrophone()
        labListening = true
        labWord = "یکی از ذکرهای ضبط‌شده را بگویید."
        lateinit var audio: AcousticEvidence
        audio = AcousticEvidence(segment = { utterance ->
            val match = matcher.match(utterance)
            if (match != null) runOnUiThread {
                if (labAudio === audio) labWord = "تطبیق شد · ${match.title}"
            }
        }, captureAllowed = { it >= labMuteUntil }) {}
        labAudio = audio
        audio.start()
    }

    private fun recordDetectionVoice(voice: DetectionVoice) = withMicrophone {
        if (voiceRecording != null || recording != null || recordingWord != null) return@withMicrophone
        stopLabListening()
        stopMicrophone()
        soundGuide?.stop()
        soundGuide = null
        stopVoice = false
        voiceRecording = voice
        voiceStatus = "در حال ضبط · جمله را بخوانید و «توقف» را بزنید."
        thread(name = "record-detection-announcement") {
            val pcm = runCatching { recordCue(5) { !stopVoice } }.getOrNull()
            val saved = pcm != null && runCatching { clips.saveAnnouncement(voice, pcm) }.isSuccess
            runOnUiThread {
                voiceRecording = null
                if (saved) voiceRevision++
                voiceStatus = if (saved) "ضبط ذخیره شد." else "جملهٔ واضحی ضبط نشد."
            }
        }
    }

    private fun saveLabSample(pose: CameraPose) {
        val luma = labLuma ?: return
        labSample = null
        val result = runCatching { PoseSamples(this).save(pose, luma) }
        labNote = if (result.isSuccess) "نمونهٔ ${pose.title} ثبت شد · از آزمون بعدی اعمال می‌شود."
            else "ثبت نمونه انجام نشد."
    }

    private fun exportLabMosaic() {
        val items = lab.items()
        if (labExporting || items.isEmpty()) return
        stopCameraTest()
        labExporting = true
        thread(name = "export-pose-mosaic") {
            val result = runCatching { PoseLab.writeMosaic(applicationContext, items) }
            runOnUiThread {
                labExporting = false
                result.onSuccess { pages ->
                    val uris = ArrayList(pages.map { androidx.core.content.FileProvider.getUriForFile(this,
                        "$packageName.exports", it) })
                    val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "image/png"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.single())
                        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    }
                    startActivity(Intent.createChooser(send, "ارسال یا ذخیرهٔ موزاییک"))
                }.onFailure { labNote = "ساخت فایل موزاییک ممکن نشد." }
            }
        }
    }

    @Composable
    private fun DetectionRecordings() {
        PanelCard {
            Label("صدای اعلام تشخیص", Cream, 18, true)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = labPlayback, onCheckedChange = { labPlayback = it })
                Label("پخش ضبط‌ها در آزمون", Cream, 13)
            }
            DetectionVoice.entries.forEach { voice ->
                val saved = remember(voice, voiceRevision) { clips.announcement(voice) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(voice.title, Cream, 12, modifier = Modifier.weight(1f))
                    TextButton(enabled = voiceRecording == null || voiceRecording == voice, onClick = {
                        if (voiceRecording == voice) stopVoice = true else recordDetectionVoice(voice)
                    }) { Label(if (voiceRecording == voice) "توقف" else "ضبط", Gold, 13) }
                    if (saved != null) TextButton(enabled = voiceRecording == null, onClick = {
                        if (soundGuide == null) soundGuide = MelodyPlayer(this@MainActivity)
                        labMuteUntil = SystemClock.elapsedRealtime() + saved.size * 1000L / rate + 350
                        soundGuide?.play(saved)
                    }) { Label("پخش", Mint, 13) }
                }
            }
            if (voiceStatus.isNotBlank()) Label(voiceStatus, Muted, 12)
        }
    }

    @Composable
    private fun RecordControl(running: Boolean, enabled: Boolean, action: () -> Unit) {
        IconButton(onClick = action, enabled = enabled, modifier = Modifier.semantics {
            contentDescription = if (running) "توقف ضبط" else "شروع ضبط"
        }) {
            Canvas(Modifier.size(21.dp)) {
                val ink = if (enabled) Red else Muted
                if (running) drawRoundRect(ink, cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                else drawCircle(ink)
            }
        }
    }

    @Composable
    private fun AudioSampleDialog() {
        fun dismiss() {
            if (recordingWord != null) stopVoice = true
            stopLabListening()
            showAudioSamples = false
        }
        val choices = listOf(PrayerWord.Recitation, PrayerWord.Takbir, PrayerWord.Rise, PrayerWord.Salam,
            PrayerWord.TasbihSequence, PrayerWord.Salawat, PrayerWord.Rising)
        AlertDialog(onDismissRequest = ::dismiss, title = { Label("نمونه‌گیری اذکار", Cream, 20, true) },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    choices.forEach { word ->
                        val ready = remember(word, sampleRevision) { clips.sample(word) != null }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                val name = when (word) {
                                    PrayerWord.Takbir -> "الله اکبر · تکبیرةالاحرام"
                                    PrayerWord.TasbihSequence -> "سبحان الله، سبحان الله، سبحان الله"
                                    else -> word.title
                                }
                                Label(name, Cream, 13)
                                if (ready) Label("نمونه آماده است", Muted, 11)
                            }
                            RecordControl(recordingWord == word, recordingWord == null || recordingWord == word) {
                                if (recordingWord == word) stopVoice = true else captureWord(word)
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = ::dismiss) { Label("بستن", Gold, 14) } },
            dismissButton = {
                Column {
                    TextButton(enabled = recordingWord == null, onClick = {
                        if (labListening) stopLabListening() else startLabListening()
                    }) { Label(if (labListening) "توقف آزمون صدا" else "آزمون ذکرهای ضبط‌شده", Gold, 13) }
                    if (takbirStatus.isNotBlank()) Label(takbirStatus, Mint, 12)
                    if (labWord.isNotBlank()) Label(labWord, Mint, 13)
                }
            })
    }

    @Composable
    private fun LogSourceIcon(camera: Boolean, color: Color) {
        Canvas(Modifier.size(14.dp).semantics {
            contentDescription = if (camera) "قرینهٔ دوربین" else "قرینهٔ میکروفن"
        }) {
            val d = size.width
            if (camera) {
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(d * .08f, d * .28f),
                    Size(d * .66f, d * .44f), androidx.compose.ui.geometry.CornerRadius(d * .12f))
                drawLine(color, androidx.compose.ui.geometry.Offset(d * .67f, d * .50f),
                    androidx.compose.ui.geometry.Offset(d * .89f, d * .50f), d * .25f)
            } else {
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(d * .36f, d * .05f),
                    Size(d * .28f, d * .56f), androidx.compose.ui.geometry.CornerRadius(d * .14f))
                drawArc(color, 0f, 180f, false, androidx.compose.ui.geometry.Offset(d * .21f, d * .26f),
                    Size(d * .58f, d * .50f), style = Stroke(d * .10f))
                drawLine(color, androidx.compose.ui.geometry.Offset(d * .5f, d * .73f),
                    androidx.compose.ui.geometry.Offset(d * .5f, d * .93f), d * .1f)
            }
        }
    }

    @Composable
    private fun CameraTestPanel() {
        var showSamples by remember { mutableStateOf(false) }
        PanelCard {
            Label("آزمون تصویری دوربین جلو", Cream, 19, true)
            Primary(if (testCamera == null) "نمایش تصویر دوربین جلو" else "توقف پیش‌نمایش") {
                if (testCamera == null) startCameraTest() else stopCameraTest()
            }
            if (testFrame != null) GuidedPosePanel()
            if (poseCalibration == null) TextButton(onClick = { showAudioSamples = true }) {
                Label("نمونه‌گیری صدا", Gold, 14, true)
            }
            testFrame?.takeIf { poseCalibration == null }?.let { frame ->
                val pose = labCue?.pose?.takeIf { (labCue?.stableFor ?: 0) >= 350 }
                Column(Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(16.dp)).padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(pose?.title ?: "نامطمئن", if (pose != null) Mint else Amber, 38, true,
                        Modifier.fillMaxWidth(), TextAlign.Center)
                    Label(labCue?.model.orEmpty(), Muted, 12)
                }
                FramedCamera(frame, Modifier.fillMaxWidth(.6f).align(Alignment.CenterHorizontally))
                Label("مربع روشن = ناحیه‌ای که به الگوریتم می‌رسد", Muted, 12)
                TextButton(onClick = { showSamples = true }) { Label("ثبت نمونهٔ موضع", Gold, 14) }
                if (showSamples) {
                    AlertDialog(onDismissRequest = { showSamples = false }, title = {
                        Label("موضع صحیح کدام است؟", Cream, 19, true)
                    }, text = {
                        Column {
                            CameraPose.entries.forEach { candidate ->
                                TextButton(onClick = {
                                    labSample = candidate
                                    showSamples = false
                                }) { Label(candidate.title, Gold, 15) }
                            }
                        }
                    }, confirmButton = { TextButton(onClick = { showSamples = false }) { Label("بستن", Muted, 13) } })
                }
                labSample?.let { wanted ->
                    OutlinedButton(onClick = { saveLabSample(wanted) }) {
                        Label("ثبت فریم فعلی · ${wanted.title}", Gold, 14, true)
                    }
                }
            }
            if (testStatus.isNotBlank()) Label(testStatus, Mint, 12)
            if (labItems.isNotEmpty()) {
                Label("مدت تشخیص‌ها", Cream, 15, true)
                labItems.groupBy { it.pose }.entries.forEach { (pose, items) ->
                    Label("$pose · ${fa(PoseLab.seconds(items.sumOf { it.dwell }))} ثانیه", Muted, 12)
                }
                TextButton(onClick = ::exportLabMosaic, enabled = !labExporting) {
                    Label(if (labExporting) "در حال ساخت…" else "دریافت موزاییک زیرنویس‌دار PNG", Gold, 14, true)
                }
            }
            if (labNote.isNotBlank()) Label(labNote, Mint, 12)
            if (calibrationReady && poseCalibration == null && !calibrationSaving) {
                TextButton(onClick = {
                    stopCameraTest()
                    autoPlacement = false
                    floor = true
                    cameraEnabled = true
                    preferences.edit().putBoolean("lab-auto-placement", false)
                        .putBoolean("lab-floor", true).putBoolean("visual-enabled", true).apply()
                    tab = 0
                    window.decorView.postDelayed({
                        if (tab == 0 && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
                            startSession(false)
                    }, 300)
                }) { Label("شروع نماز با همین قاب", Gold, 14, true) }
            }
        }
        PanelCard {
            Label("آزمون الگوی اذکار", Cream, 16, true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = voiceRecording == null && recordingWord == null,
                    onClick = { captureWord(PrayerWord.Takbir) }) {
                    Label(if (recordingWord == PrayerWord.Takbir) "در حال ضبط…" else "ضبط نمونهٔ تکبیر", Gold, 12)
                }
                OutlinedButton(enabled = voiceRecording == null && recordingWord == null, onClick = {
                    if (labListening) stopLabListening() else startLabListening()
                }) { Label(if (labListening) "توقف آزمون صدا" else "شروع آزمون صدا", Gold, 12) }
            }
            if (takbirStatus.isNotBlank()) Label(takbirStatus, Muted, 12)
            if (labWord.isNotBlank()) Label(labWord, Mint, 18, true)
        }
        DetectionRecordings()
    }

    @Composable
    private fun Sensors() {
        DisposableEffect(Unit) {
            startSensorPreview()
            onDispose {
                stopCameraTest()
                sensors.unregisterListener(this@MainActivity)
            }
        }
        if (hasPrayerCamera()) CameraTestPanel()
        PanelCard {
            Label("آزمایش حسگرها", Cream, 21, true)
            val readings = listOf(
                "جهت گوشی" to if (movement != null) "دریافت می‌شود" else "در انتظار داده",
                "ژیروسکوپ" to if (sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null) "در دسترس" else "موجود نیست",
                "مجاورت" to when (covered) { true -> "پوشیده"; false -> "آزاد"; null -> "نامشخص" },
                "نور محیط" to when (dark) { true -> "کم‌نور"; false -> "روشن"; null -> "نامشخص" },
                "میکروفن" to sound
            )
            readings.forEach { (name, reading) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Label(name, Cream, 15)
                    Label(reading, Mint, 13)
                }
            }
        }
        Primary(if (microphone) "توقف آزمایش میکروفن" else "آزمایش میکروفن") {
            if (microphone) stopMicrophone()
            else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startMicrophone()
            else withMicrophone(::startMicrophone)
        }
        Label("این آزمایش فقط سطح صدا را نشان می‌دهد. صدایی ذخیره نمی‌شود.", Muted, 13)
    }
}

@Composable
private fun LayoutDirectionTimeline(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) { content() }
    }
}

@Composable
private fun TimelineLane(name: String, ink: Color, begin: Long, end: Long,
    data: List<Evidence>, events: List<Guess>, value: (Evidence) -> Float?) {
    fun fraction(time: Long) = ((time - begin) / (end - begin).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    Label(name, ink, 12, modifier = Modifier.fillMaxWidth(), align = TextAlign.Right)
    BoxWithConstraints(Modifier.fillMaxWidth().height(54.dp).background(Ink, RoundedCornerShape(10.dp))) {
        Canvas(Modifier.matchParentSize()) {
            data.zipWithNext().forEach { (left, right) ->
                val l = value(left) ?: return@forEach
                val r = value(right) ?: return@forEach
                fun point(sample: Evidence, v: Float) = Offset(fraction(sample.elapsed) * size.width,
                    size.height * (.89f - .46f * v.coerceIn(0f, 1f)))
                drawLine(ink, point(left, l), point(right, r), 2f)
            }
            events.forEach { guess ->
                val x = fraction(guess.elapsed) * size.width
                drawLine(Cream.copy(alpha = .38f), Offset(x, 0f), Offset(x, size.height), 1.5f)
            }
        }
        val labels = listOf("قیام", "رکوع", "برخاستن", "سجده ۱", "نشستن", "سجده ۲", "تشهد", "قنوت", "تشهد دوم")
        val width = maxWidth
        events.forEachIndexed { i, guess ->
            val badgeWidth = 69.dp.coerceAtMost(width)
            val x = (width * fraction(guess.elapsed) - badgeWidth / 2).coerceIn(0.dp, width - badgeWidth)
            val seconds = guess.elapsed / 1000
            val time = "${seconds / 60}:${(seconds % 60).toString().padStart(2,'0')}"
            Label("${labels.getOrElse(guess.stage) { guess.name }} ${fa(time)}",
                if (guess.manual) Gold else Cream, 9, modifier = Modifier
                    .offset(x, if (i % 2 == 0) 1.dp else 21.dp).width(badgeWidth)
                    .background(Panel, RoundedCornerShape(50)).border(1.dp, Line, RoundedCornerShape(50)),
                align = TextAlign.Center)
        }
    }
}

@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Panel, Panel.copy(alpha = .86f).compositeOver(Ink))), corners)
        .border(1.dp, Brush.verticalGradient(listOf(Gold.copy(alpha = .38f), Line, Line.copy(alpha = .6f))), corners)
        .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Primary(title: String, enabled: Boolean = true, action: () -> Unit) {
    Button(onClick = action, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 53.dp)
            .background(if (enabled) Brush.horizontalGradient(listOf(Gold, GoldLight, Gold)) else Brush.horizontalGradient(listOf(Line, Line)),
                RoundedCornerShape(18.dp)),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Ink,
            disabledContainerColor = Color.Transparent),
        shape = RoundedCornerShape(18.dp)) {
        Label(title, if (enabled) Ink else Muted, 15, true)
    }
}

@Composable
private fun Label(text: String, color: Color, size: Int, bold: Boolean = false,
    modifier: Modifier = Modifier, align: TextAlign? = null) {
    Text(text, modifier, color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = Sahel, textAlign = align, lineHeight = (size + 8).sp)
}

private fun fa(n: Int) = fa(n.toString())

private fun fa(value: String) = value.map { if (it in '0'..'9') "۰۱۲۳۴۵۶۷۸۹"[it - '0'] else it }.joinToString("")

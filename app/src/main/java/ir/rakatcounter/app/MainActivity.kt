package ir.rakatcounter.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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

private val Ink = Color(0xFF101716)
private val Panel = Color(0xFF192825)
private val Line = Color(0xFF2D4540)
private val Cream = Color(0xFFF4EFE0)
private val Gold = Color(0xFFE9CA87)
private val Muted = Color(0xFFAFC3BA)
private val Mint = Color(0xFFA9DABC)
private val Sahel = FontFamily(Font(R.font.sahel), Font(R.font.sahel_bold, FontWeight.Bold))
private val corners = RoundedCornerShape(26.dp)
private val prayers = linkedMapOf("صبح" to 2, "ظهر" to 4, "عصر" to 4,
    "مغرب" to 3, "عشا" to 4, "نافله" to 2)
private val places = listOf("جیب شلوار", "جیب پیراهن", "جیب عبا")
private val calibrationOrder = listOf(Pose.Standing, Pose.Bowing, Pose.Seated, Pose.Prostrating)

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var sensors: SensorManager
    private val preferences by lazy { getSharedPreferences("prayer", Context.MODE_PRIVATE) }
    private var tab by mutableIntStateOf(0)
    private var prayer by mutableStateOf("ظهر")
    private var pocket by mutableStateOf(places.first())
    private var captureStep by mutableIntStateOf(-1)
    private var movement by mutableStateOf<Motion?>(null)
    private var rotation = 0f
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
    private val samples = mutableStateMapOf<Pose, Motion>()
    private var expected by mutableStateOf("")
    private var status by mutableStateOf("")
    private var mode by mutableStateOf(SessionMode.Silent)
    private var city by mutableIntStateOf(0)
    private var offset by mutableIntStateOf(0)
    private var cityChosen by mutableStateOf(false)
    private var clock by mutableStateOf(ZonedDateTime.now(iranZone))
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
    private val times get() = PrayerTimes.calculate(clock, prayerCities[city], offset)
    private val suggestion get() = if (!cityChosen) null else times.advise(
        clock.hour * 60 + clock.minute,
        preferences.getStringSet("done-${clock.toLocalDate()}", emptySet()).orEmpty()
    )
    private var demoIndex = 0
    private var captureUntil by mutableLongStateOf(0L)
    private val captureSamples = mutableListOf<Motion>()
    @Volatile private var recorder: AudioRecord? = null
    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val action = audioAction
        audioAction = null
        if (it) action?.invoke() else { sound = "مجوز داده نشد"; notice = "برای این قابلیت، مجوز میکروفن لازم است." }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val continuation = startAfterNotification
        startAfterNotification = null
        continuation?.invoke()
    }
    private val goal get() = prayers.getValue(prayer)
    private val calibrated get() = samples.size == calibrationOrder.size

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        sensors = getSystemService(SensorManager::class.java)
        loadProfile(preferences.getString("selected-pocket", null)?.takeIf { it in places } ?: places.first())
        city = preferences.getInt("city", 0).coerceIn(prayerCities.indices)
        cityChosen = preferences.contains("city")
        offset = preferences.getInt("time-offset", 0).coerceIn(-30, 30)
        refreshClips()
        beepEnabled = preferences.getBoolean("melody-enabled", true)
        autoFeedback = preferences.getBoolean("feedback-auto", false)
        autoPrayer = preferences.getBoolean("auto-prayer", false)
        runCatching { FeedbackOutbox.schedule(this) }
        if (autoPrayer) suggestion?.let { prayer = it }
        setContent {
            LaunchedEffect(Unit) {
                PrayerSession.view.collect { session ->
                    if (session.prayer.isNotBlank() && !demo) {
                        active = session.active
                        prayer = session.prayer
                        completed = session.completed
                        position = session.position
                        expected = session.expected
                        status = session.output
                        log.clear()
                        log.addAll(session.history)
                    }
                }
            }
            LaunchedEffect(Unit) {
                while (true) {
                    clock = ZonedDateTime.now(iranZone)
                    delay(15_000)
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Gold, onPrimary = Ink,
                    surface = Panel, onSurface = Cream, background = Ink, onBackground = Cream),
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
        val motionSensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        motionSensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        listOf(Sensor.TYPE_GYROSCOPE, Sensor.TYPE_PROXIMITY, Sensor.TYPE_LIGHT).forEach { type ->
            sensors.getDefaultSensor(type)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }
    }

    override fun onPause() {
        sensors.unregisterListener(this)
        movement = null
        captureUntil = 0
        captureSamples.clear()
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
            Sensor.TYPE_GYROSCOPE -> rotation = sqrt(values[0]*values[0] + values[1]*values[1] + values[2]*values[2])
            Sensor.TYPE_PROXIMITY -> covered = values[0] < event.sensor.maximumRange
            Sensor.TYPE_LIGHT -> dark = values[0] < 10f
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                val old = movement
                val vector = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER && old != null) {
                    Motion(old.x * .88f + values[0] * .12f, old.y * .88f + values[1] * .12f,
                        old.z * .88f + values[2] * .12f)
                } else Motion(values[0], values[1], values[2])
                movement = vector
                val time = event.timestamp / 1_000_000
                updateCalibration(vector, time)
            }
        }
    }

    private fun updateCalibration(vector: Motion, time: Long) {
        if (captureUntil == 0L || captureStep !in calibrationOrder.indices) return
        if (captureUntil == -1L) captureUntil = time + 4200L
        if (time >= captureUntil - 850 && rotation < .35f) captureSamples.add(vector)
        if (time < captureUntil) return
        captureUntil = 0
        if (captureSamples.size < 4) {
            notice = "گوشی را ثابت نگه دارید و دوباره نمونه بگیرید."
            return
        }
        val average = Motion(captureSamples.map { it.x }.average().toFloat(),
            captureSamples.map { it.y }.average().toFloat(), captureSamples.map { it.z }.average().toFloat())
        if (captureSamples.any { it.angle(average) > 12 } ||
            samples.values.any { it.angle(average) < 20 }) {
            notice = "این نمونه با حالت قبلی نزدیک است. جای گوشی را ثابت کنید و دوباره نمونه بگیرید."
            return
        }
        samples[calibrationOrder[captureStep++]] = average
        notice = if (calibrated) "پروفایل ذخیره شد." else ""
        if (calibrated) {
            preferences.edit().remove("shadow-$pocket").putString(pocket, calibrationOrder.joinToString(";") {
                val v = samples.getValue(it)
                "${v.x},${v.y},${v.z}"
            }).apply()
            captureStep = -1
        }
    }

    private fun loadProfile(place: String) {
        pocket = place
        preferences.edit().putString("selected-pocket", place).apply()
        samples.clear()
        captureStep = -1
        captureUntil = 0
        notice = ""
        preferences.getString(place, null)?.split(";")?.zip(calibrationOrder)?.forEach { (raw, pose) ->
            val coordinates = raw.split(",").mapNotNull { it.toFloatOrNull() }
            if (coordinates.size == 3) samples[pose] = Motion(coordinates[0], coordinates[1], coordinates[2])
        }
    }

    private fun withMicrophone(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else {
            audioAction = action
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startSession(practice: Boolean) {
        if (active || PrayerSession.pending != null) return
        if (!practice && !calibrated) {
            tab = 1
            notice = "برای شمارش با حسگر، ابتدا محل قرارگیری گوشی را کالیبره کنید."
            return
        }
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
            clock = ZonedDateTime.now(iranZone)
            val recommended = suggestion
            if (recommended == null) {
                position = "زمان نماز روشن نیست. نام نماز را انتخاب کنید."
                return
            }
            prayer = recommended
        }
        val selected = if (prayer == "نافله") SessionMode.Silent else mode
        if (selected == SessionMode.Bluetooth && !readyForBluetooth()) {
            tab = 3
            notice = "ابتدا آزمون خاموش را با همین جیب کامل کنید و صدای بلندگوی بلوتوث را بیازمایید."
            return
        }
        val begin = {
            stopMicrophone()
            demo = false
            PrayerSession.pending = SessionRequest(prayer, goal, pocket, samples.toMap(), selected, device,
                selected != SessionMode.Silent && clips.ready())
            try {
                startForegroundService(Intent(this, PrayerSession::class.java))
                manualPrayer = false
            } catch (_: IllegalStateException) {
                PrayerSession.pending = null
                position = "جلسه آغاز نشد. دوباره از صفحهٔ شمارش امتحان کنید."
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
        if (selected != SessionMode.Silent && clips.ready()) withMicrophone(prepare) else prepare()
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

    private fun refreshClips() { clipCount = Cue.entries.count { clips.input(it) != null } }

    private fun readyForBluetooth(): Boolean {
        val now = System.currentTimeMillis()
        val validation = preferences.getLong("shadow-$pocket", 0)
        return clipCount == 2 && device != null && device == previewed &&
            SystemClock.elapsedRealtime() - previewAt < 10 * 60 * 1000 &&
            now - validation in 0..(7 * 24 * 60 * 60 * 1000L) &&
            audioManager.bluetoothOutputs().any { it.id == device }
    }

    private fun captureCue(cue: Cue) {
        withMicrophone {
            if (recording != null || previewBusy) return@withMicrophone
            stopMicrophone()
            recording = cue
            notice = "ذکر را واضح بگویید. سه ثانیه فرصت دارید."
            thread(name = "record-cue") {
                val sample = runCatching { recordCue() }.getOrNull()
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

    @Composable
    private fun Screen() {
        BackHandler(tab != 0 && !active) { if (microphone) stopMicrophone(); tab = 0 }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF172A25), Ink, Ink)))) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().widthIn(max = 620.dp)
                .align(Alignment.TopCenter).padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(Panel, CircleShape).border(1.dp, Line, CircleShape),
                        contentAlignment = Alignment.Center) { Label("◈", Gold, 25) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Label("رکعت‌شمار", Cream, 23, true)
                        Label("همراه نماز و تمرین", Muted, 13)
                    }
                    Surface(shape = CircleShape, color = Panel) {
                        Label("نسخهٔ ${fa(getString(R.string.snapshot_number))}", Gold, 12, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    when (tab) {
                        0 -> Counter()
                        1 -> Calibration()
                        2 -> Sensors()
                        else -> Setup()
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).background(Panel, corners).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("شمارش", "کالیبراسیون", "حسگرها", "تنظیمات").forEachIndexed { index, title ->
                        TextButton(modifier = Modifier.weight(1f), enabled = !active || index == 0,
                            colors = ButtonDefaults.textButtonColors(containerColor = if (tab == index) Line else Color.Transparent),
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
    private fun Counter() {
        PanelCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label(if (active && demo) "تمرین دستی" else "نماز $prayer", Cream, 18, true)
                Label(if (active && !demo) "● جلسهٔ فعال" else "● آماده", Mint, 12)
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
                    drawCircle(Color(0xFF263B34), radius = size.width * .41f, style = Stroke(1.dp.toPx()))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(fa(completed), Cream, 49, true)
                    Label("از ${fa(goal)} رکعت", Muted, 14)
                }
            }
            Label(position, Gold, 15, true,
                Modifier.fillMaxWidth(), TextAlign.Center)
        }
        if (!active) {
            PanelCard {
                Label("انتخاب نماز", Cream, 16, true)
                prayers.keys.chunked(3).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (name in group) FilterChip(selected = name == prayer, modifier = Modifier.weight(1f),
                            onClick = {
                                manualPrayer = true
                                if (prayer != name) { prayer = name; completed = 0; position = "آماده"; log.clear() }
                            }, label = { Label(name, if (name == prayer) Gold else Cream, 13) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Line))
                    }
                }
            }
            Primary("شروع شمارش با حسگر") { startSession(false) }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { startSession(true) }) {
                Label("تمرین بدون حسگر", Gold, 14)
            }
            suggestion?.let { advised ->
                TextButton(onClick = { manualPrayer = true; prayer = advised; completed = 0; position = "آماده"; log.clear() }) {
                    Label("پیشنهاد اوقات شرعی · $advised", Gold, 13)
                }
            }
            if (preferences.contains("last-report")) {
                TextButton(onClick = ::shareReport) { Label("اشتراک گزارش آخرین جلسه", Gold, 13) }
            }
        } else {
            if (demo) Primary("حرکت بعدی") { nextDemo() }
            else {
                Label("در انتظار $expected", Muted, 14)
                if (status.isNotBlank()) Label(status, Mint, 13)
                if (mode == SessionMode.Bluetooth) {
                    OutlinedButton(onClick = { command(PrayerSession.MUTE) }) { Label("قطع صدای مکبّر", Gold, 14) }
                }
            }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { finishSession() }) {
                Label("پایان جلسه", Gold, 14)
            }
        }
        if (log.isNotEmpty()) PanelCard {
            Label("آخرین حرکت‌ها", Cream, 16, true)
            log.take(6).forEach { Label(it, Muted, 14) }
        }
    }

    @Composable
    private fun Calibration() {
        PanelCard {
            Label("جای گوشی", Cream, 21, true)
            Label("گوشی را در همان جهت و همان جیبی بگذارید که هنگام نماز استفاده می‌کنید.", Muted, 14)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                places.forEach { place ->
                    FilterChip(selected = pocket == place, onClick = { if (pocket != place) loadProfile(place) },
                        label = { Label(place, if (pocket == place) Gold else Cream, 11) })
                }
            }
        }
        PanelCard {
            Label("نمونه‌های حرکت", Cream, 17, true)
            calibrationOrder.forEach { pose ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Label(pose.title, Cream, 15)
                    Label(if (pose in samples) "ثبت شد" else "در انتظار نمونه", if (pose in samples) Mint else Muted, 13)
                }
            }
        }
        if (notice.isNotBlank()) Label(notice, Gold, 14)
        if (captureStep in calibrationOrder.indices) {
            Label("پس از لمس دکمه چهار ثانیه فرصت دارید تا در حالت موردنظر ثابت شوید.", Muted, 14)
            Primary(if (captureUntil != 0L) "در حال نمونه‌گیری" else "ثبت ${calibrationOrder[captureStep].title}",
                enabled = captureUntil == 0L && movement != null) {
                captureSamples.clear()
                captureUntil = -1L
                notice = ""
            }
            OutlinedButton(onClick = { loadProfile(pocket) }) { Label("انصراف", Gold, 14) }
        } else Primary(if (calibrated) "کالیبراسیون دوباره" else "شروع کالیبراسیون", movement != null) {
            samples.clear()
            captureStep = 0
            notice = ""
        }
    }

    @Composable
    private fun Setup() {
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
            Box {
                OutlinedButton(onClick = { showCities = true }) {
                    Label(if (cityChosen) prayerCities[city].name else "انتخاب شهر", Gold, 14)
                }
                DropdownMenu(expanded = showCities, onDismissRequest = { showCities = false }) {
                    prayerCities.forEachIndexed { index, choice ->
                        DropdownMenuItem(text = { Label(choice.name, Cream, 14) }, onClick = {
                            city = index
                            cityChosen = true
                            preferences.edit().putInt("city", index).apply()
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(checked = autoPrayer, onCheckedChange = {
                        autoPrayer = it
                        manualPrayer = false
                        preferences.edit().putBoolean("auto-prayer", it).apply()
                    })
                    Label("انتخاب خودکار در زمان معتبر", Cream, 13)
                }
                Label("زمان‌های محاسباتی را با تقویم محل تطبیق دهید. برای ظهر، پیشنهاد خودکار تا ۳۰ دقیقه پس از اذان فعال است.", Muted, 13)
            }
        }
        PanelCard {
            Label("شیوهٔ جلسه", Cream, 18, true)
            SessionMode.entries.forEach { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == choice, onClick = { mode = choice })
                    Label(choice.label, Cream, 14)
                }
            }
            Label("نافله همیشه بی‌صداست. آزمون خاموش فقط گزارش می‌دهد.", Muted, 13)
        }
        PanelCard {
            Label("نمونه‌های صوتی مکبّر", Cream, 18, true)
            Cue.entries.forEach { cue ->
                OutlinedButton(onClick = { captureCue(cue) }, enabled = recording == null && !previewBusy) {
                    Label(if (recording == cue) "در حال ضبط…" else "ضبط ${cue.label}", Gold, 14)
                }
            }
            Label("${fa(clipCount)} از ۲ نمونه ذخیره شده در گوشی", Muted, 13)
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
                enabled = device != null && clipCount == 2 && !previewBusy && recording == null,
                action = ::previewSpeaker)
            val passed = preferences.contains("shadow-$pocket")
            Label(if (passed) "آزمون خاموش این جیب ثبت شده است."
                else "ابتدا آزمون خاموش را با همین جیب کامل کنید.", Muted, 13)
        }
        PanelCard {
            var showGuide by remember { mutableStateOf(false) }
            Label("نشانه‌های ملودیک", Cream, 18, true)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = beepEnabled, onCheckedChange = {
                    beepEnabled = it
                    preferences.edit().putBoolean("melody-enabled", it).apply()
                })
                Label("بیپ همراه شمارش", Cream, 14)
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
        FeedbackPanel()
        if (notice.isNotBlank()) Label(notice, Gold, 14)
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
                    preferences.edit().putBoolean("feedback-auto", it).apply()
                    if (!it) FeedbackOutbox.discardDiagnostics(this@MainActivity)
                })
                Label("ارسال خودکار گزارش فنی جلسه", Cream, 13)
            }
            Label("اختیاری. تعداد رکعت، مدت جلسه، شمار رویدادها، مدل گوشی و نسخهٔ اندروید فرستاده می‌شود. صدا، موقعیت و دادهٔ خام حسگر ارسال نمی‌شود.", Muted, 13)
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

    @Composable
    private fun Sensors() {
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
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Panel, corners).border(1.dp, Line, corners).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Primary(title: String, enabled: Boolean = true, action: () -> Unit) {
    Button(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink),
        shape = RoundedCornerShape(16.dp)) {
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

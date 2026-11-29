package ir.rakatcounter.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.view.WindowManager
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
    private var engine: PrayerEngine? = null
    private var demoIndex = 0
    private var captureUntil by mutableLongStateOf(0L)
    private val captureSamples = mutableListOf<Motion>()
    @Volatile private var recorder: AudioRecord? = null
    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startMicrophone() else sound = "مجوز داده نشد"
    }
    private val goal get() = prayers.getValue(prayer)
    private val calibrated get() = samples.size == calibrationOrder.size

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        sensors = getSystemService(SensorManager::class.java)
        loadProfile(places.first())
        setContent {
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
        if (active) finishSession()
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
                val tracker = engine ?: return
                tracker.accept(vector, rotation, time)?.let { pose ->
                    position = pose.title
                    completed = tracker.completed
                    addLog(pose.title)
                    if (tracker.finished) finishSession()
                }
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
            preferences.edit().putString(pocket, calibrationOrder.joinToString(";") {
                val v = samples.getValue(it)
                "${v.x},${v.y},${v.z}"
            }).apply()
            captureStep = -1
        }
    }

    private fun loadProfile(place: String) {
        pocket = place
        samples.clear()
        captureStep = -1
        captureUntil = 0
        notice = ""
        preferences.getString(place, null)?.split(";")?.zip(calibrationOrder)?.forEach { (raw, pose) ->
            val coordinates = raw.split(",").mapNotNull { it.toFloatOrNull() }
            if (coordinates.size == 3) samples[pose] = Motion(coordinates[0], coordinates[1], coordinates[2])
        }
    }

    private fun startSession(practice: Boolean) {
        if (!practice && !calibrated) {
            tab = 1
            notice = "برای شمارش با حسگر، ابتدا محل قرارگیری گوشی را کالیبره کنید."
            return
        }
        completed = 0
        demoIndex = 0
        log.clear()
        demo = practice
        active = true
        position = "قیام"
        engine = if (practice) null else PrayerEngine(samples.toMap(), goal)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun finishSession() {
        engine = null
        active = false
        position = if (completed == goal) "جلسه کامل شد" else "جلسه پایان یافت"
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
                        else -> Sensors()
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).background(Panel, corners).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("شمارش", "کالیبراسیون", "حسگرها").forEachIndexed { index, title ->
                        TextButton(modifier = Modifier.weight(1f), enabled = !active || index == 0,
                            colors = ButtonDefaults.textButtonColors(containerColor = if (tab == index) Line else Color.Transparent),
                            onClick = {
                                if (tab == 2 && index != 2) stopMicrophone()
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
                Label("●  حالت بی‌صدا", Mint, 12)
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
        } else {
            if (demo) Primary("حرکت بعدی") { nextDemo() }
            else Label("در انتظار ${engine?.next?.title.orEmpty()}", Muted, 14)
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
            else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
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

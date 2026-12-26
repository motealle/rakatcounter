package ir.rakatcounter.app

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Ink = Color(0xFF0E1726)
private val Panel = Color(0xFF172338)
private val Line = Color(0xFF2A3A55)
private val Teal = Color(0xFF5EC8B8)
private val Sand = Color(0xFFE9D9B4)
private val Soft = Color(0xFF9FB0C8)
private val Warn = Color(0xFFF0A35E)

private val Sahel = FontFamily(Font(R.font.sahel), Font(R.font.sahel_bold, FontWeight.Bold))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        val snapshot = getString(R.string.snapshot_number).toInt()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Teal, onPrimary = Ink, background = Ink, surface = Panel),
                typography = MaterialTheme.typography.copy(
                    bodyLarge = TextStyle(fontFamily = Sahel, fontSize = 16.sp),
                    labelLarge = TextStyle(fontFamily = Sahel, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                ),
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    App(store, snapshot)
                }
            }
        }
    }
}

@Composable
private fun T(
    text: String, size: Int = 16, color: Color = Sand, bold: Boolean = false,
    align: TextAlign = TextAlign.Start, modifier: Modifier = Modifier,
) = Text(
    text, modifier, color = color, fontSize = size.sp, fontFamily = Sahel, textAlign = align,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, lineHeight = (size * 1.5).sp,
)

@Composable
private fun App(store: Store, snapshot: Int) {
    var prayer by rememberSaveable { mutableStateOf<String?>(null) }
    var total by rememberSaveable { mutableIntStateOf(0) }
    var newer by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { Updates.check(snapshot) { newer = it } }
    Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding()) {
        val name = prayer
        if (name == null) Home(store, snapshot, newer) { p -> prayer = p.name; total = p.rakats }
        else Session(store, Prayer(name, total)) { prayer = null }
    }
}

@Composable
private fun Home(store: Store, snapshot: Int, newer: Int, start: (Prayer) -> Unit) {
    val context = LocalContext.current
    var custom by rememberSaveable { mutableIntStateOf(2) }
    var vibrate by remember { mutableStateOf(store.vibrate) }
    var sound by remember { mutableStateOf(store.sound) }
    var auto by remember { mutableStateOf(store.auto) }
    var dim by remember { mutableStateOf(store.dim) }
    val hasSensor = remember { proximity(context) != null }
    val history = remember { store.history() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("رکعت‌شمار", 30, bold = true)
            Spacer(Modifier.width(10.dp))
            T("نسخهٔ ${snapshot.fa()}", 13, Soft)
        }
        T("نماز را انتخاب کنید، گوشی را رو به بالا درست جلوی مهر بگذارید و شروع کنید. هر بار که در سجده سرتان روی گوشی بیاید، یک سجده شمرده می‌شود.", 14, Soft)
        if (newer > 0) {
            Spacer(Modifier.height(12.dp))
            Card(Modifier.clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.APK))) }) {
                T("نسخهٔ ${newer.fa()} آماده است · برای دریافت بزنید", 15, Teal, bold = true)
            }
        }
        Spacer(Modifier.height(18.dp))
        PRESETS.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { p ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Panel)
                            .border(1.dp, Line, RoundedCornerShape(18.dp)).clickable { start(p) }
                            .padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        T(p.name, 20, bold = true)
                        T("${p.rakats.fa()} رکعت", 13, Soft)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("نماز دیگر", 16, modifier = Modifier.weight(1f))
                (1..4).forEach { n ->
                    Box(
                        Modifier.padding(start = 6.dp).size(40.dp).clip(CircleShape)
                            .background(if (n == custom) Teal else Ink).clickable { custom = n },
                        contentAlignment = Alignment.Center,
                    ) { T(n.fa(), 16, if (n == custom) Ink else Sand, bold = true) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Button({ start(Prayer("نماز ${custom.fa()} رکعتی", custom)) }, Modifier.fillMaxWidth()) {
                Text("شروع نماز ${custom.fa()} رکعتی")
            }
        }
        Spacer(Modifier.height(18.dp))
        T("تنظیمات", 18, bold = true)
        Card {
            Toggle("شمارش خودکار با حسگر نزدیکی", if (hasSensor) "سر در سجده روی گوشی ← یک سجده" else "این گوشی حسگر نزدیکی ندارد؛ با لمس بشمارید", auto && hasSensor, hasSensor) { auto = it; store.auto = it }
            Toggle("لرزش", "کوتاه برای سجده، دوتایی برای رکعت، بلند برای پایان", vibrate) { vibrate = it; store.vibrate = it }
            Toggle("صدای آرام", "یک بوق کوتاه همراه لرزش", sound) { sound = it; store.sound = it }
            Toggle("صفحهٔ کم‌نور در نماز", "صفحه روشن می‌ماند ولی کم‌نور", dim) { dim = it; store.dim = it }
        }
        if (history.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            T("نمازهای اخیر", 18, bold = true)
            Card {
                val fmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
                history.forEach { e ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        T(e.name, 15, modifier = Modifier.weight(1f))
                        T(if (e.done >= e.total) "کامل · ${e.total.fa()} رکعت" else "${e.done.fa()} از ${e.total.fa()} رکعت", 14, if (e.done >= e.total) Teal else Warn)
                        Spacer(Modifier.width(10.dp))
                        T(fmt.format(Date(e.at)).let { s -> s.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("") }, 14, Soft)
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        T("شمارش فقط کمک است؛ اگر شک کردید، به حکم شک عمل کنید نه به عدد صفحه.", 12, Soft)
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(18.dp)).background(Panel)
            .border(1.dp, Line, RoundedCornerShape(18.dp)).padding(16.dp),
    ) { content() }
}

@Composable
private fun Toggle(title: String, detail: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(title, 15, if (enabled) Sand else Soft)
            T(detail, 12, Soft)
        }
        Switch(on, change, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = Teal, checkedThumbColor = Ink))
    }
}

private fun proximity(context: Context): Sensor? =
    context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

@Composable
private fun Session(store: Store, prayer: Prayer, leave: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    var sajdas by rememberSaveable { mutableIntStateOf(0) }
    var near by remember { mutableStateOf(false) }
    var covered by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val count = Count(prayer.rakats, sajdas)
    val signals = remember { Signals(context) }
    val detector = remember { SajdaDetector().also { it.start(SystemClock.elapsedRealtime()) } }
    val sensor = remember { proximity(context) }
    val auto = store.auto && sensor != null

    fun step() {
        val (next, cue) = Count(prayer.rakats, sajdas).next() ?: return
        sajdas = next.sajdas
        signals.play(cue, store.vibrate, store.sound)
    }
    fun finish() {
        store.record(Store.Entry(System.currentTimeMillis(), prayer.name, sajdas / 2, prayer.rakats))
        leave()
    }
    fun handle(e: SajdaDetector.Event?) {
        when (e) {
            SajdaDetector.Event.SAJDA -> step()
            SajdaDetector.Event.TAKE_BACK -> { covered = true; sajdas = Count(prayer.rakats, sajdas).back().sajdas }
            SajdaDetector.Event.COVERED -> covered = true
            SajdaDetector.Event.UNCOVERED -> covered = false
            null -> Unit
        }
    }

    DisposableEffect(Unit) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val before = window?.attributes?.screenBrightness
        if (store.dim && window != null) window.attributes = window.attributes.apply { screenBrightness = 0.06f }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (window != null && before != null) window.attributes = window.attributes.apply { screenBrightness = before }
            signals.release()
        }
    }
    if (auto) {
        DisposableEffect(sensor) {
            val manager = context.getSystemService(SensorManager::class.java)
            val range = minOf(sensor!!.maximumRange, 5f)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    near = event.values[0] < range
                    handle(detector.update(near, SystemClock.elapsedRealtime()))
                }
                override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
            }
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            onDispose { manager.unregisterListener(listener) }
        }
        LaunchedEffect(Unit) {
            while (true) { delay(100); handle(detector.tick(SystemClock.elapsedRealtime())) }
        }
    }
    BackHandler { if (count.done || sajdas == 0) finish() else asking = true }

    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T(prayer.name, 22, bold = true, modifier = Modifier.weight(1f))
            if (auto) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(if (near) Teal else Line))
                Spacer(Modifier.width(6.dp))
                T(if (near) "حسگر پوشیده" else "حسگر آماده", 13, Soft)
            } else T("شمارش با لمس", 13, Soft)
        }
        Spacer(Modifier.weight(1f))
        T("رکعت ${count.rakat.fa()} از ${prayer.rakats.fa()}", 18, Soft, align = TextAlign.Center)
        T(count.rakat.fa(), 140, if (count.done) Teal else Sand, bold = true, align = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(2) { i ->
                Box(Modifier.size(22.dp).clip(CircleShape).background(if (i < count.inRakat) Teal else Line))
            }
        }
        Spacer(Modifier.height(16.dp))
        T(count.hint(), 20, if (count.done) Teal else Sand, align = TextAlign.Center)
        if (covered) {
            Spacer(Modifier.height(8.dp))
            T("حسگر مدتی طولانی پوشیده ماند؛ اگر سجده بود، با لمس ثبتش کنید.", 14, Warn, align = TextAlign.Center)
        }
        Spacer(Modifier.weight(1f))
        if (!count.done) {
            Box(
                Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(24.dp)).background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(24.dp)).clickable { step() },
                contentAlignment = Alignment.Center,
            ) { T("ثبت سجده با لمس", 18, Sand, bold = true) }
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ sajdas = count.back().sajdas }, Modifier.weight(1f), enabled = sajdas > 0) {
                Text("یک سجده برگرد", color = if (sajdas > 0) Sand else Soft)
            }
            Button(
                { if (count.done || sajdas == 0) finish() else asking = true }, Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = if (count.done) Teal else Line),
            ) { Text("پایان", color = if (count.done) Ink else Sand) }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { T("پایان نماز؟", 18, bold = true) },
        text = { T("${(sajdas / 2).fa()} رکعت کامل از ${prayer.rakats.fa()} شمرده شده است.", 15) },
        confirmButton = { TextButton({ asking = false; finish() }) { Text("بله، پایان", color = Teal) } },
        dismissButton = { TextButton({ asking = false }) { Text("ادامه", color = Sand) } },
        containerColor = Panel,
    )
}

package ir.rakatcounter.app

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
internal fun PrayerReviewDialog(review: LearningReview, onClose: () -> Unit, onSaved: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var moments by remember(review.run) { mutableStateOf(review.moments) }
    var selected by remember(review.run) { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var choosePose by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var playhead by remember { mutableLongStateOf(0) }
    var clipEnd by remember { mutableLongStateOf(Long.MAX_VALUE) }
    val moment = moments[selected]
    val confirmed = moments.count { it.confirmed }
    val frame = remember(review, moment.at) {
        review.frames.minByOrNull { abs(it.at - moment.at - 500) }?.takeIf { abs(it.at - moment.at) <= 2100 }
    }
    val bitmap = remember(frame) {
        frame?.let {
            val colors = IntArray(it.pixels.size) { i ->
                val level = it.pixels[i].toInt() and 255
                android.graphics.Color.rgb(level, level, level)
            }
            Bitmap.createBitmap(colors, FloorImage.width, FloorImage.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    DisposableEffect(review.audio) {
        val audio = review.audio?.let { file ->
            val media = MediaPlayer()
            runCatching {
                media.setDataSource(file.absolutePath)
                media.prepare()
                media.setOnCompletionListener { playing = false }
                media
            }.getOrElse { media.release(); null }
        }
        player = audio
        onDispose { audio?.release() }
    }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        val audio = player ?: return@LaunchedEffect
        while (audio.isPlaying) {
            playhead = review.audioStart + audio.currentPosition
            if (playhead >= clipEnd) {
                audio.pause()
                playing = false
                break
            }
            delay(100)
        }
    }
    fun play(at: Long, until: Long = Long.MAX_VALUE) {
        val audio = player ?: return
        val start = (at - review.audioStart).coerceIn(0L, audio.duration.toLong())
        audio.seekTo(start.toInt())
        playhead = start + review.audioStart
        clipEnd = until
        audio.start()
        playing = true
    }
    fun update(value: LearningMoment) {
        moments = moments.toMutableList().apply { set(selected, value) }
    }
    fun save(discard: Boolean) {
        saving = true
        if (playing) player?.pause()
        playing = false
        scope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    if (!discard) PrayerLearning(context).use { it.learn(review.run, moments, review.frames, review.end) }
                    check(LearningReview.folder(context).deleteRecursively())
                }.isSuccess
            }
            if (success) onSaved(discard)
            else {
                saving = false
                error = "ذخیره یا پاک‌کردن فایل کامل نشد. دوباره تلاش کنید."
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text("بازبینی نماز واقعی") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("موضع و زمان را بررسی کنید. صدا و تصویر پس از ثبت یا حذف پاک می‌شوند.")
                if (review.partialAudio || player == null) Text("صدای این نماز ناقص یا در دسترس نیست.")
                if (review.partialImage) Text("ثبت تصویر به سقف حجم رسید. بخش پایانی ممکن است تصویر نداشته باشد.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = player != null, onClick = {
                        if (playing) { player?.pause(); playing = false }
                        else play(playhead)
                    }) { Text(if (playing) "مکث" else "پخش از نشانگر") }
                    Text(clockLabel(playhead))
                }
                Slider(value = playhead.coerceIn(0L, review.end).toFloat(),
                    onValueChange = { offset ->
                        if (playing) player?.pause()
                        playing = false
                        playhead = offset.toLong()
                    }, valueRange = 0f..review.end.coerceAtLeast(1).toFloat())
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    TextButton(enabled = selected > 0, onClick = { selected-- }) { Text("قبلی") }
                    Text("${selected + 1} از ${moments.size} · ${clockLabel(moment.at)}")
                    TextButton(enabled = selected < moments.lastIndex, onClick = { selected++ }) { Text("بعدی") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    bitmap?.let { Image(it, "تصویر موضع", Modifier.size(width = 96.dp, height = 72.dp)) }
                    Column {
                        Text(if (moment.phase == 8) "تشهد" else moment.pose.title, style = MaterialTheme.typography.titleLarge)
                        Text(if (moment.confirmed) "تأیید شد" else if (moment.estimated) "نیازمند بررسی" else "پیشنهاد اپ")
                    }
                }
                Row {
                    TextButton(enabled = player != null, onClick = {
                        play((moment.at - 1600).coerceAtLeast(0), moment.at + 2300)
                    }) { Text("شنیدن گذار") }
                    TextButton(onClick = { choosePose = true }) { Text("اصلاح موضع") }
                }
                if (moments.any { !it.estimated && !it.confirmed }) {
                    TextButton(onClick = {
                        moments = moments.map { if (!it.estimated) it.copy(confirmed = true) else it }
                    }) { Text("تأیید همهٔ گذارهای دارای شاهد پس از بررسی") }
                }
                val earliest = moments.getOrNull(selected - 1)?.at?.plus(100) ?: 0L
                val latest = moments.getOrNull(selected + 1)?.at?.minus(100) ?: review.end
                Row {
                    TextButton(enabled = moment.at > earliest, onClick = {
                        update(moment.copy(at = maxOf(earliest, moment.at - 500), confirmed = false))
                    }) { Text("۰٫۵ ثانیه زودتر") }
                    TextButton(enabled = moment.at < latest, onClick = {
                        update(moment.copy(at = minOf(latest, moment.at + 500), confirmed = false))
                    }) { Text("۰٫۵ ثانیه دیرتر") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(moment.confirmed, onCheckedChange = { update(moment.copy(confirmed = it)) })
                    Text("موضع و زمان درست است")
                }
                TextButton(enabled = moments.size < 96 && moments.none { abs(it.at - playhead) < 300 },
                    onClick = {
                        val inserted = LearningMoment(playhead, CameraPose.Stand, true)
                        moments = (moments + inserted).sortedBy { it.at }
                        selected = moments.indexOf(inserted)
                        choosePose = true
                    }) { Text("افزودن گذار جاافتاده در زمان نشانگر") }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = confirmed > 0 && !saving, onClick = { save(false) }) {
            Text("یادگیری از $confirmed تأیید")
        } },
        dismissButton = { TextButton(enabled = !saving, onClick = { confirmDiscard = true }) { Text("حذف ضبط") } }
    )
    if (choosePose) AlertDialog(
        onDismissRequest = { choosePose = false },
        title = { Text("موضع درست") },
        text = {
            Column {
                CameraPose.entries.forEach { pose ->
                    TextButton(onClick = {
                        update(moment.copy(pose = pose, confirmed = false, estimated = false,
                            phase = if (pose == moment.pose) moment.phase else -1))
                        choosePose = false
                    }) { Text(pose.title) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosePose = false }) { Text("بستن") } }
    )
    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false },
        title = { Text("ضبط این نماز پاک شود؟") },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; save(true) }) { Text("حذف ضبط") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("بازگشت") } }
    )
}

private fun clockLabel(ms: Long): String = "%02d:%02d.%d".format(java.util.Locale.ROOT,
    ms / 60_000, ms / 1000 % 60, ms / 100 % 10)

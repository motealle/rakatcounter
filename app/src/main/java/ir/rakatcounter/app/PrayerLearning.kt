package ir.rakatcounter.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlin.math.abs
import kotlin.math.ln

internal data class LearningMoment(val at: Long, val pose: CameraPose, val estimated: Boolean,
    val confirmed: Boolean = false, val phase: Int = -1)

internal data class LearningFrame(val at: Long, val pixels: ByteArray, val nearVoice: Float?, val motion: Float)

internal object FloorImage {
    const val width = 24
    const val height = 18
    const val pixels = width * height
    const val features = 52

    fun reduce(luma: ByteArray): ByteArray = ByteArray(pixels) { i ->
        val x = i % width * (CameraReplay.width / width)
        val y = i / width * (CameraReplay.height / height)
        var sum = 0
        for (dy in 1..3) for (dx in 1..3) sum += luma[(y + dy) * CameraReplay.width + x + dx].toInt() and 255
        ((sum / 9) and 240).toByte()
    }

    fun describe(data: ByteArray): ByteArray {
        val light = IntArray(16)
        for (pixel in data) light[(pixel.toInt() and 255) / 16]++
        var rank = pixels * 4 / 5
        val ceiling = light.indexOfFirst { rank -= it; rank < 0 } * 16
        val cutoff = (ceiling - 32).coerceAtLeast(32)
        val result = ByteArray(features)
        result[0] = (maxOf(0, ceiling)).toByte()
        result[1] = (data.sumOf { it.toInt() and 255 } / pixels).toByte()
        for (row in 0..4) for (col in 0..4) {
            var count = 0
            var dark = 0
            var edges = 0
            for (y in row * height / 5 until (row + 1) * height / 5) {
                for (x in col * width / 5 until (col + 1) * width / 5) {
                    val i = y * width + x
                    val value = data[i].toInt() and 255
                    if (value <= cutoff) dark++
                    if (x + 1 < width) edges += abs(value - (data[i + 1].toInt() and 255))
                    if (y + 1 < height) edges += abs(value - (data[i + width].toInt() and 255))
                    count++
                }
            }
            result[2 + row * 5 + col] = (255 * dark / count).toByte()
            result[27 + row * 5 + col] = (edges / (2 * count)).toByte()
        }
        return result
    }

    fun nearVoice(a: Acoustic): Float? = a.takeIf { it.voice >= .42f && it.level > it.noise * 1.55f }
        ?.let { (ln(it.level.coerceAtLeast(.0001f) / it.noise.coerceAtLeast(.0001f)) / 3.5f).coerceIn(0f, 1f) }
}

internal data class LearnedFloorSample(val pose: CameraPose, val vector: ByteArray, val nearVoice: Float?)

internal class LearnedFloorModel(private val samples: List<LearnedFloorSample>) {
    val ready = samples.map { it.pose }.distinct().size >= 2

    fun match(luma: ByteArray, nearVoice: Float?, cover: Boolean): CameraPose? {
        if (!ready) return null
        val features = FloorImage.describe(FloorImage.reduce(luma))
        val brightness = features[0].toInt() and 255
        // A dark room and a covered lens are indistinguishable without a recent approach cue.
        if (brightness < 64 && !cover) return null
        val rank = samples.groupBy { it.pose }.map { (pose, examples) ->
            val distances = examples.map { candidate ->
                var distance = 0f
                for (i in features.indices) {
                    val difference = abs((features[i].toInt() and 255) - (candidate.vector[i].toInt() and 255)) / 255f
                    distance += difference * when (i) {
                        0, 1 -> .11f
                        in 2..26 -> .026f
                        else -> .0052f
                    }
                }
                // Gain is a relative voice signature. Missing speech and automatic gain are neutral.
                if (nearVoice != null && candidate.nearVoice != null)
                    distance += .045f * abs(nearVoice - candidate.nearVoice)
                distance
            }.sorted()
            pose to distances.take(2).average()
        }.sortedBy { it.second }
        val best = rank.first()
        return best.first.takeIf { best.second <= .22 && rank[1].second - best.second >= .043 }
    }
}

internal enum class FloorPeriod(val enteredStage: Int, val interval: FirstInterval) {
    Bow(1, FirstInterval.Bow), Upright(2, FirstInterval.Upright),
    FirstSajda(3, FirstInterval.FirstProstration), Between(4, FirstInterval.Sitting),
    SecondSajda(5, FirstInterval.SecondProstration);

    val minKey get() = "floor-min-$name"
    val maxKey get() = "floor-max-$name"

    companion object {
        fun from(stage: Int) = entries.firstOrNull { it.enteredStage == stage }
    }
}

internal data class FloorLimits(val min: Long, val max: Long)

internal class PrayerLearning(context: Context) : SQLiteOpenHelper(context, "prayer-learning.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sample (id INTEGER PRIMARY KEY, run TEXT NOT NULL, pose TEXT NOT NULL, feature BLOB NOT NULL, voice REAL)")
        db.execSQL("CREATE TABLE duration (run TEXT NOT NULL, start INTEGER NOT NULL, phase INTEGER NOT NULL, ms INTEGER NOT NULL, PRIMARY KEY(run,start))")
        db.execSQL("CREATE TABLE learned_run (id TEXT PRIMARY KEY NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun model(): LearnedFloorModel = LearnedFloorModel(readableDatabase
        .rawQuery("SELECT pose,feature,voice FROM sample ORDER BY id DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val pose = CameraPose.entries.firstOrNull { it.name == rows.getString(0) } ?: continue
                    val vector = rows.getBlob(1)
                    if (vector.size == FloorImage.features) add(LearnedFloorSample(pose, vector,
                        if (rows.isNull(2)) null else rows.getFloat(2)))
                }
            }
        })

    fun timing(): Map<FirstInterval, Long> = readableDatabase
        .rawQuery("SELECT phase,ms FROM duration ORDER BY rowid DESC LIMIT 96", null).use { rows ->
            val durations = mutableMapOf<FirstInterval, MutableList<Long>>()
            while (rows.moveToNext()) FloorPeriod.from(rows.getInt(0))?.interval?.let {
                durations.getOrPut(it, ::mutableListOf).add(rows.getLong(1))
            }
            durations.filterValues { it.size >= 2 }.mapValues { (_, values) -> values.sorted()[values.size / 2] }
        }

    fun learn(run: String, moments: List<LearningMoment>, frames: List<LearningFrame>, end: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val inserted = db.insertWithOnConflict("learned_run", null, ContentValues().apply {
                put("id", run)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted == -1L) return
            val ordered = moments.sortedBy { it.at }
            ordered.forEachIndexed { index, moment ->
                if (!moment.confirmed) return@forEachIndexed
                val next = ordered.getOrNull(index + 1)
                val until = next?.at ?: end
                val elapsed = until - moment.at
                val stable = frames.filter { it.at >= moment.at + 260 && it.at < until - 200 && it.motion < .19f }
                val middle = moment.at + elapsed / 2
                stable.sortedBy { abs(it.at - middle) }.take(3).forEach { frame ->
                    db.insertOrThrow("sample", null, ContentValues().apply {
                        put("run", run); put("pose", moment.pose.name)
                        put("feature", FloorImage.describe(frame.pixels)); put("voice", frame.nearVoice)
                    })
                }
                if (next?.confirmed == true && FloorPeriod.from(moment.phase) != null &&
                    next.phase == (moment.phase + 1) % 6 && elapsed in 900L..40000L) {
                    db.insertWithOnConflict("duration", null, ContentValues().apply {
                        put("run", run); put("start", moment.at); put("phase", moment.phase); put("ms", elapsed)
                    }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            CameraPose.entries.forEach { pose ->
                db.execSQL("DELETE FROM sample WHERE pose=? AND id NOT IN (SELECT id FROM sample WHERE pose=? ORDER BY id DESC LIMIT 18)",
                    arrayOf(pose.name, pose.name))
            }
            db.execSQL("DELETE FROM duration WHERE rowid NOT IN (SELECT rowid FROM duration ORDER BY rowid DESC LIMIT 160)")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

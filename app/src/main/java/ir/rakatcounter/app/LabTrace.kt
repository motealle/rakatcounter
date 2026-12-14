package ir.rakatcounter.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal class LabTrace(private val context: Context) {
    private val store = File(context.filesDir, "traces").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("prayer", Context.MODE_PRIVATE)
    private fun files() = store.listFiles().orEmpty().filter { it.extension == "json" }
        .sortedByDescending { it.name }.take(8)
    fun latest(): LabRun? = files().firstOrNull()?.let(::read)

    private fun read(file: File): LabRun? {
            return runCatching {
                val root = JSONObject(file.readText())
                fun rows(key: String) = root.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONArray(it) } }
                LabRun(file.nameWithoutExtension, root.getBoolean("floor"),
                    rows("samples").map { Evidence(it.getLong(0), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(),
                        it.getDouble(3).toFloat(), it.getDouble(4).toFloat(), it.getDouble(5).toFloat(),
                        it.getInt(6).let { v -> if (v < 0) null else v == 1 },
                        it.getInt(7).let { v -> if (v < 0) null else v == 1 },
                        it.optJSONArray(8)?.let { camera ->
                            VisualCue(it.getLong(0), camera.getDouble(0).toFloat(), camera.getDouble(1).toFloat(),
                                camera.getBoolean(2), CameraPose.entries.find { it.name == camera.optString(3) },
                                camera.getDouble(4).toFloat(), stableFor = camera.optLong(6, 0L),
                                changedAt = camera.optLong(7, 0L), framing = camera.optBoolean(5),
                                model = camera.optString(8))
                        }) },
                    rows("guesses").map { Guess(it.getLong(0), it.getInt(1), it.getString(2),
                        it.getDouble(3).toFloat(), it.getDouble(4).toFloat(), it.getDouble(5).toFloat(),
                        it.getDouble(6).toFloat(), it.getBoolean(7), it.getBoolean(8), it.optBoolean(9), it.optString(10), it.optLong(11), it.optBoolean(12), it.optInt(13, 100).coerceIn(75, 200),
                        it.optLong(14, -1).takeIf { at -> at >= 0 }) },
                    root.optJSONObject("votes")?.let { votes ->
                        votes.keys().asSequence().associateWith { votes.getInt(it) }
                    }.orEmpty(), root.optInt("target", 4))
            }.getOrNull()
        }

    fun save(run: LabRun) {
        fun Float.number() = if (isFinite()) toDouble() else 0.0
        fun Boolean?.flag() = if (this == null) -1 else if (this) 1 else 0
        val root = JSONObject().put("floor", run.floor).put("target", run.target)
            .put("samples", JSONArray(run.samples.map { JSONArray(listOf(it.elapsed, it.motion.number(),
                it.tilt.number(), it.sound.number(), it.voice.number(), it.noise.number(), it.near.flag(), it.dark.flag())).apply {
                    it.visual?.let { camera ->
                        put(JSONArray(listOf(camera.motion.number(), camera.lightChange.number(), camera.usable,
                            camera.pose?.name.orEmpty(), camera.confidence.number(), camera.framing,
                            camera.stableFor, camera.changedAt, camera.model)))
                    }
                } }))
            .put("guesses", JSONArray(run.guesses.map { JSONArray(listOf(it.elapsed, it.stage, it.name, it.score.number(),
                it.movement.number(), it.voice.number(), it.timing.number(), it.repeat, it.pocket, it.manual, it.words, it.dwell, it.timed, it.pace, it.visualAt ?: -1)) }))
            .put("votes", JSONObject(run.votes))
        val pending = File(store, "${run.id}.tmp")
        pending.writeText(root.toString())
        check(pending.renameTo(File(store, "${run.id}.json")))
        store.listFiles().orEmpty().filter { it.extension == "json" }.sortedByDescending { it.name }
            .drop(8).forEach { it.delete() }
    }

    fun weights(floor: Boolean): Pair<Float, Float> {
        val key = if (floor) "floor" else "pocket"
        return prefs.getFloat("fusion-$key-motion", 1f) to prefs.getFloat("fusion-$key-voice", 1f)
    }

    fun label(run: LabRun, guess: Guess, vote: Int): LabRun {
        val at = guess.elapsed.toString()
        val previous = run.votes[at] ?: 0
        val revised = run.copy(votes = run.votes + (at to vote))
        save(revised)
        val (motion, voice) = weights(run.floor)
        val delta = (vote - previous) * .027f
        val key = if (run.floor) "floor" else "pocket"
        prefs.edit().putFloat("fusion-$key-motion", (motion + delta * guess.movement).coerceIn(.82f, 1.18f))
            .putFloat("fusion-$key-voice", (voice + delta * guess.voice).coerceIn(.82f, 1.18f)).apply()
        return revised
    }

    fun profile(floor: Boolean): Map<String, Long> = files()
        .mapNotNull(::read).filter { it.floor == floor }
        .flatMap { run ->
            val transitions = run.guesses.filter { it.stage in stages.indices }
            transitions.mapIndexedNotNull { i, guess ->
                val previousManual = transitions.getOrNull(i - 1)?.manual == true
                if (guess.dwell <= 0 || guess.manual || guess.timed || previousManual || run.votes[guess.elapsed.toString()] != 1)
                    null
                else PrayerTiming.key(guess.stage, i / stages.size, run.target) to guess.dwell * guess.pace / 100
            }
        }.groupBy({ it.first }, { it.second }).mapValues { (key, values) ->
            val base = when (key) {
                "opening" -> PrayerTiming.window(0, 0, 4, emptyMap()).mean
                "first-reading" -> PrayerTiming.window(1, 0, 4, emptyMap()).mean
                "second-reading" -> PrayerTiming.window(1, 1, 4, emptyMap()).mean
                "middle-seating" -> PrayerTiming.window(0, 2, 4, emptyMap()).mean
                else -> PrayerTiming.window(key.substringAfter("stage-").toInt(), 3, 4, emptyMap()).mean
            }
            val observations = values.sorted()
            val median = observations[observations.size / 2]
            (base + (median - base) * (values.size.toDouble() / (values.size + 3))).toLong()
        }

    fun postureProfile(floor: Boolean, preferred: Map<FirstInterval, Long>): Map<LearnedPosture, Long> {
        val runs = files().mapNotNull(::read).filter { it.floor == floor }
        return LearnedPosture.entries.mapNotNull { posture ->
            val samples = runs.flatMap { run ->
                run.guesses.filter { it.stage in stages.indices }.zipWithNext().mapNotNull { (entry, exit) ->
                    val valid = exit.stage == posture.exitStage && entry.stage == exit.stage - 1 &&
                        !entry.manual && !entry.timed && !exit.manual && !exit.timed &&
                        "تأیید دیرهنگام" !in entry.words &&
                        run.votes[entry.elapsed.toString()] != -1 &&
                        run.votes[exit.elapsed.toString()] == 1
                    (run.id to (exit.dwell * exit.pace / 100)).takeIf { valid }
                }
            }
            posture.estimate(preferred.getValue(posture.interval), samples)?.let { posture to it }
        }.toMap()
    }

    fun export(run: LabRun): String = File(store, "${run.id}.json").readText()
}

internal data class LabRun(val id: String, val floor: Boolean, val samples: List<Evidence>,
    val guesses: List<Guess>, val votes: Map<String, Int> = emptyMap(), val target: Int = 4)

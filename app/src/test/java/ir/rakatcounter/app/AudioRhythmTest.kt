package ir.rakatcounter.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioRhythmTest {
    private fun feed(r: AudioRhythm, bursts: List<Long>, length: Long = 400, noise: Float = .003f, level: Float = .02f): List<RhythmEvent?> {
        val out = mutableListOf<RhythmEvent?>()
        var t = 0L
        while (t < bursts.last() + 2000) {
            val loud = bursts.any { t >= it && t < it + length }
            out += r.observe(t, if (loud) level else noise, noise)
            t += 40
        }
        return out
    }

    @Test fun threeEvenBurstsMakeTasbih() {
        val events = feed(AudioRhythm(), listOf(1000, 2200, 3400)).filterNotNull()
        assertEquals(true, RhythmEvent.Tasbih in events)
    }

    @Test fun twoBurstsAreNotEnough() {
        val events = feed(AudioRhythm(), listOf(1000, 2200)).filterNotNull()
        assertEquals(false, RhythmEvent.Tasbih in events)
    }

    @Test fun veryUnevenBurstsAreRejected() {
        val events = feed(AudioRhythm(), listOf(1000, 1600, 5200)).filterNotNull()
        assertEquals(false, RhythmEvent.Tasbih in events)
    }

    @Test fun suddenJumpIsImpact() {
        val r = AudioRhythm()
        r.observe(0, .003f, .003f)
        assertEquals(RhythmEvent.Impact, r.observe(40, .06f, .003f))
        assertNull(r.observe(80, .06f, .003f))
    }
}

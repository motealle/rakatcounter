package ir.rakatcounter.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountTest {
    private fun cues(total: Int): List<Cue> {
        var c = Count(total)
        val out = mutableListOf<Cue>()
        while (true) { val (n, cue) = c.next() ?: break; out += cue; c = n }
        return out
    }

    @Test fun fourRakats() {
        assertEquals(
            listOf(Cue.SAJDA, Cue.RAKAT, Cue.SAJDA, Cue.TASHAHHUD, Cue.SAJDA, Cue.RAKAT, Cue.SAJDA, Cue.DONE),
            cues(4),
        )
    }

    @Test fun twoAndThree() {
        assertEquals(listOf(Cue.SAJDA, Cue.RAKAT, Cue.SAJDA, Cue.DONE), cues(2))
        assertEquals(listOf(Cue.SAJDA, Cue.RAKAT, Cue.SAJDA, Cue.TASHAHHUD, Cue.SAJDA, Cue.DONE), cues(3))
        assertEquals(listOf(Cue.SAJDA, Cue.DONE), cues(1))
    }

    @Test fun derivedFields() {
        assertEquals(1, Count(4, 0).rakat); assertEquals(0, Count(4, 0).inRakat)
        assertEquals(1, Count(4, 1).rakat); assertEquals(1, Count(4, 1).inRakat)
        assertEquals(2, Count(4, 2).rakat)
        assertEquals(3, Count(4, 4).rakat); assertEquals("تشهد، سپس برخیزید", Count(4, 4).hint())
        assertEquals("حمد و سوره، قنوت", Count(2, 2).hint())
        val done = Count(2, 4)
        assertTrue(done.done); assertEquals(2, done.rakat); assertNull(done.next())
        assertEquals(3, done.back().sajdas); assertEquals(0, Count(2).back().sajdas)
    }

    @Test fun persianDigits() { assertEquals("۱۲", 12.fa()) }
}

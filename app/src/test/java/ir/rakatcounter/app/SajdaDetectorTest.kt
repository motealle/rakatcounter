package ir.rakatcounter.app

import ir.rakatcounter.app.SajdaDetector.Event
import org.junit.Assert.assertEquals
import org.junit.Test

class SajdaDetectorTest {
    /** Plays (near, fromMs, toMs) spans with 100 ms ticks and returns the events. */
    private fun run(vararg spans: Triple<Boolean, Long, Long>): List<Event> {
        val d = SajdaDetector()
        d.start(0)
        val out = mutableListOf<Event>()
        for ((near, from, to) in spans) {
            d.update(near, from)?.let { out += it }
            var t = from + 100
            while (t < to) { d.tick(t)?.let { out += it }; t += 100 }
        }
        return out
    }

    @Test fun twoSajdasWithSittingBetween() {
        assertEquals(
            listOf(Event.SAJDA, Event.SAJDA),
            run(Triple(false, 0, 5000), Triple(true, 5000, 7000), Triple(false, 7000, 9000), Triple(true, 9000, 11000), Triple(false, 11000, 12000)),
        )
    }

    @Test fun shortFlickerDoesNotCount() {
        assertEquals(emptyList<Event>(), run(Triple(false, 0, 3000), Triple(true, 3000, 3200), Triple(false, 3200, 5000)))
    }

    @Test fun bounceInsideOneSajdaCountsOnce() {
        assertEquals(
            listOf(Event.SAJDA),
            run(Triple(false, 0, 3000), Triple(true, 3000, 4000), Triple(false, 4000, 4300), Triple(true, 4300, 6000), Triple(false, 6000, 7000)),
        )
    }

    @Test fun coveredFromStartNeverCounts() {
        assertEquals(listOf(Event.COVERED, Event.UNCOVERED), run(Triple(true, 50, 100_000), Triple(false, 100_000, 101_000)))
    }

    @Test fun coveredLongAfterSajdaIsTakenBack() {
        assertEquals(
            listOf(Event.SAJDA, Event.TAKE_BACK, Event.UNCOVERED),
            run(Triple(false, 0, 2000), Triple(true, 2000, 95_000), Triple(false, 95_000, 96_000)),
        )
    }
}

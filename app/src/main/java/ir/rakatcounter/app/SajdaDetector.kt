package ir.rakatcounter.app

/**
 * Turns proximity readings into sajdas. The phone lies face up just past the mohr, so the head
 * covers the sensor while in sajda and uncovers it when sitting up.
 *
 * - A sajda counts once the sensor has stayed covered for [minNearMs].
 * - The next one needs the sensor uncovered for at least [minFarMs] first (sitting between the
 *   two sajdas is longer than that; a hand passing over or a flicker is not).
 * - Covered for longer than [coveredMs] means the phone is in a pocket or under something:
 *   [Event.TAKE_BACK] tells the screen to take that count back.
 *
 * Proximity sensors report only changes, so the screen also calls [tick] a few times a second.
 */
class SajdaDetector(
    private val minNearMs: Long = 350,
    private val minFarMs: Long = 800,
    private val coveredMs: Long = 90_000,
) {
    /** [TAKE_BACK] = covered too long right after a counted sajda: undo it. */
    enum class Event { SAJDA, TAKE_BACK, COVERED, UNCOVERED }

    private var near = false
    private var since = 0L
    private var armed = false
    private var counted = false
    var covered = false
        private set

    fun start(t: Long) { near = false; since = t; armed = false; counted = false; covered = false }

    fun update(isNear: Boolean, t: Long): Event? {
        if (isNear == near) return tick(t)
        var event: Event? = null
        if (!isNear) {
            if (covered) event = Event.UNCOVERED
            covered = false
            counted = false
        } else {
            armed = armed || t - since >= minFarMs
        }
        near = isNear
        since = t
        return event ?: tick(t)
    }

    fun tick(t: Long): Event? {
        val held = t - since
        if (!near) {
            if (held >= minFarMs) armed = true
            return null
        }
        if (!counted && armed && held >= minNearMs) {
            counted = true
            armed = false
            return Event.SAJDA
        }
        if (!covered && held >= coveredMs) {
            covered = true
            return if (counted) Event.TAKE_BACK else Event.COVERED
        }
        return null
    }
}

package ir.rakatcounter.app

/** Rejects single-event spikes without requiring a second callback from on-change sensors. */
internal class StableReading(private val delayMs: Long) {
    private var candidate: Boolean? = null
    private var since = 0L
    private var stable: Boolean? = null

    fun offer(value: Boolean, now: Long) {
        if (value != candidate) {
            candidate = value
            since = now
        }
    }

    fun read(now: Long): Boolean? {
        if (now - since >= delayMs) stable = candidate
        return stable
    }
}

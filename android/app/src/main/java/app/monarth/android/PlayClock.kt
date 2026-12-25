package app.monarth.android

import kotlin.math.abs

/** The place in the song between the player's own readings, so words light up smoothly: it runs on by the phone's clock and leans
 *  gently towards each new reading. Most phones give one every 10 ms or so, a little early or late; some only every 0.3 s, and there
 *  it has to run on all that way by itself. A jump (a seek, a new song) is taken at once, and it stops soon after a player that has
 *  stopped moving. */
class PlayClock {
    private var on = false
    private var place = 0.0
    private var at = 0L
    private var reading = 0.0
    private var readAt = 0L
    /** the reading has moved since it was started: the song is under way */
    private var under = false

    fun reset() { on = false }

    fun read(raw: Double, nanos: Long, moving: Boolean): Double {
        if (!moving) { on = false; return raw }
        if (!on) { on = true; under = false; place = raw; at = nanos; reading = raw; readAt = nanos; return raw }
        val before = place
        place += (nanos - at) / 1e9
        at = nanos
        if (raw != reading) {
            val gone = (nanos - readAt) / 1e9; val rare = gone > 0.1
            val off = raw - place
            val jump = abs(off) > (if (rare) 0.25 else 0.1)
            // it moved on as far as the clock did: the song is running
            val steady = abs(raw - reading - gone) < 0.15
            place = if (jump) raw else if (!under && rare) maxOf(before, raw) else maxOf(before, place + off * (if (rare) 0.3 else 0.1))
            under = steady
            reading = raw; readAt = nanos
        } else if (nanos - readAt > (if (under) 1_000_000_000 else 250_000_000)) { under = false; place = raw }
        else place = maxOf(before, minOf(place, raw + (if (under) 0.6 else 0.05))) // (a song just starting: its reading stands still for a moment)
        return place
    }
}

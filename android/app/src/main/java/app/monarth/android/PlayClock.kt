package app.monarth.android

import kotlin.math.abs

/** The place in the song between the player's own readings (which come in steps of about 10 ms, a little early or late), so words
 *  light up smoothly: it runs on by the phone's clock and leans gently towards each new reading. A jump (a seek, a new song) is
 *  taken at once, and it never runs on past a player that has stopped moving. */
class PlayClock {
    private var on = false
    private var place = 0.0
    private var at = 0L
    private var reading = 0.0
    private var readAt = 0L

    fun reset() { on = false }

    fun read(raw: Double, nanos: Long, moving: Boolean): Double {
        if (!moving) { on = false; return raw }
        if (!on) { on = true; place = raw; at = nanos; reading = raw; readAt = nanos; return raw }
        val before = place
        place += (nanos - at) / 1e9
        at = nanos
        if (raw != reading) {
            reading = raw; readAt = nanos
            val off = raw - place
            place = if (abs(off) > 0.1) raw else maxOf(before, place + off * 0.1)
        } else if (nanos - readAt > 250_000_000) place = raw
        else place = maxOf(before, minOf(place, raw + 0.05)) // (a song just starting: its reading stands still for a moment)
        return place
    }
}

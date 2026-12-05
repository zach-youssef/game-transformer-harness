package io.github.zoeyyoussef.gth

/** A game's rewind length as the player types it (Home's first ask, Settings' edit). */
object RewindLength {
    /** The longest rewind, `MAX_REWIND_SECONDS` in config.rs. */
    const val MAX_SECONDS = 600f

    /** [text] as seconds, or null unless it is a number from 0 (no rewinds) to [MAX_SECONDS]. */
    fun parse(text: String): Float? =
        text.trim().toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..MAX_SECONDS }

    /** How Settings lists it. */
    fun describe(seconds: Float): String = when {
        seconds == 0f -> "no rewinds"
        seconds == seconds.toInt().toFloat() -> "${seconds.toInt()} s"
        else -> "$seconds s"
    }
}

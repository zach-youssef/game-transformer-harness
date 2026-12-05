package io.github.zoeyyoussef.gth

import org.json.JSONObject

/**
 * What the game thread reports through [Native.events]: the Kotlin side of
 * `crates/gth-android/src/events.rs` (docs/android.md, "Events"). Add a variant in both and
 * in the docs' table together. A `type` this build doesn't know parses to `null` and is
 * skipped, so an older app keeps working with a newer library.
 */
sealed interface NativeEvent {
    /** The shown picture is [width] x [height] pixels, to be shown at [aspect] (w / h). */
    data class Video(val width: Int, val height: Int, val aspect: Float) : NativeEvent

    data class Paused(val paused: Boolean) : NativeEvent

    data class RecordingStarted(val dir: String) : NativeEvent

    /** A complete recording: hand [dir] to the upload queue. */
    data class RecordingFinished(val dir: String) : NativeEvent

    /** Play went back and paused; [clip] is a complete recording too (upload it). */
    data class Rewound(val from: Long, val to: Long, val cause: String, val clip: String) :
        NativeEvent

    data class ResumeDiscarded(val reason: String) : NativeEvent

    data class Stats(val frames: Long, val lateFrames: Long, val audioUnderruns: Long) :
        NativeEvent

    data class Warning(val message: String) : NativeEvent

    /** The game thread stopped: show [message] and close. */
    data class Fatal(val message: String) : NativeEvent

    companion object {
        /** Parses [Native.events]'s result, oldest first. */
        fun parseLines(lines: String): List<NativeEvent> =
            lines.lineSequence().filter { it.isNotBlank() }.mapNotNull(::parse).toList()

        fun parse(line: String): NativeEvent? {
            val json = JSONObject(line)
            return when (json.getString("type")) {
                "video" -> Video(
                    json.getInt("width"),
                    json.getInt("height"),
                    json.getDouble("aspect").toFloat(),
                )
                "paused" -> Paused(json.getBoolean("paused"))
                "recording_started" -> RecordingStarted(json.getString("dir"))
                "recording_finished" -> RecordingFinished(json.getString("dir"))
                "rewound" -> Rewound(
                    json.getLong("from"),
                    json.getLong("to"),
                    json.getString("cause"),
                    json.getString("clip"),
                )
                "resume_discarded" -> ResumeDiscarded(json.getString("reason"))
                "stats" -> Stats(
                    json.getLong("frames"),
                    json.getLong("late_frames"),
                    json.getLong("audio_underruns"),
                )
                "warning" -> Warning(json.getString("message"))
                "fatal" -> Fatal(json.getString("message"))
                else -> null
            }
        }
    }
}

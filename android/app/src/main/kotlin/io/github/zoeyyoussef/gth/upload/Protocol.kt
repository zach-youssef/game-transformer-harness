package io.github.zoeyyoussef.gth.upload

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/**
 * The upload protocol's client-side definitions (docs/upload.md is the specification;
 * `python/gtharness/receive.py` holds the same constants and checks for the Mac). Pure
 * Kotlin, tested on the JVM (`ProtocolTest`) against the vectors `tests/test_receive.py`
 * uses, so the two sides can't drift apart silently.
 */
object Protocol {
    const val VERSION = 1

    /** The mDNS service the Mac advertises (`dns-sd -R`) and `NsdManager` looks for. */
    const val SERVICE_TYPE = "_gthrec._tcp"

    /** A recording directory's files, all required, in upload order (meta.toml last). */
    val FILE_NAMES = listOf("game.toml", "start.state", "inputs.bin", "checks.bin", "meta.toml")

    private val DIR_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*\\.gthrec$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    /** Lowercase hex SHA-256. */
    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * A recording's key: the SHA-256 of its `meta.toml` bytes. meta.toml holds the SHA-1s of
     * the other files and is written last, so the key names exactly one complete recording
     * and uploading it twice is the same request twice.
     */
    fun recordingKey(metaToml: ByteArray): String = sha256(metaToml)

    fun isKey(text: String): Boolean = HEX64.matches(text)

    /** The server's rule for a directory name; the app never sends one that fails it. */
    fun isDirName(name: String): Boolean =
        DIR_NAME.matches(name) && !name.contains("..") && name.toByteArray().size <= 128

    /** The commit body: the directory's name and each file's SHA-256. */
    fun manifestJson(dirName: String, sha256ByName: Map<String, String>): String {
        require(isDirName(dirName)) { "not a recording directory name: $dirName" }
        require(sha256ByName.keys == FILE_NAMES.toSet()) { "a manifest names all five files" }
        val files = JSONObject()
        for (name in FILE_NAMES) files.put(name, sha256ByName.getValue(name))
        return JSONObject().put("dir_name", dirName).put("files", files).toString()
    }

    /** The files of the recording in [dir], or null if it isn't complete. */
    fun recordingFiles(dir: File): Map<String, File>? {
        val files = FILE_NAMES.associateWith { File(dir, it) }
        return if (files.values.all { it.isFile }) files else null
    }
}

/**
 * Where a recording is, as `GET /v1/recordings/{key}` reports it (docs/upload.md,
 * "Statuses"). Only [VERIFIED] lets the phone delete its copy.
 */
enum class RecordingStatus(val wire: String) {
    /** Some files are missing on the Mac: PUT those, then commit. */
    UPLOADING("uploading"),

    /** Committed and waiting for its verify. */
    STORED("stored"),
    VERIFYING("verifying"),

    /** Replayed on the Mac's pinned core with no desync. */
    VERIFIED("verified"),

    /** The replay differed: kept on both sides for the investigation. */
    DESYNCED("desynced"),

    /** The Mac couldn't replay it (no ROM or core there): kept on both sides. */
    UNVERIFIABLE("unverifiable");

    /** No more requests are needed for this recording. */
    val final: Boolean
        get() = this == VERIFIED || this == DESYNCED || this == UNVERIFIABLE

    companion object {
        fun fromWire(wire: String): RecordingStatus? = entries.firstOrNull { it.wire == wire }
    }
}

/** A status response, parsed. [detail] is the desync's or the reason, for the player. */
data class StatusReport(
    val status: RecordingStatus,
    val missingFiles: List<String>,
    val detail: String?,
) {
    companion object {
        /** Null for a status this build doesn't know (a newer server): retry later. */
        fun parse(json: String): StatusReport? {
            val obj = JSONObject(json)
            val status = RecordingStatus.fromWire(obj.getString("status")) ?: return null
            val missing = obj.optJSONArray("missing_files")
            val names = if (missing == null) emptyList() else
                (0 until missing.length()).map { missing.getString(it) }
            val detail = when (status) {
                RecordingStatus.DESYNCED ->
                    "frame ${obj.optLong("frame")}: ${obj.optString("detail")}"
                RecordingStatus.UNVERIFIABLE -> obj.optString("reason")
                else -> null
            }
            return StatusReport(status, names, detail)
        }
    }
}

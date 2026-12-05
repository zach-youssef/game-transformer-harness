package io.github.zoeyyoussef.gth.upload

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The key and manifest of a real recording (the Python test core's), with the vectors the
 * Mac's tests use for the same files (docs/upload.md, "Test vectors").
 */
class UploadFixtureTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun fileHashesAndKeyMatchTheSharedVectors() {
        val dir = UploadFixtures.copyRecording(temp.root)
        val files = Protocol.recordingFiles(dir)!!
        val hashes = files.mapValues { (_, file) -> Protocol.sha256(file) }
        assertEquals(UploadFixtures.SHA256, hashes)
        // Streaming and whole-array hashing agree.
        for ((name, file) in files) {
            assertEquals(name, Protocol.sha256(file.readBytes()), hashes[name])
        }
        assertEquals(UploadFixtures.KEY, Protocol.recordingKey(hashes))
    }

    @Test
    fun theManifestIsWhatTheMacChecks() {
        val json = JSONObject(Protocol.manifestJson(UploadFixtures.NAME, UploadFixtures.SHA256))
        assertEquals(UploadFixtures.NAME, json.getString("dir_name"))
        val files = json.getJSONObject("files")
        for ((name, sha) in UploadFixtures.SHA256) assertEquals(sha, files.getString(name))
        assertTrue(Protocol.isDirName(UploadFixtures.NAME))
    }

    @Test
    fun metaTomlNamesTheGameConfigItCameWith() {
        val dir = UploadFixtures.copyRecording(temp.root)
        val sha1 = MessageDigest.getInstance("SHA-1").digest(File(dir, "game.toml").readBytes())
        val line = File(dir, "meta.toml").readLines().single { it.startsWith("game_config_sha1") }
        assertEquals("game_config_sha1 = \"${Protocol.hex(sha1)}\"", line)
    }
}

package io.github.zoeyyoussef.gth.upload

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The same vectors as `tests/test_receive.py` (docs/upload.md, "Test vectors"): the phone
 * and the Mac must agree on a recording's key and on which names are acceptable.
 */
class ProtocolTest {
    @Test
    fun theKeyIsTheSha256OfMetaToml() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Protocol.recordingKey("abc".toByteArray()),
        )
        assertTrue(Protocol.isKey(Protocol.recordingKey(ByteArray(0))))
        assertFalse(
            Protocol.isKey("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"),
        )
        assertFalse(Protocol.isKey("../x"))
    }

    @Test
    fun directoryNamesFollowTheServersRule() {
        assertTrue(Protocol.isDirName("gunhed-20261204T101500Z-4242-0000.gthrec"))
        assertTrue(Protocol.isDirName("gunhed-20261204T101500Z-4242-0000-rewind-001.gthrec"))
        val bad = listOf(
            "../x.gthrec", "a/b.gthrec", "/abs.gthrec", ".hidden.gthrec", "a..b.gthrec",
            "name.gthrec.tmp", "name", "", "a".repeat(122) + ".gthrec",
        )
        for (name in bad) {
            assertFalse(name, Protocol.isDirName(name))
        }
    }

    @Test
    fun theManifestNamesAllFiveFiles() {
        val hashes = Protocol.FILE_NAMES.associateWith { "0".repeat(64) }
        val json = JSONObject(Protocol.manifestJson("a.gthrec", hashes))
        assertEquals("a.gthrec", json.getString("dir_name"))
        assertEquals(5, json.getJSONObject("files").length())
        assertEquals("meta.toml", Protocol.FILE_NAMES.last())
    }

    @Test
    fun statusesParseAndOnlyVerifiedLetsThePhoneDelete() {
        val uploading = StatusReport.parse(
            "{\"status\":\"uploading\",\"missing_files\":[\"inputs.bin\",\"meta.toml\"]}",
        )!!
        assertEquals(RecordingStatus.UPLOADING, uploading.status)
        assertEquals(listOf("inputs.bin", "meta.toml"), uploading.missingFiles)
        val desynced = StatusReport.parse(
            "{\"status\":\"desynced\",\"frame\":1234,\"detail\":\"frame hash differs\"}",
        )!!
        assertEquals("frame 1234: frame hash differs", desynced.detail)
        assertTrue(desynced.status.final)
        assertFalse(RecordingStatus.STORED.final)
        assertNull(StatusReport.parse("{\"status\":\"from_the_future\"}"))
    }
}

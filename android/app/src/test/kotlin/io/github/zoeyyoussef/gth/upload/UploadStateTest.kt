package io.github.zoeyyoussef.gth.upload

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the phone keeps about its uploads beside the recordings (docs/android.md, "Upload"). */
class UploadStateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var state: UploadState

    @Before
    fun setUp() {
        root = temp.root
        state = UploadState(root)
    }

    private fun recording(name: String) = UploadFixtures.fakeRecording(root, "$name.gthrec")

    @Test
    fun aStatusIsReadBackAndOnlyForAnExistingRecording() {
        val a = recording("a")
        state.record(a, "stored", null, 5)
        assertEquals(UploadState.Entry("stored", null, 5), state.read(a.name))
        state.record(a, "desynced", "frame 3: differs", 6)
        assertEquals(UploadState.Entry("desynced", "frame 3: differs", 6), state.read(a.name))
        val gone = File(root, "gone.gthrec")
        state.record(gone, "stored", null, 7)
        assertNull(state.read(gone.name))
        File(root, "${a.name}.upload").writeText("{not json")
        assertNull(state.read(a.name))
    }

    @Test
    fun onlyCompleteRecordingsCount() {
        recording("a")
        File(recording("partial"), "meta.toml").delete()
        File(root, "loose.gthrec").writeText("a file, not a recording")
        assertEquals(listOf("a.gthrec"), state.recordings().map { it.name })
    }

    @Test
    fun theSummaryCountsEveryStatus() {
        recording("new")
        state.record(recording("up"), "uploading", null, 1)
        state.record(recording("st"), "stored", null, 1)
        state.record(recording("vg"), "verifying", null, 1)
        state.record(recording("de"), "desynced", "frame 1: x", 1)
        state.record(recording("un"), "unverifiable", "no ROM", 1)
        state.record(recording("re"), UploadState.REFUSED, "bad-recording (422): x", 1)
        state.record(recording("fu"), "from_the_future", null, 1)
        val summary = state.summary()
        assertEquals(3, summary.queued) // new, uploading, unknown
        assertEquals(2, summary.uploaded)
        assertEquals(0, summary.verified)
        assertEquals(1, summary.desynced)
        assertEquals(1, summary.unverifiable)
        assertEquals(1, summary.refused)
        assertEquals(
            listOf(
                UploadState.Problem("de.gthrec", "desynced", "frame 1: x"),
                UploadState.Problem("re.gthrec", UploadState.REFUSED, "bad-recording (422): x"),
                UploadState.Problem("un.gthrec", "unverifiable", "no ROM"),
            ),
            summary.problems,
        )
        assertNull(summary.lastContactMs)
    }

    @Test
    fun aVerifiedRecordingIsDeletedAndCountedOnce() {
        val a = recording("a")
        state.markVerified(a, 10)
        assertFalse(a.exists())
        assertFalse(File(root, "a.gthrec.upload").exists())
        assertEquals(1, state.summary().verified)
        assertFalse(state.finishVerified(a))
        state.reconcile()
        assertEquals(1, state.summary().verified)
    }

    @Test
    fun twoPassesVerifyingOneRecordingCountItOnce() {
        val a = recording("a")
        state.markVerified(a, 10)
        state.markVerified(a, 11) // a second pass that got "verified" too
        assertFalse(File(root, "a.gthrec.upload").exists())
        assertEquals(1, state.summary().verified)
    }

    @Test
    fun aRefusalOfThePhoneShowsUntilTheMacAcceptsARequest() {
        recording("a")
        state.blocked("unauthorized (401): bad token", PAIRED, 5)
        assertEquals("unauthorized (401): bad token", state.summary().blocked)
        state.reached(Address("192.168.1.9", 8765), 6)
        assertNull(state.summary().blocked)
        assertEquals(6L, state.summary().lastContactMs)
    }

    @Test
    fun aRefusalIsLiftedByPairingAgainOnly() {
        recording("a")
        assertFalse("nothing to lift", state.unblockIfRepaired(PAIRED))
        state.blocked("unauthorized (401): bad token", PAIRED, 5)
        assertFalse(state.unblockIfRepaired(PAIRED))
        assertFalse("not paired at all", state.unblockIfRepaired(null))
        assertEquals("unauthorized (401): bad token", state.summary().blocked)
        val again = Pairing("192.168.1.2", 8765, "2".repeat(64), "3".repeat(64), "Mac").id
        assertTrue(state.unblockIfRepaired(again))
        assertNull(state.summary().blocked)
    }

    @Test
    fun aRefusalHoldingNothingUpIsNotShown() {
        val a = recording("a")
        state.blocked("forbidden-peer (403): not on the LAN", PAIRED, 5)
        state.record(a, RecordingStatus.DESYNCED.wire, "frame 9", 6)
        assertNull("only a desynced recording is left", state.summary().blocked)
        state.record(a, RecordingStatus.UNVERIFIABLE.wire, "no ROM", 7)
        assertEquals("forbidden-peer (403): not on the LAN", state.summary().blocked)
    }

    @Test
    fun aPairingsIdChangesWithItsTokenOrCertificateAndHidesTheToken() {
        val token = "0".repeat(64)
        val pairing = Pairing("192.168.1.2", 8765, token, "1".repeat(64), "Mac")
        assertTrue(Protocol.isKey(pairing.id))
        assertFalse(pairing.id.contains(token))
        assertEquals(pairing.id, pairing.copy(host = "10.0.0.5", name = "Other").id)
        assertNotEquals(pairing.id, pairing.copy(token = "2".repeat(64)).id)
        assertNotEquals(pairing.id, pairing.copy(certSha256 = "2".repeat(64)).id)
    }

    @Test
    fun aPassKilledAfterTheVerdictIsFinishedAtTheNextStart() {
        val a = recording("a")
        // markVerified's first half: the status file is written, the deletion never ran.
        File(root, "a.gthrec.upload").writeText("{\"status\":\"verified\",\"time\":1}")
        assertEquals(0, state.summary().queued)
        assertEquals(emptyList<File>(), state.reconcile())
        assertFalse(a.exists())
        assertEquals(1, state.summary().verified)
    }

    @Test
    fun reconcileDropsOrphansAndListsWhatNeedsAPass() {
        recording("new")
        state.record(recording("st"), "stored", null, 1)
        state.record(recording("de"), "desynced", "x", 1)
        state.record(recording("un"), "unverifiable", "x", 1)
        state.record(recording("re"), UploadState.REFUSED, "x", 1)
        File(root, "orphan.gthrec.upload").writeText("{\"status\":\"stored\",\"time\":1}")
        assertEquals(
            listOf("new.gthrec", "st.gthrec", "un.gthrec"),
            state.reconcile().map { it.name },
        )
        assertFalse(File(root, "orphan.gthrec.upload").exists())
        assertEquals(
            listOf("new.gthrec", "re.gthrec", "st.gthrec", "un.gthrec"),
            state.reconcile(includeRefused = true).map { it.name },
        )
    }

    @Test
    fun clearingDeletesTheRecordingsWithAStatus() {
        state.record(recording("d1"), "desynced", "x", 1)
        state.record(recording("d2"), "desynced", "x", 1)
        state.record(recording("un"), "unverifiable", "x", 1)
        val desynced = state.withStatus("desynced")
        assertEquals(listOf("d1.gthrec", "d2.gthrec"), desynced.map { it.name })
        desynced.forEach(state::delete)
        assertEquals(listOf("un.gthrec"), state.recordings().map { it.name })
        assertFalse(File(root, "d1.gthrec.upload").exists())
        assertEquals(0, state.summary().verified) // cleared isn't verified
    }

    @Test
    fun theLastAddressIsRememberedAndTriedBeforeThePairings() {
        assertNull(state.lastAddress())
        state.reached(Address("192.168.1.9", 8765), 42)
        assertEquals(Address("192.168.1.9", 8765), state.lastAddress())
        assertEquals(42L, state.summary().lastContactMs)
        val pairing = Pairing("192.168.1.2", 8765, "0".repeat(64), "1".repeat(64), "Mac")
        assertEquals(
            listOf(
                Address("10.0.0.5", 8765),
                Address("192.168.1.9", 8765),
                Address("192.168.1.2", 8765),
            ),
            Address.candidates(listOf(Address("10.0.0.5", 8765)), state.lastAddress(), pairing),
        )
        assertEquals(
            listOf(Address("192.168.1.2", 8765)),
            Address.candidates(listOf(Address("192.168.1.2", 8765)), null, pairing),
        )
        assertTrue(File(root, "uploads.json").isFile)
    }

    private companion object {
        val PAIRED = Pairing("192.168.1.2", 8765, "0".repeat(64), "1".repeat(64), "Mac").id
    }
}

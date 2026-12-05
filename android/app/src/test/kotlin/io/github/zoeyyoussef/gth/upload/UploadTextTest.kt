package io.github.zoeyyoussef.gth.upload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadTextTest {
    private fun summary(problems: Int = 0, refused: Int = 0, blocked: String? = null) =
        UploadState.Summary(
        queued = 2, uploaded = 1, verified = 7, desynced = 0, unverifiable = 0,
        refused = refused,
        problems = List(problems) { UploadState.Problem("p$it", "desynced", null) },
        lastContactMs = null,
        blocked = blocked,
    )

    @Test
    fun countsShowZerosAndRefusedOnlyWhenThereAreSome() {
        assertEquals(
            "Recordings: 2 waiting for the Mac, 1 on the Mac being verified, 7 verified, " +
                "0 desynced, 0 unverifiable",
            UploadText.counts(summary()),
        )
        assertEquals(true, UploadText.counts(summary(refused = 1)).endsWith(", 1 refused"))
    }

    @Test
    fun problemsAreListedWithTheMacsDetail() {
        assertEquals("1 recording not verified: why", UploadText.problemsButton(summary(1)))
        assertEquals("3 recordings not verified: why", UploadText.problemsButton(summary(3)))
        assertEquals(
            "a.gthrec\ndesynced: frame 3: differs\n\nb.gthrec\nrefused",
            UploadText.problems(
                listOf(
                    UploadState.Problem("a.gthrec", "desynced", "frame 3: differs"),
                    UploadState.Problem("b.gthrec", "refused", null),
                ),
            ),
        )
    }

    @Test
    fun lastContactReadsAsTimeAgo() {
        val now = 1_000_000_000L
        assertEquals("The Mac hasn't answered yet.", UploadText.lastContact(null, now))
        fun ago(ms: Long) = UploadText.lastContact(now - ms, now)
        assertEquals("The Mac last answered less than a minute ago.", ago(59_000))
        assertEquals("The Mac last answered 1 minute ago.", ago(61_000))
        assertEquals("The Mac last answered 5 minutes ago.", ago(300_000))
        assertEquals("The Mac last answered 3 hours ago.", ago(3 * 3_600_000))
        assertEquals("The Mac last answered 2 days ago.", ago(48 * 3_600_000))
    }

    @Test
    fun aBlockedPhoneIsExplained() {
        assertEquals(null, UploadText.blocked(summary()))
        val text = UploadText.blocked(summary(blocked = "unauthorized (401): bad token"))!!
        assertTrue(text.startsWith("The Mac refused this phone (unauthorized (401): bad token)."))
    }

    @Test
    fun clearingRefusedRecordingsWarnsTheMacMayHaveNoCopy() {
        assertTrue(UploadText.clearWarning("refused").contains("may have no copy"))
        assertTrue(UploadText.clearWarning("desynced").contains("keeps its copies"))
    }

    @Test
    fun clearButtonsSayHowMany() {
        assertEquals("Delete 1 desynced recording", UploadText.clearButton("desynced", 1))
        assertEquals("Delete 4 refused recordings", UploadText.clearButton("refused", 4))
    }
}

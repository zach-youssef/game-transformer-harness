package io.github.zoeyyoussef.gth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicencesTest {
    // Gradle runs unit tests in the module's directory (android/app).
    private val lock = File("../../cores.lock")
    private val assets = File("src/main/assets/licences")

    @Test
    fun everyPinnedCoreHasANoticeInTheAssets() {
        val sources = Licences.sources(lock.readText())
        assertTrue("no cores parsed from $lock", sources.isNotEmpty())
        for (source in sources) {
            val licence = Licences.byCore[source.core]
            assertTrue("${source.core} has no licence notice (Licences.byCore)", licence != null)
            assertTrue("${licence!!.asset} is missing", File(assets, licence.asset).isFile)
        }
    }

    @Test
    fun readsRepoAndCommitOfEachCoreTableOnly() {
        val lock = """
            version = 1

            [cores.fceumm]
            repo = "https://github.com/libretro/libretro-fceumm"
            commit = "e0f3"  # pinned
            library_version = "x"

            [cores.fceumm.artifacts]
            "aarch64-apple-darwin" = "ab"

            [cores.partial]
            repo = "https://example.org/r"
        """.trimIndent()
        assertEquals(
            listOf(Licences.Source("fceumm", "https://github.com/libretro/libretro-fceumm", "e0f3")),
            Licences.sources(lock),
        )
        assertEquals(
            "https://github.com/libretro/libretro-fceumm/tree/e0f3",
            Licences.sources(lock).single().url,
        )
    }
}

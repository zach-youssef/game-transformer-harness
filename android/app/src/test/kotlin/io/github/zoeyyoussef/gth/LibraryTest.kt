package io.github.zoeyyoussef.gth

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryTest {
    private fun game(
        id: String,
        core: String = "fceumm",
        hasContent: Boolean = true,
        hasCore: Boolean = true,
        parents: List<String> = emptyList(),
        bios: List<String> = emptyList(),
        error: String? = null,
    ) = GameStatus(id, core, "$id.bin", hasContent, parents, bios, hasCore, hasCore, false, error)

    @Test
    fun listsReadyGamesFirstEachGroupById() {
        val games = listOf(
            game("zanac", hasContent = false),
            game("gunhed"),
            game("abadox", hasContent = false),
            game("bgaregga"),
        )
        assertEquals(
            listOf("bgaregga", "gunhed", "abadox", "zanac"),
            Library.shown(games, debuggable = false).map { it.id },
        )
    }

    @Test
    fun showsTheTestCoresGameOnlyInADebuggableBuildThatBundlesIt() {
        val bundled = game("testcore", core = Library.TEST_CORE)
        val absent = game("testcore", core = Library.TEST_CORE, hasCore = false)
        assertEquals(listOf(bundled), Library.shown(listOf(bundled), debuggable = true))
        assertEquals(emptyList<GameStatus>(), Library.shown(listOf(bundled), debuggable = false))
        assertEquals(emptyList<GameStatus>(), Library.shown(listOf(absent), debuggable = true))
    }

    @Test
    fun givesEachMissingFileItsPushOnce() {
        val games = listOf(
            game("a", hasContent = false, bios = listOf("syscard3.pce")),
            game("b", hasContent = false, parents = listOf("parent.zip"), bios = listOf("syscard3.pce")),
            game("c", hasContent = false, bios = listOf("gth/bios.zip"), error = "c: bad config"),
            game("d"),
        )
        assertEquals(
            listOf(
                "adb push <ROM file> /ext/roms/",
                "adb push syscard3.pce /ext/system/syscard3.pce",
                "adb push parent.zip /ext/roms/parent.zip",
            ),
            Library.pushCommands(games, "/ext/roms", "/ext/system"),
        )
        assertEquals(emptyList<String>(), Library.pushCommands(listOf(game("d")), "/r", "/s"))
    }
}

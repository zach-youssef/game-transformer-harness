package io.github.zoeyyoussef.gth

/**
 * What Home makes of [Native.library]'s list (docs/android.md, "Screens"): which games it
 * shows in which order, and the exact `adb push` commands for what they lack. Plain
 * functions of the list, so the JVM tests cover them.
 */
object Library {
    /** gth-testcore's core name (games/testcore): bundled only with -Pgth.testCore=true. */
    const val TEST_CORE = "gth_testcore"

    /**
     * The games Home lists: the ready ones first, each group by id. The test core's game
     * only in a debuggable build that bundles the test core: anywhere else it is a game
     * nobody can play.
     */
    fun shown(games: List<GameStatus>, debuggable: Boolean): List<GameStatus> =
        games.filter { it.core != TEST_CORE || (debuggable && it.hasCore) }
            .sortedWith(compareBy({ !it.ready }, { it.id }))

    /**
     * One `adb push` per file [games] lack, in the order they are listed, each once. A ROM
     * may have any name (it is found by hash, docs/android.md "File layout"), so one line
     * covers them all; parent sets are found by name beside it, and BIOS files by name in
     * [systemDir]. A game whose config didn't load ([GameStatus.error]) adds nothing.
     */
    fun pushCommands(games: List<GameStatus>, romDir: String, systemDir: String): List<String> {
        val commands = LinkedHashSet<String>()
        for (game in games.filter { it.error == null }) {
            if (!game.hasContent) commands += "adb push <ROM file> $romDir/"
            for (parent in game.missingParents) commands += "adb push $parent $romDir/$parent"
            for (bios in game.missingBios) commands += "adb push $bios $systemDir/$bios"
        }
        return commands.toList()
    }
}

package io.github.zoeyyoussef.gth.upload

import java.io.File

/** Test recordings: the committed testcore one, and made-up ones for state tests. */
object UploadFixtures {
    /** A real recording made by the Python test core (test data, not a ROM). */
    const val NAME = "testcore-20261205T145333Z-21812-0000.gthrec"

    /** The fixture's key; docs/upload.md's "Test vectors" and the Mac's tests assert it too. */
    const val KEY = "900989b535d7b6759dfcdfe3edf614c5461f54050bcd4b0bb5104ae697e77476"

    val SHA256 = mapOf(
        "game.toml" to "0fc0cd6d0ef5cee645409559b03ed207ba9d8c6ba205d4eb0c44ee4fd70b2248",
        "start.state" to "826d5882d2a19bc2dfc4b4f9c82aaebd21f91e1e85d72f95eb76eba583947002",
        "inputs.bin" to "8a3865ec880f5880a06c9b097167a70ca61afc559931db5b66591b6f8e11a91c",
        "checks.bin" to "25581aaf9c8d342090d74d2f9e8982f07d10df2166c145150e3a9f773d3edebd",
        "meta.toml" to "e9a8a0185a9ca6a5bbfba1ae3c1b021d1aff5f7da272e86d12613ba81947ffec",
    )

    /** Copies the fixture recording into [parent] (from the class path, wherever it is). */
    fun copyRecording(parent: File, name: String = NAME): File {
        val dir = File(parent, name)
        dir.mkdirs()
        for (file in Protocol.FILE_NAMES) {
            val stream = UploadFixtures::class.java.getResourceAsStream("/upload/$NAME/$file")
                ?: error("fixture file $file isn't on the class path")
            stream.use { input -> File(dir, file).outputStream().use { input.copyTo(it) } }
        }
        return dir
    }

    /** A made-up complete recording [name] in [parent]: five small files. */
    fun fakeRecording(parent: File, name: String): File {
        val dir = File(parent, name)
        dir.mkdirs()
        for (file in Protocol.FILE_NAMES) File(dir, file).writeText("$name/$file")
        return dir
    }
}

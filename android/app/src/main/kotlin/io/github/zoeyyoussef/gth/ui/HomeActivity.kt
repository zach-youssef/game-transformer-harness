package io.github.zoeyyoussef.gth.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.zoeyyoussef.gth.GameStatus
import io.github.zoeyyoussef.gth.Library
import io.github.zoeyyoussef.gth.Native
import io.github.zoeyyoussef.gth.NativeException
import io.github.zoeyyoussef.gth.Settings
import io.github.zoeyyoussef.gth.Storage
import io.github.zoeyyoussef.gth.upload.UploadQueue
import java.util.concurrent.Executors

/**
 * The first screen (docs/android.md, "Screens"): one big "Continue" for the last game, the
 * list of games with what each still needs, and the upload queue's count. It is rebuilt on
 * every return ([onResume]), since a play session changes all three.
 *
 * Starting a game ([play]) is the one place that enforces the recording rules: Settings
 * must be complete, and the game's rewind length must have been chosen.
 */
class HomeActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var settings: Settings
    private lateinit var storage: Storage
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        storage = Storage(this)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(32, 96, 32, 32)
        val scroll = ScrollView(this)
        scroll.addView(list, MATCH_PARENT, WRAP_CONTENT)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        show(listOf(text("Looking for games…")))
        val query = storage.libraryQueryJson()
        worker.execute {
            // Hashes the ROM directory and the cores: seconds, so never on the UI thread.
            val result = try {
                Result.success(GameStatus.parseList(Native.library(query)))
            } catch (error: NativeException) {
                Result.failure(error)
            }
            runOnUiThread { if (!isDestroyed) showLibrary(result) }
        }
    }

    private fun showLibrary(result: Result<List<GameStatus>>) {
        val games = result.getOrElse { error ->
            return show(listOf(text(error.message ?: "the game list didn't load")))
        }
        val views = mutableListOf<android.view.View>()
        games.firstOrNull { it.id == settings.lastGame && it.ready }?.let { last ->
            val continueButton = button("Continue ${last.id}") { play(last) }
            continueButton.textSize = 24f
            continueButton.minHeight = 240
            views += continueButton
        }
        val counts = UploadQueue(this).counts(storage.recordingsDir)
        // TODO(B5): the full counts (queued, uploaded, verified, desynced) and a tap
        // through to each desync's detail.
        views += text("${counts.queued} recordings waiting for the Mac")
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val shown = Library.shown(games, debuggable)
        for (game in shown) {
            val missing = game.missing()
            if (missing == null) {
                views += button(game.id + if (game.hasResume) " (resume)" else "") { play(game) }
            } else {
                views += text("${game.id}: $missing")
            }
        }
        val pushes = Library.pushCommands(shown, storage.romDir.path, storage.systemDir.path)
        views += if (pushes.isEmpty()) {
            text("ROMs go in ${storage.romDir.path}/ (adb push; any file name)")
        } else {
            // Selectable, so the command can be copied to the Mac.
            text(
                "From the Mac, with the phone on USB (a ROM may have any name; " +
                    "the app finds it by its hash):\n\n" + pushes.joinToString("\n"),
            ).also { it.setTextIsSelectable(true) }
        }
        views += button("Settings") { startActivity(Intent(this, SettingsActivity::class.java)) }
        views += button("About and licences") {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        show(views)
    }

    /** Starts [game], first asking for whatever a recording needs and doesn't have yet. */
    private fun play(game: GameStatus) {
        if (!settings.complete) {
            // Player and license are never defaulted: they go into every recording.
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        val rewind = settings.rewindSeconds(game.id)
        if (rewind == null) {
            askRewindSeconds(game)
            return
        }
        startActivity(PlayActivity.newIntent(this, game.id, rewind))
    }

    /** Asked once per game: how far a rewind goes decides which frames a recording keeps. */
    private fun askRewindSeconds(game: GameStatus) {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        input.hint = "seconds, 0 for no rewinds"
        AlertDialog.Builder(this)
            .setTitle("Rewind length for ${game.id}")
            .setMessage(
                "After losing a life, play goes back this many seconds and pauses. " +
                    "0 turns rewinds off. Up to ${Settings.MAX_REWIND_SECONDS.toInt()}.",
            )
            .setView(input)
            .setPositiveButton("Play") { _, _ ->
                val seconds = input.text.toString().toFloatOrNull()
                if (seconds != null && seconds in 0f..Settings.MAX_REWIND_SECONDS) {
                    settings.setRewindSeconds(game.id, seconds)
                    play(game)
                } else {
                    askRewindSeconds(game)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun show(views: List<android.view.View>) {
        list.removeAllViews()
        for (view in views) list.addView(view, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun text(content: String): TextView {
        val view = TextView(this)
        view.text = content
        view.textSize = 16f
        view.setPadding(0, 16, 0, 16)
        return view
    }

    private fun button(label: String, action: () -> Unit): Button {
        val view = Button(this)
        view.text = label
        view.setAllCaps(false)
        view.setOnClickListener { action() }
        return view
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}

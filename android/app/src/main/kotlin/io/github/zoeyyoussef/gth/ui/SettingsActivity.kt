package io.github.zoeyyoussef.gth.ui

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.zoeyyoussef.gth.Native
import io.github.zoeyyoussef.gth.Settings
import io.github.zoeyyoussef.gth.Storage
import io.github.zoeyyoussef.gth.upload.Pairing

/**
 * Settings (docs/android.md, "Settings"): who records and under which license (both
 * required before the first game), how the picture is scaled, and, read-only, the fixed
 * recording constants and whether the phone is paired with the Mac.
 */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = Settings(this)
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(32, 96, 32, 32)

        val player = field("Player (goes into every recording)", settings.player)
        val license = field("License of your recordings (SPDX, e.g. CC-BY-4.0)", settings.license)
        val integer = CheckBox(this)
        integer.text = "Whole-number scaling (sharper, smaller) instead of full width"
        integer.isChecked = settings.scale == Settings.SCALE_INTEGER

        column.addView(label("Player"))
        column.addView(player, MATCH_PARENT, WRAP_CONTENT)
        column.addView(label("License"))
        column.addView(license, MATCH_PARENT, WRAP_CONTENT)
        column.addView(integer)
        column.addView(
            label(
                "A desync check every ${Native.checksEvery()} frames; a new recording " +
                    "every ${Native.splitSeconds() / 60} minutes. Both are fixed.",
            ),
        )
        val pairing = Pairing.load(Storage(this).pairingFile)
        column.addView(
            label(
                if (pairing == null) {
                    "Not paired with a Mac. With the phone on USB, run on the Mac: " +
                        "gth receive pair --adb"
                } else {
                    "Paired with ${pairing.name} (${pairing.host}:${pairing.port})"
                },
            ),
        )
        // TODO(B3): per-game rewind lengths (list and edit; today each is asked once, on
        // the game's first play, by HomeActivity) and "start over" (delete a game's
        // resume state).
        // TODO(B5): the upload queue's details: clear desynced and unverifiable recordings
        // (the only way they leave the phone), retry now, last contact with the Mac.

        val save = Button(this)
        save.text = "Save"
        save.setOnClickListener {
            settings.player = player.text.toString()
            settings.license = license.text.toString()
            settings.scale =
                if (integer.isChecked) Settings.SCALE_INTEGER else Settings.SCALE_FULL_WIDTH
            finish()
        }
        column.addView(save)

        val scroll = ScrollView(this)
        scroll.addView(column, MATCH_PARENT, WRAP_CONTENT)
        setContentView(scroll)
    }

    private fun field(hint: String, value: String): EditText {
        val view = EditText(this)
        view.hint = hint
        view.setText(value)
        view.setSingleLine()
        return view
    }

    private fun label(content: String): TextView {
        val view = TextView(this)
        view.text = content
        view.setPadding(0, 24, 0, 8)
        return view
    }
}

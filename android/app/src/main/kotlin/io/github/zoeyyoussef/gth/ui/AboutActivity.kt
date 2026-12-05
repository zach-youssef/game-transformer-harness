package io.github.zoeyyoussef.gth.ui

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import io.github.zoeyyoussef.gth.Native

/**
 * About (docs/android.md, "Cores and licences"): the harness build, and the licence
 * notices of the cores an APK may bundle.
 */
class AboutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this)
        text.setPadding(32, 96, 32, 32)
        text.setTextIsSelectable(true)
        // TODO(B3): the notices, from files in the APK's assets (not strings here), with
        // each core's source link taken from cores.lock (repo and commit): GPL-2.0 for
        // mednafen_pce_fast, fceumm and the ALE core; the FBNeo and Genesis Plus GX
        // non-commercial licences. A core-bundled APK is built locally and never
        // distributed (plan decision D4); the notices are shown all the same.
        text.text = "gth play\n\nBuild: ${Native.buildInfo()}\n\nLicence notices: TODO(B3)"
        val scroll = ScrollView(this)
        scroll.addView(text)
        setContentView(scroll)
    }
}

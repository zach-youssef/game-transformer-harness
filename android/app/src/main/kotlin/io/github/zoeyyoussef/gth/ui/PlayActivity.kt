package io.github.zoeyyoussef.gth.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.zoeyyoussef.gth.GthApp
import io.github.zoeyyoussef.gth.Native
import io.github.zoeyyoussef.gth.NativeEvent
import io.github.zoeyyoussef.gth.NativeException
import io.github.zoeyyoussef.gth.Settings
import io.github.zoeyyoussef.gth.Storage
import io.github.zoeyyoussef.gth.upload.UploadQueue
import java.io.File
import kotlin.math.roundToInt

/**
 * The Play screen (docs/android.md, "Screens" and "Threading"): a `SurfaceView` for the
 * game, pinned to the top of a portrait screen so the bottom stays free for the
 * controller, and a pause menu over it. All it does is pass things to [Native]:
 *
 * - the surface (`surfaceChanged` / `surfaceDestroyed`);
 * - controller keys and axes (`dispatchKeyEvent` / `dispatchGenericMotionEvent`);
 * - the lifecycle: `onPause` always pauses natively, which finishes the recording and
 *   saves the resume state before it returns; coming back never resumes by itself.
 *
 * and react to [NativeEvent]s, polled on the UI thread while the screen is shown.
 *
 * State: [handle] is 0 until `Native.open` returns and after close. Every native call
 * checks it; all of them but `open` and `close` run on the UI thread, and those two run
 * on [GthApp.gameWorker], in the order they were queued. [resumed] says whether the screen
 * is in front: the game only ever runs while it is.
 */
class PlayActivity : Activity(), SurfaceHolder.Callback, InputManager.InputDeviceListener {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var surface: SurfaceView
    private lateinit var menu: LinearLayout
    private lateinit var menuTitle: TextView
    private lateinit var uploads: UploadQueue
    private var handle = 0L
    private var paused = true
    private var resumed = false
    private var scaleMode = Settings.SCALE_FULL_WIDTH
    private var video: NativeEvent.Video? = null

    private val poll = object : Runnable {
        override fun run() {
            drainEvents()
            ui.postDelayed(this, EVENT_POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gameId = intent.getStringExtra(EXTRA_GAME)
        val rewindSeconds = intent.getFloatExtra(EXTRA_REWIND_SECONDS, -1f)
        if (gameId == null || rewindSeconds < 0f) {
            finish()
            return
        }
        uploads = UploadQueue(this)
        val settings = Settings(this)
        scaleMode = settings.scale
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildLayout())
        hideSystemBars()
        (getSystemService(Context.INPUT_SERVICE) as InputManager)
            .registerInputDeviceListener(this, ui)

        val config = Storage(this).openConfigJson(gameId, settings, rewindSeconds)
        GthApp.gameWorker.execute {
            try {
                val opened = Native.open(config) // slow: finds the ROM by hash, loads the core
                ui.post { onOpened(opened, gameId, settings) }
            } catch (error: NativeException) {
                ui.post { fail(error.message ?: "the game didn't open") }
            }
        }
    }

    /** The load finished. The player may have left meanwhile, for good or for a moment. */
    private fun onOpened(opened: Long, gameId: String, settings: Settings) {
        if (isFinishing || isDestroyed) {
            // Left during the load: nothing was played, so there is nothing to keep.
            closeLater(opened)
            return
        }
        handle = opened
        settings.lastGame = gameId
        for (id in InputDevice.getDeviceIds()) onInputDeviceAdded(id)
        val holder = surface.holder
        if (holder.surface?.isValid == true) {
            val frame = holder.surfaceFrame
            setSurface(holder, frame.width(), frame.height())
        }
        if (resumed) {
            startPolling()
            // "Continue, play": the game starts as soon as it is open and on screen.
            Native.resume(handle)
        } else {
            // In the background (Home was pressed during the load): never start a game
            // nobody is watching. It waits, paused, for the player to come back.
            showMenu("Paused")
        }
    }

    private fun startPolling() {
        ui.removeCallbacks(poll) // never two polls at once
        ui.post(poll)
    }

    private fun setSurface(holder: SurfaceHolder, width: Int, height: Int) {
        if (handle != 0L && width > 0 && height > 0) {
            Native.setSurface(handle, holder.surface, width, height)
        }
    }

    /** Unloads the core, behind anything already queued and before any later open. */
    private fun close() {
        val closing = handle
        handle = 0L
        if (closing == 0L) return
        // The game is paused; this hands the window back before the surface can go away
        // (surfaceDestroyed no longer has a handle to do it with).
        try {
            Native.clearSurface(closing)
        } catch (_: NativeException) {
        }
        closeLater(closing)
    }

    private fun closeLater(closing: Long) {
        GthApp.gameWorker.execute {
            try {
                Native.close(closing)
            } catch (_: NativeException) {
                // Already closed: nothing is left to unload.
            }
        }
    }

    // --- Layout ---------------------------------------------------------------------------

    private fun buildLayout(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        // Sized from the first Video event; until then nothing is shown.
        root.addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, 1, Gravity.TOP))
        // A tap anywhere opens the pause menu.
        root.setOnClickListener { if (handle != 0L && !paused) Native.pause(handle) }

        menu = LinearLayout(this)
        menu.orientation = LinearLayout.VERTICAL
        menu.gravity = Gravity.CENTER_HORIZONTAL
        menu.setBackgroundColor(Color.argb(0xcc, 0, 0, 0))
        menu.setPadding(48, 48, 48, 48)
        menuTitle = TextView(this)
        menuTitle.textSize = 18f
        menuTitle.setTextColor(Color.WHITE)
        menu.addView(menuTitle)
        menu.addView(menuButton("Resume") { if (handle != 0L) Native.resume(handle) })
        menu.addView(menuButton("Rewind") { if (handle != 0L) Native.rewind(handle) })
        menu.addView(menuButton("Quit") { finish() })
        // Below the game, where the thumb is when the controller is put down.
        root.addView(
            menu,
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM),
        )
        showMenu("Loading…")
        return root
    }

    private fun menuButton(label: String, action: () -> Unit): Button {
        val button = Button(this)
        button.text = label
        // Buttons take touches only: a focused button would swallow the controller's keys.
        button.isFocusable = false
        button.setOnClickListener { action() }
        return button
    }

    private fun showMenu(title: String) {
        menuTitle.text = title
        menu.visibility = View.VISIBLE
    }

    /**
     * Sizes the `SurfaceView` for the shown picture (docs/android.md, "Display"): the full
     * width at the game's aspect ratio, or in integer mode exactly the picture times the
     * largest whole number that fits the width, centred. Always at the top.
     */
    // TODO(B3): check both modes on the phone with a 4:3 game and a tate game (the buffer
    // the native side posts is the picture times floor(viewWidth / pictureWidth), so in
    // integer mode the view must be exactly that many pixels or the compositor resamples).
    // Also: a picture taller than the screen at full width (none of today's games) should
    // be fitted by height instead.
    private fun layoutSurface(video: NativeEvent.Video) {
        val available = (surface.parent as View).width
        if (available == 0 || video.width == 0) return
        val params = surface.layoutParams as FrameLayout.LayoutParams
        if (scaleMode == Settings.SCALE_INTEGER) {
            val scale = maxOf(1, available / video.width)
            params.width = video.width * scale
            params.height = video.height * scale
        } else {
            params.width = available
            params.height = (available / video.aspect).roundToInt()
        }
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        surface.layoutParams = params
    }

    private fun hideSystemBars() {
        // TODO(B3): immersive mode on the user's phone (API 30+: windowInsetsController
        // with BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE), and keep the picture clear of the
        // camera cutout at the top (layoutInDisplayCutoutMode / the cutout's inset).
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.hide(WindowInsets.Type.systemBars())
        }
    }

    // --- Surface --------------------------------------------------------------------------

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        // Also on every resize (a fold, an unfold): the native side scales to this size.
        setSurface(holder, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Blocks until the game thread has let go of the window, as this callback requires.
        if (handle != 0L) Native.clearSurface(handle)
    }

    // --- Input ----------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return super.dispatchKeyEvent(event)
        }
        if (handle != 0L && isController(event.source) &&
            Native.key(handle, event.deviceId, event.keyCode, down)
        ) {
            return true
        }
        return super.dispatchKeyEvent(event) // volume, Back, an unbound button
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (handle != 0L && event.action == MotionEvent.ACTION_MOVE &&
            event.isFromSource(InputDevice.SOURCE_JOYSTICK)
        ) {
            // The latest sample only: the historical ones are already superseded.
            val known = Native.axes(
                handle,
                event.deviceId,
                event.getAxisValue(MotionEvent.AXIS_X),
                event.getAxisValue(MotionEvent.AXIS_Y),
                event.getAxisValue(MotionEvent.AXIS_Z),
                event.getAxisValue(MotionEvent.AXIS_RZ),
                event.getAxisValue(MotionEvent.AXIS_HAT_X),
                event.getAxisValue(MotionEvent.AXIS_HAT_Y),
            )
            if (known) return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun isController(source: Int): Boolean =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            source and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD

    override fun onInputDeviceAdded(deviceId: Int) {
        val device = InputDevice.getDevice(deviceId) ?: return
        if (handle == 0L || device.isVirtual || !isController(device.sources)) return
        try {
            Native.controllerAdded(handle, deviceId, device.name)
        } catch (error: NativeException) {
            // An invalid bindings file: the message names it. The controller does nothing.
            toast(error.message ?: "controller ignored")
        }
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        if (handle != 0L) Native.controllerRemoved(handle, deviceId)
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        // TODO(B3): check what the user's controller does on a mode switch (8BitDo pads
        // change identity): if its name changes, remove and add it again here.
    }

    // --- Events ---------------------------------------------------------------------------

    private fun drainEvents() {
        if (handle == 0L) return
        val events = try {
            NativeEvent.parseLines(Native.events(handle))
        } catch (error: NativeException) {
            return fail(error.message ?: "the game stopped")
        }
        for (event in events) {
            when (event) {
                is NativeEvent.Video -> {
                    video = event
                    layoutSurface(event)
                }
                is NativeEvent.Paused -> {
                    paused = event.paused
                    if (event.paused) showMenu("Paused") else menu.visibility = View.GONE
                }
                is NativeEvent.RecordingFinished -> uploads.enqueue(File(event.dir))
                is NativeEvent.Rewound -> {
                    uploads.enqueue(File(event.clip))
                    showMenu("Rewound: resume when ready")
                }
                is NativeEvent.ResumeDiscarded ->
                    toast("Starting from the beginning: ${event.reason}")
                is NativeEvent.Warning -> toast(event.message)
                is NativeEvent.Fatal -> fail(event.message)
                is NativeEvent.RecordingStarted, is NativeEvent.Stats -> {
                    // TODO(B3): a small "REC" mark while recording; E1 reads Stats (late
                    // frames, audio underruns) from a debug overlay or logcat.
                }
            }
        }
    }

    // --- Lifecycle ------------------------------------------------------------------------

    override fun onPause() {
        // Before super and before anything else: when this returns the process may be
        // killed, and the recording and the resume state must already be on disk.
        resumed = false
        if (handle != 0L) {
            Native.pause(handle)
            drainEvents() // queue the finished recording for upload now
        }
        ui.removeCallbacks(poll)
        // Quitting: close now rather than in onDestroy, which Android may run only after
        // the next game's screen has asked to open.
        if (isFinishing) close()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        hideSystemBars()
        // Stays paused: the player resumes from the menu (or the pause hotkey).
        if (handle != 0L) startPolling()
    }

    // TODO(B3): folding the phone mid-game must pause (the user's rule). With
    // configChanges set, a fold arrives in onConfigurationChanged without onPause: call
    // Native.pause there when the screen layout changes, and lay the surface out again.

    override fun onDestroy() {
        (getSystemService(Context.INPUT_SERVICE) as InputManager)
            .unregisterInputDeviceListener(this)
        ui.removeCallbacks(poll)
        // Destroyed without finishing (the system reclaimed the screen): onPause already
        // made everything durable; this unloads the core.
        close()
        super.onDestroy()
    }

    private fun fail(message: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("Back") { _, _ -> finish() }
            .show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXTRA_GAME = "game"
        private const val EXTRA_REWIND_SECONDS = "rewind_seconds"
        private const val EVENT_POLL_MS = 100L

        /** The intent that plays [gameId] with the player's rewind length for it. */
        fun newIntent(context: Context, gameId: String, rewindSeconds: Float): Intent =
            Intent(context, PlayActivity::class.java)
                .putExtra(EXTRA_GAME, gameId)
                .putExtra(EXTRA_REWIND_SECONDS, rewindSeconds)
    }
}

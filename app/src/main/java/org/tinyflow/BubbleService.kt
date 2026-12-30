// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.*
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class BubbleService : AccessibilityService() {
    companion object {
        internal val snoozeUntil = MutableStateFlow(0L)
        fun resumeBubble() { snoozeUntil.value = 0L }
        val connected = MutableStateFlow(false)
        // Some custom editors ignore commitText, which has no success return value.
        val recent = MutableStateFlow<String?>(null)
        private val expiry = Handler(Looper.getMainLooper())
        private val forget = Runnable { recent.value = null }
        private const val LOCK_OFF_MS = 30 * 60_000L
        fun clearRecent() {
            expiry.removeCallbacks(forget)
            recent.value = null
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private var shakeListener: SensorEventListener? = null
    private val wake = Runnable { resumeBubble() }

    private fun snooze() {
        if (session.active || MicService.running.value == null) return
        snoozeUntil.value = SystemClock.elapsedRealtime() + 600_000L
    }

    private fun changeSnooze(until: Long) {
        main.removeCallbacks(wake)
        shakeListener?.let { sensors.unregisterListener(it) }
        shakeListener = null
        if (until == 0L) {
            schedule()
            return
        }
        hide()
        main.postDelayed(wake, (until - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        val detector = ShakeDetector()
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (shakeListener !== this) return
                val v = event.values
                if (detector.sample(event.timestamp / 1_000_000, v[0], v[1], v[2])) resumeBubble()
            }
        }
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val shake = sensor != null && sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        if (shake) shakeListener = listener
        toast(if (shake) "TinyFlow snoozed for 10 minutes. Shake to resume."
            else "TinyFlow snoozed for 10 minutes. Open TinyFlow to resume.")
    }

    private val session = Session()
    private var generation = 0L
    private var pressedEditor: Target? = null
    private var bubble: FloatingBubble? = null
    private var sounds: InteractionSounds? = null
    private var processing = false
    private val choreographer by lazy { Choreographer.getInstance() }
    private var scheduled = false
    private val refresh = Choreographer.FrameCallback {
        scheduled = false
        if (bubble != null) update()
    }
    private var timedOut = false
    private val timeout = Runnable {
        timedOut = true
        finishDictation()
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                clearRecent()
                clearInserted()
                hide()
                main.removeCallbacks(lockOff)
                main.postDelayed(lockOff, LOCK_OFF_MS)
            } else {
                main.removeCallbacks(lockOff)
                schedule()
            }
        }
    }
    private val lockOff = Runnable {
        if (MicService.running.value != null) {
            MicService.setEnabled(this, false)
            stopService(Intent(this, MicService::class.java))
        }
    }

    override fun onCreateInputMethod() = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            editorChanged()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editorChanged()
        }
    }

    private fun editorChanged() {
        generation++
        clearInserted()
        bubble?.resetTouch()
        if (session.active) cancelDictation()
        schedule()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (bubble != null) return
        sounds = InteractionSounds(this)
        bubble = FloatingBubble(this, ::beginDictation, ::finishDictation, ::prime, ::discardPrime, ::snooze) {
            if (session.active) {
                cancelDictation()
                sounds?.play(Cue.CANCEL)
            }
        }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        connected.value = true
        if (MicService.enabled(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            Models.pack(this).ready) {
            try {
                startForegroundService(Intent(this, MicService::class.java))
            } catch (_: RuntimeException) {
            }
        }
        scope.launch { snoozeUntil.collect { changeSnooze(it) } }
        scope.launch {
            MicService.running.collect { mic ->
                if (mic == null) {
                    main.removeCallbacks(lockOff)
                    resumeBubble()
                    hide()
                    bubble?.detach()
                } else {
                    bubble?.prepare()
                    schedule()
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) { schedule() }

    private fun schedule() {
        // Merge focus and window events into one query before the next display frame.
        if (scheduled || bubble == null || MicService.running.value == null) return
        scheduled = true
        choreographer.postFrameCallback(refresh)
    }

    // Inspect window bounds and editor metadata only. Never request node trees or surrounding text.
    private val keyboard = Rect()
    private fun target(): Target? {
        if (MicService.running.value == null) return null
        val deadline = snoozeUntil.value
        if (deadline != 0L) {
            if (SystemClock.elapsedRealtime() < deadline) return null
            resumeBubble()
        }
        val method = inputMethod ?: return null
        val editor = method.currentInputEditorInfo ?: return null
        if (!method.currentInputStarted || method.currentInputConnection == null ||
            !isEligible(editor.inputType)) return null
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(android.os.PowerManager::class.java).isInteractive) return null
        val visible = windows
        val app = visible.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?: return null
        val ime = visible.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?: return null
        ime.getBoundsInScreen(keyboard)
        if (keyboard.isEmpty) return null
        return Target(generation, app.id, editor.packageName ?: return null)
    }

    private var openingTop = -1
    private var shown = false
    // Some keyboards report a partially raised window and never send a final bounds event.
    private val settle = Runnable {
        if (shown && target() != null) bubble?.show(keyboard.top)
    }
    private val reveal = Runnable {
        if (target() == null) hide()
        else {
            shown = true
            bubble?.show(keyboard.top)
            main.postDelayed(settle, 220L)
            main.postDelayed(settle, 540L)
        }
    }

    private fun update() {
        val current = target() ?: return hide()
        val wasActive = session.active
        session.refresh(current)
        if (wasActive && !session.active) cancelDictation()
        // Coalesce changing IME bounds while opening, without restarting on unrelated events.
        if (!shown && openingTop != keyboard.top) {
            openingTop = keyboard.top
            main.removeCallbacks(reveal)
            main.postDelayed(reveal, 65L)
        }
    }

    private fun prime() {
        if (session.active) return
        pressedEditor = target() ?: return
        MicService.running.value?.prime()
    }

    private fun discardPrime() {
        pressedEditor = null
        MicService.running.value?.discardPrime()
    }

    private fun beginDictation() {
        if (session.active) return
        val mic = MicService.running.value ?: return hide()
        val current = target() ?: return hide()
        if (pressedEditor != null && pressedEditor != current) return discardPrime()
        pressedEditor = null
        session.start(current)
        timedOut = false
        clearRecent()
        bubble?.listening(true)
        sounds?.play(Cue.START)
        main.postDelayed(timeout, 5 * 60_000L)
        mic.dictate({ bubble?.level(it) }, ::insert, ::cancelDictation,
            { text, committed -> bubble?.caption(text, committed) }) {
            if (VoicePrefs.autoFinish(this) && bubble?.holding != true) finishDictation()
        }
    }

    private fun finishDictation() {
        if (processing || !session.active) return
        main.removeCallbacks(timeout)
        processing = true
        bubble?.processing()
        val mic = MicService.running.value ?: return cancelDictation()
        mic.finish()
        if (!timedOut) sounds?.play(Cue.ACCEPT)
    }

    // Text this service has inserted into the current editor, used by editing commands without reading
    // surrounding text. Cleared on focus changes, cuts, pastes, or screen lock.
    private val inserted = StringBuilder()
    private var lastChunk = 0

    private fun clearInserted() {
        inserted.setLength(0)
        lastChunk = 0
    }

    private fun trackInserted(value: String) {
        inserted.append(value)
        if (inserted.length > 8192) inserted.delete(0, inserted.length - 4096)
        lastChunk = value.length
    }

    private fun insert(text: String) {
        if (!processing) return
        val info = inputMethod?.currentInputEditorInfo
        val valid = session.confirm(target())
        cancelDictation()
        if (!valid) {
            toast("Editor changed. Nothing inserted.")
            return
        }
        val terminal = isTerminalLike(info?.inputType ?: 0)
        val action = Utterance.process(text, VoicePrefs.commands(this), VoicePrefs.rules(this), terminal,
            VoicePrefs.fillers(this))
        if (action == null) {
            toast("No speech detected. Try again.")
            return
        }
        val connection = inputMethod?.currentInputConnection
        if (action is VoiceAction.Text) {
            recent.value = action.value
            expiry.postDelayed(forget, 120_000)
            if (timedOut) {
                toast("Five-minute limit reached. Copy your text from TinyFlow within two minutes.")
                return
            }
            if (connection == null) {
                toast("Copy the transcript from TinyFlow.")
                return
            }
            val value = Utterance.spacingBefore(inserted, action.value) + action.value
            connection.commitText(value, 1, null)
            trackInserted(value)
            return
        }
        if (timedOut) return
        if (connection == null) {
            toast("Editor changed. Nothing inserted.")
            return
        }
        runCommand(connection, action)
    }

    private fun runCommand(connection: InputMethod.AccessibilityInputConnection, action: VoiceAction) {
        when (action) {
            is VoiceAction.Text -> Unit
            VoiceAction.UndoLast -> {
                if (lastChunk <= 0) {
                    toast("Nothing to delete.")
                } else {
                    connection.deleteSurroundingText(lastChunk, 0)
                    inserted.setLength((inserted.length - lastChunk).coerceAtLeast(0))
                    lastChunk = 0
                }
            }
            VoiceAction.DeleteWord -> {
                val text = inserted.toString()
                val trimmed = text.trimEnd()
                var wordStart = trimmed.length
                while (wordStart > 0 && !trimmed[wordStart - 1].isWhitespace()) wordStart--
                val count = text.length - wordStart
                if (count <= 0) {
                    toast("Nothing to delete.")
                } else {
                    connection.deleteSurroundingText(count, 0)
                    inserted.setLength(wordStart)
                    lastChunk = 0
                }
            }
            VoiceAction.Backspace -> {
                connection.deleteSurroundingText(1, 0)
                if (inserted.isNotEmpty()) inserted.setLength(inserted.length - 1)
                lastChunk = 0
            }
            VoiceAction.ClearField -> {
                connection.performContextMenuAction(android.R.id.selectAll)
                connection.commitText("", 1, null)
                clearInserted()
            }
            VoiceAction.SelectAll -> {
                connection.performContextMenuAction(android.R.id.selectAll)
                clearInserted()
            }
            VoiceAction.Copy -> connection.performContextMenuAction(android.R.id.copy)
            VoiceAction.Cut -> {
                connection.performContextMenuAction(android.R.id.cut)
                clearInserted()
            }
            VoiceAction.Paste -> {
                connection.performContextMenuAction(android.R.id.paste)
                clearInserted()
            }
            VoiceAction.Enter -> {
                val info = inputMethod?.currentInputEditorInfo
                val actionId = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
                if (!isTerminalLike(info?.inputType ?: 0) &&
                    actionId != EditorInfo.IME_ACTION_NONE && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                    connection.performEditorAction(actionId)
                } else {
                    connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
                trackInserted("\n")
            }
        }
    }

    private fun cancelDictation(message: String? = null) {
        main.removeCallbacks(timeout)
        session.cancel()
        processing = false
        MicService.running.value?.cancel()
        bubble?.listening(false)
        message?.let(::toast)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun hide() {
        main.removeCallbacks(reveal)
        main.removeCallbacks(settle)
        openingTop = -1
        shown = false
        bubble?.hide()
        if (session.active) cancelDictation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hide()
        bubble?.resetBounds()
        schedule()
    }

    override fun onInterrupt() = hide()

    private fun disconnect() {
        if (bubble == null) return
        connected.value = false
        resumeBubble()
        changeSnooze(0L)
        clearRecent()
        hide()
        if (scheduled) choreographer.removeFrameCallback(refresh)
        scheduled = false
        bubble?.detach()
        bubble = null
        sounds?.close()
        sounds = null
        unregisterReceiver(screen)
        main.removeCallbacksAndMessages(null)
        scope.coroutineContext.cancelChildren()
        stopService(Intent(this, MicService::class.java))
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        scope.cancel()
        super.onDestroy()
    }
}

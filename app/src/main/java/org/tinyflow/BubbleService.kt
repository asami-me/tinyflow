// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.*
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.*
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.KeyEvent
import android.view.WindowManager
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
        private const val CONFIG_GRACE_MS = 3500L
        private const val EDITOR_GRACE_MS = 800L
        private const val REBIND_GRACE_MS = 2500L
        private const val TARGET_GRACE_MS = 2000L
        private const val INSERT_GRACE_MS = 1200L
        fun clearRecent() {
            expiry.removeCallbacks(forget)
            recent.value = null
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val power by lazy { getSystemService(android.os.PowerManager::class.java) }
    private val windowsManager by lazy { getSystemService(WindowManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private var shakeListener: SensorEventListener? = null
    private var lockedAt = 0L
    private val wake = Runnable { resumeBubble() }

    private fun snooze() {
        if (session.active || MicService.running.value == null) return
        snoozeUntil.value = SystemClock.elapsedRealtime() + 600_000L
    }

    private fun unregisterShake() {
        shakeListener?.let { sensors.unregisterListener(it) }
        shakeListener = null
    }

    private fun registerShake(): Boolean {
        unregisterShake()
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        val detector = ShakeDetector()
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (shakeListener !== this) return
                val v = event.values
                if (detector.sample(event.timestamp / 1_000_000, v[0], v[1], v[2])) resumeBubble()
            }
        }
        val shake = sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        if (shake) shakeListener = listener
        return shake
    }

    /** Wall-clock snooze timer; sensors and timers are paused while the screen is off. */
    private fun armSnooze(registerSensor: Boolean): Boolean {
        main.removeCallbacks(wake)
        unregisterShake()
        val until = snoozeUntil.value
        if (until == 0L) return false
        val remaining = until - SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            resumeBubble()
            return false
        }
        main.postDelayed(wake, remaining)
        return registerSensor && power.isInteractive && !keyguard.isKeyguardLocked && registerShake()
    }

    private fun changeSnooze(until: Long) {
        main.removeCallbacks(wake)
        unregisterShake()
        if (until == 0L) {
            schedule()
            return
        }
        hide()
        val shake = armSnooze(registerSensor = true)
        toast(if (shake) "TinyFlow snoozed for 10 minutes. Shake to resume."
            else "TinyFlow snoozed for 10 minutes. Open TinyFlow to resume.")
    }

    private val session = Session()
    private var generation = 0L
    private var reconfiguring = false
    private var pendingEditorChange = false
    private var sessionWidth = 0
    private var sessionHeight = 0
    private var rebindUntil = 0L
    private var allowSameWindowRebind = false
    private var targetLostAt = 0L
    private var pressedEditor: Target? = null
    private var bubble: FloatingBubble? = null
    private var sounds: InteractionSounds? = null
    private var processing = false
    private var pendingInsert: String? = null
    private var insertUntil = 0L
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
                lockedAt = SystemClock.elapsedRealtime()
                main.removeCallbacks(lockOff)
                main.postDelayed(lockOff, LOCK_OFF_MS)
                // Stop sensor polling and sleep-prone timers while the screen is off; resume on screen on.
                main.removeCallbacks(wake)
                unregisterShake()
                return
            }
            val now = SystemClock.elapsedRealtime()
            val locked = lockedAt
            if (locked != 0L && now - locked >= LOCK_OFF_MS) {
                lockedAt = 0L
                main.removeCallbacks(lockOff)
                stopForLock()
            } else if (intent.action == Intent.ACTION_USER_PRESENT || !keyguard.isKeyguardLocked) {
                lockedAt = 0L
                main.removeCallbacks(lockOff)
            } else if (locked != 0L) {
                main.removeCallbacks(lockOff)
                main.postDelayed(lockOff, (LOCK_OFF_MS - (now - locked)).coerceAtLeast(0L))
            }
            schedule()
            if (snoozeUntil.value != 0L) armSnooze(registerSensor = true)
        }
    }
    private val lockOff: Runnable = Runnable {
        if (lockedAt == 0L) return@Runnable
        val remaining = LOCK_OFF_MS - (SystemClock.elapsedRealtime() - lockedAt)
        if (remaining > 0L) {
            main.postDelayed(lockOff, remaining)
            return@Runnable
        }
        lockedAt = 0L
        stopForLock()
    }

    private fun stopForLock() {
        if (MicService.running.value != null) {
            MicService.setEnabled(this, false)
            stopService(Intent(this, MicService::class.java))
        }
    }

    override fun onCreateInputMethod() = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            editorChanged(restarting)
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editorChanged(false)
        }
    }

    private fun editorChanged(restarting: Boolean = false) {
        generation++
        if (!(session.active && restarting && bubble?.holding == true)) bubble?.resetTouch()
        if (session.active) {
            Log.w("TinyFlow", "editorChanged active restarting=$restarting reconfig=$reconfiguring")
            // Fold/unfold or an IME restart bumps generation/window id. Keep the session alive
            // briefly; update() rebinds it if the same logical field comes back.
            pendingEditorChange = true
            if (reconfiguring) {
                // configSettle is already armed by enterReconfig().
            } else if (restarting) {
                allowSameWindowRebind = true
                val deadline = SystemClock.elapsedRealtime() + REBIND_GRACE_MS
                if (deadline > rebindUntil) rebindUntil = deadline
                main.removeCallbacks(editorSettle)
                main.removeCallbacks(rebindCheck)
                main.postDelayed(rebindCheck, REBIND_GRACE_MS)
            } else {
                allowSameWindowRebind = false
                main.removeCallbacks(editorSettle)
                main.postDelayed(editorSettle, EDITOR_GRACE_MS)
            }
            schedule()
            return
        }
        clearInserted()
        schedule()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (bubble != null) return
        sounds = InteractionSounds(this)
        bubble = FloatingBubble(this, ::beginDictation, ::finishDictation, ::prime, ::discardPrime,
            ::snooze, ::switchLanguage) {
            if (session.active) {
                cancelDictation()
                sounds?.play(Cue.CANCEL)
            }
        }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        connected.value = true
        if (MicService.enabled(this)) MicService.start(this)
        scope.launch { snoozeUntil.collect { changeSnooze(it) } }
        scope.launch {
            MicService.running.collect { mic ->
                if (mic == null) {
                    lockedAt = 0L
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
        if (keyguard.isKeyguardLocked || !power.isInteractive) return null
        val visible = windows
        val app = visible.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?: return null
        val ime = visible.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?: return null
        ime.getBoundsInScreen(keyboard)
        if (keyboard.isEmpty) return null
        return Target(generation, app.id, editor.packageName ?: return null,
            editor.inputType, editor.fieldId, app.displayId,
            editor.imeOptions and EditorInfo.IME_MASK_ACTION)
    }

    private var openingTop = -1
    private var shown = false
    // Some keyboards report a partially raised window and never send a final bounds event.
    private val settle = Runnable {
        if (shown && target() != null) bubble?.show(keyboard.top)
    }
    private val retry: Runnable = Runnable { schedule() }
    private val rebindCheck: Runnable = Runnable {
        if (session.active && processing) {
            main.removeCallbacks(rebindCheck)
            main.postDelayed(rebindCheck, 200L)
            return@Runnable
        }
        val wasSameWindow = allowSameWindowRebind
        rebindUntil = 0L
        allowSameWindowRebind = false
        if (session.active && pendingEditorChange && !reconfiguring) {
            val current = target()
            val original = session.target
            if (current != null && original != null && original.sameEditor(current) &&
                (wasSameWindow || original.windowId != current.windowId || original.displayId != current.displayId)) {
                finishRebind(current, keepReconfigGrace = false)
                update()
            } else {
                clearInserted()
                cancelDictation("Editor changed. Nothing inserted.")
                schedule()
            }
            return@Runnable
        }
        if (session.active && target() == null) {
            clearInserted()
            cancelDictation("Editor changed. Nothing inserted.")
            return@Runnable
        }
        schedule()
    }
    private val reveal = Runnable {
        if (target() == null) {
            if (session.active) {
                main.removeCallbacks(retry)
                main.postDelayed(retry, 120L)
            } else hide()
        } else {
            shown = true
            bubble?.show(keyboard.top)
            main.postDelayed(settle, 220L)
            main.postDelayed(settle, 540L)
        }
    }

    private val editorSettle: Runnable = Runnable {
        if (!pendingEditorChange || reconfiguring || !session.active) return@Runnable
        if (processing) {
            main.removeCallbacks(editorSettle)
            main.postDelayed(editorSettle, 200L)
            return@Runnable
        }
        val grace = rebindUntil - SystemClock.elapsedRealtime()
        if (grace > 0L) {
            main.removeCallbacks(editorSettle)
            main.postDelayed(editorSettle, grace + 50L)
            return@Runnable
        }
        clearInserted()
        cancelDictation("Editor changed. Nothing inserted.")
        schedule()
    }

    private val configSettle: Runnable = Runnable {
        if (!session.active || !(reconfiguring || pendingEditorChange)) return@Runnable
        if (processing) {
            main.removeCallbacks(configSettle)
            main.postDelayed(configSettle, 200L)
            return@Runnable
        }
        val current = target()
        val original = session.target
        if (current != null && original != null && original.sameEditor(current)) {
            finishRebind(current)
            update()
        } else {
            clearInserted()
            cancelDictation("Editor changed. Nothing inserted.")
            schedule()
        }
    }

    private fun rebindGrace(): Boolean =
        rebindUntil != 0L && SystemClock.elapsedRealtime() < rebindUntil

    private fun settling(): Boolean = reconfiguring || pendingEditorChange || rebindGrace()

    private fun canRetarget(original: Target?, current: Target?): Boolean {
        if (original == null || current == null || !original.sameEditor(current)) return false
        if (reconfiguring) return true
        if (!rebindGrace()) return false
        // Same-window non-restarting field changes (e.g. Compose/WebView fields with fieldId == 0)
        // must fail closed rather than retargeting to a sibling field during post-fold grace.
        return allowSameWindowRebind || original.windowId != current.windowId ||
            original.displayId != current.displayId
    }

    private fun displayChanged(): Boolean {
        val b = windowsManager.currentWindowMetrics.bounds
        return sessionWidth != 0 && (b.width() != sessionWidth || b.height() != sessionHeight)
    }

    private fun rememberDisplay() {
        val b = windowsManager.currentWindowMetrics.bounds
        sessionWidth = b.width()
        sessionHeight = b.height()
    }

    private fun enterReconfig() {
        rememberDisplay()
        clearTargetLoss()
        reconfiguring = true
        pendingEditorChange = false
        allowSameWindowRebind = false
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(configSettle)
        main.removeCallbacks(retry)
        main.postDelayed(configSettle, CONFIG_GRACE_MS)
        main.removeCallbacks(reveal)
        main.removeCallbacks(settle)
        openingTop = -1
        shown = false
        bubble?.hide()
        bubble?.resetBounds()
    }

    private fun clearTargetLoss() {
        targetLostAt = 0L
        main.removeCallbacks(targetLostCheck)
    }

    private val targetLostCheck: Runnable = Runnable {
        targetLostAt = 0L
        if (session.active && target() == null) {
            if (processing) {
                main.removeCallbacks(targetLostCheck)
                main.postDelayed(targetLostCheck, 200L)
                return@Runnable
            }
            Log.w("TinyFlow", "target lost past grace")
            clearInserted()
            cancelDictation("Editor changed. Nothing inserted.")
        } else schedule()
    }

    private fun finishRebind(current: Target, keepReconfigGrace: Boolean = reconfiguring) {
        session.retarget(current)
        rememberDisplay()
        clearTargetLoss()
        reconfiguring = false
        pendingEditorChange = false
        allowSameWindowRebind = false
        main.removeCallbacks(configSettle)
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(retry)
        main.removeCallbacks(rebindCheck)
        if (keepReconfigGrace) {
            rebindUntil = SystemClock.elapsedRealtime() + REBIND_GRACE_MS
            main.postDelayed(rebindCheck, REBIND_GRACE_MS)
        } else {
            rebindUntil = 0L
        }
    }

    private fun update() {
        if (session.active && displayChanged()) enterReconfig()
        val current = target()
        if (current == null) {
            if (session.active) {
                if (processing) {
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                }
                if (settling()) {
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (targetLostAt == 0L) {
                    targetLostAt = now
                    Log.w("TinyFlow", "target momentarily missing; waiting up to ${TARGET_GRACE_MS}ms")
                    main.removeCallbacks(targetLostCheck)
                    main.postDelayed(targetLostCheck, TARGET_GRACE_MS)
                }
                if (now - targetLostAt < TARGET_GRACE_MS) {
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                }
                targetLostAt = 0L
                Log.w("TinyFlow", "target lost past grace")
                clearInserted()
                cancelDictation("Editor changed. Nothing inserted.")
                schedule()
                return
            }
            return hide()
        }
        if (session.active && targetLostAt != 0L) clearTargetLoss()
        if (session.active) {
            val original = session.target
            if (original != current) {
                val movedDisplay = original != null && original.sameEditor(current) &&
                    (original.displayId != current.displayId || displayChanged())
                if (movedDisplay && !reconfiguring) enterReconfig()
                if (canRetarget(original, current)) {
                    finishRebind(current)
                } else if (processing) {
                    // A transcript is being finalized; let attemptInsert resolve the target and
                    // preserve the text instead of cancelling silently under it.
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                } else {
                    Log.w("TinyFlow", "editor target changed; cancelling active dictation")
                    clearInserted()
                    cancelDictation("Editor changed. Nothing inserted.")
                    return
                }
            } else if (reconfiguring || pendingEditorChange) {
                finishRebind(current)
            }
        } else {
            session.refresh(current)
        }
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
        reconfiguring = false
        pendingEditorChange = false
        rebindUntil = 0L
        allowSameWindowRebind = false
        main.removeCallbacks(configSettle)
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(retry)
        main.removeCallbacks(rebindCheck)
        session.start(current)
        rememberDisplay()
        clearTargetLoss()
        pendingInsert = null
        insertUntil = 0L
        main.removeCallbacks(insertRetry)
        processing = false
        timedOut = false
        clearRecent()
        bubble?.listening(true)
        sounds?.play(Cue.START)
        main.postDelayed(timeout, 5 * 60_000L)
        mic.dictate({ bubble?.level(it) }, ::insert, ::cancelDictation,
            { text, committed -> bubble?.caption(text, committed) },
            onEou = {
                if (VoicePrefs.autoFinish(this) && bubble?.holding != true) finishDictation()
            },
            onLanguage = { badge, switchable -> bubble?.language(badge, switchable) })
    }

    private fun switchLanguage() {
        if (!session.active || processing) return
        MicService.running.value?.switchLanguage()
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

    private fun fillersEnabled(detectedCode: String? = null): Boolean {
        if (!VoicePrefs.fillers(this)) return false
        if (!detectedCode.isNullOrBlank()) {
            val base = detectedCode.substringBefore('-').substringBefore('_').lowercase()
            return base == "en" || base == "ar"
        }
        val languages = if (Models.isAuto(this)) Models.autoLanguages(this) else listOf(Models.selected(this))
        // Filler tokens are English/Arabic hesitation sounds; do not apply them to other language packs.
        return languages.any { it.supportsFillerRemoval }
    }

    private fun insert(text: String) {
        if (!processing) {
            Log.w("TinyFlow", "insert ignored: not processing")
            return
        }
        pendingInsert = text
        insertUntil = SystemClock.elapsedRealtime() + INSERT_GRACE_MS
        main.removeCallbacks(insertRetry)
        attemptInsert()
    }

    private val insertRetry: Runnable = Runnable { attemptInsert() }

    private fun rejectInsert(text: String, info: EditorInfo?, reason: String) {
        val detectedCode = MicService.running.value?.lastLanguageCode
        pendingInsert = null
        insertUntil = 0L
        main.removeCallbacks(insertRetry)
        cancelDictation()
        val terminal = isTerminalLike(info?.inputType ?: 0)
        val action = Utterance.process(text, VoicePrefs.commands(this), VoicePrefs.rules(this), terminal,
            fillersEnabled(detectedCode))
        if (action is VoiceAction.Text) {
            recent.value = action.value
            expiry.removeCallbacks(forget)
            expiry.postDelayed(forget, 120_000)
        }
        Log.w("TinyFlow", "insert rejected: $reason, text=${action is VoiceAction.Text}")
        toast(if (action is VoiceAction.Text) "Editor changed. Copy your transcript from TinyFlow."
            else "Editor changed. Nothing inserted.")
    }

    private fun deferOrRejectInsert(text: String, info: EditorInfo?, reason: String, definite: Boolean) {
        if (!definite && SystemClock.elapsedRealtime() < insertUntil) {
            main.removeCallbacks(insertRetry)
            main.postDelayed(insertRetry, 80L)
            return
        }
        rejectInsert(text, info, reason)
    }

    private fun attemptInsert() {
        val text = pendingInsert ?: return
        if (!processing || !session.active) {
            pendingInsert = null
            insertUntil = 0L
            return
        }
        val current = target()
        val original = session.target
        val info = inputMethod?.currentInputEditorInfo
        val connection = inputMethod?.currentInputConnection
        val matches = current != null && original != null &&
            (current == original || canRetarget(original, current))
        if (!matches) {
            val definite = current != null && !reconfiguring
            deferOrRejectInsert(text, info, if (current != null) "editor changed" else "target missing",
                definite)
            return
        }
        if (connection == null) {
            deferOrRejectInsert(text, info, "no input connection", false)
            return
        }
        val detectedCode = MicService.running.value?.lastLanguageCode
        pendingInsert = null
        insertUntil = 0L
        main.removeCallbacks(insertRetry)
        if (current != original) {
            Log.w("TinyFlow", "insert retargeted same editor")
            session.retarget(current)
        }
        val valid = session.confirm(current)
        cancelDictation()
        val terminal = isTerminalLike(info?.inputType ?: 0)
        val action = Utterance.process(text, VoicePrefs.commands(this), VoicePrefs.rules(this), terminal,
            fillersEnabled(detectedCode))
        if (action is VoiceAction.Text) {
            recent.value = action.value
            expiry.removeCallbacks(forget)
            expiry.postDelayed(forget, 120_000)
        }
        if (!valid) {
            Log.w("TinyFlow", "insert rejected: confirm failed, text=${action is VoiceAction.Text}")
            toast(if (action is VoiceAction.Text) "Editor changed. Copy your transcript from TinyFlow."
                else "Editor changed. Nothing inserted.")
            return
        }
        if (action == null) {
            Log.w("TinyFlow", "insert skipped: no speech")
            toast("No speech detected. Try again.")
            return
        }
        if (action is VoiceAction.Text) {
            if (timedOut) {
                Log.w("TinyFlow", "insert skipped: five-minute limit")
                toast("Five-minute limit reached. Copy your text from TinyFlow within two minutes.")
                return
            }
            val value = Utterance.spacingBefore(inserted, action.value) + action.value
            runCatching { connection.commitText(value, 1, null) }.onSuccess {
                trackInserted(value)
            }.onFailure {
                Log.w("TinyFlow", "insert commit failed", it)
                toast("Could not insert text. Copy your transcript from TinyFlow.")
            }
            return
        }
        if (timedOut) return
        runCatching { runCommand(connection, action) }.onFailure {
            Log.w("TinyFlow", "command failed", it)
            toast("Could not complete the command. Copy your transcript from TinyFlow.")
        }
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
        if (session.active) Log.w("TinyFlow", "cancelDictation active processing=$processing reason=${message ?: "silent"}")
        main.removeCallbacks(timeout)
        main.removeCallbacks(configSettle)
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(retry)
        main.removeCallbacks(rebindCheck)
        main.removeCallbacks(targetLostCheck)
        main.removeCallbacks(insertRetry)
        pendingInsert = null
        insertUntil = 0L
        if (pendingEditorChange && !reconfiguring && !rebindGrace()) clearInserted()
        reconfiguring = false
        pendingEditorChange = false
        rebindUntil = 0L
        allowSameWindowRebind = false
        targetLostAt = 0L
        session.cancel()
        processing = false
        MicService.running.value?.cancel()
        bubble?.listening(false)
        message?.let(::toast)
    }

    private fun toast(message: String) = Toast.makeText(this, message,
        if (message.length > 45) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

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
        if (session.active) enterReconfig() else hide()
        bubble?.resetBounds()
        schedule()
    }

    override fun onInterrupt() = hide()

    private fun disconnect() {
        if (bubble == null) return
        connected.value = false
        lockedAt = 0L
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

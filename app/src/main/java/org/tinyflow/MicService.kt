// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.abs
import kotlin.math.sqrt

interface DictationController {
    fun prime() {}
    fun discardPrime() {}
    fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
                partial: (String, Int) -> Unit = { _, _ -> }, onEou: () -> Unit = {})
    fun finish()
    fun cancel()
    fun unloadModels() {}
}

private class EnginePaused : Exception()

/** One queue per touch. No inference or persistence until a tap or hold is confirmed. */
private class Capture(val id: Long) {
    val frames = ArrayBlockingQueue<ShortArray>(200)
    val eos = ShortArray(0)
    var level: ((Float) -> Unit)? = null
    var error: ((String) -> Unit)? = null
    var failure: String? = null
}
class MicService : Service(), DictationController {
    companion object {
        internal val running = MutableStateFlow<DictationController?>(null)
        private const val CHANNEL = "bubble"
        private const val STOP = "org.tinyflow.STOP"
        private const val RATE = 16000
        private const val PREFS = "bubble_service"
        private const val ENABLED = "enabled"
        private const val IDLE_UNLOAD_MS = 5 * 60_000L
        private const val DETECT_FIRST = 16000 * 3 / 2
        private const val DETECT_STEP = 8000
        private const val DETECT_MAX = 16000 * 5
        private const val DETECT_ACCEPT = 0.5f
        private const val DETECT_WAIT = 16000 * 4
        private const val LID_MAX_SAMPLES = 16000 * 30
        private const val AUTO_FINISH_MS = 6_000L

        /** User intent, persisted so the bubble can return after an accessibility service rebind. */
        fun enabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(ENABLED, on) }
        }

        /** Single checked entry point so callers never hand the OS a foreground start that bails out early. */
        fun start(context: Context): Boolean {
            val app = context.applicationContext
            if (!BubbleService.connected.value) return false
            if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED) return false
            if (!Models.isReady(app)) return false
            return try {
                ContextCompat.startForegroundService(app, Intent(app, MicService::class.java))
                true
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    private val capture = Executors.newSingleThreadExecutor()
    private val inference = Executors.newSingleThreadExecutor()
    private var decoder: Decoder? = null
    private var decoderPack: String? = null
    private var lid = 0L
    private var lidFailed = false
    private val pack get() = Models.pack(this)
    @Volatile private var recording = false
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    private var listening = false
    private var pending: Capture? = null
    @Volatile private var idleSince = 0L
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (pending != null || listening || idleSince <= 0L) return
            main.removeCallbacks(unload)
            main.post(unload)
        }
    }
    private val expirePrime = Runnable { discardPrime() }
    private val unload: Runnable = Runnable {
        val at = generation
        val remaining = IDLE_UNLOAD_MS - (SystemClock.elapsedRealtime() - idleSince)
        if (remaining > 0L) {
            main.postDelayed(unload, remaining)
            return@Runnable
        }
        inference.execute {
            if (generation == at) {
                runCatching { closeDecoder() }
                runCatching { unloadLid() }
            }
        }
    }

    private fun unloadLid() {
        if (lid != 0L) {
            runCatching { TinyAsr.lidUnload(lid) }
            lid = 0L
        }
        lidFailed = false
    }

    private fun closeDecoder() {
        runCatching { decoder?.close() }
        decoder = null
        decoderPack = null
    }

    private fun engineFor(app: Context, language: Language): Decoder {
        val target = Models.pack(app, language)
        val key = target.asr.path
        if (decoderPack != key) {
            closeDecoder()
            if (EngineGuard.blocked(app, language.model)) throw EnginePaused()
            EngineGuard.loading(app, language.model)
            try {
                decoder = Decoder(target)
                decoderPack = key
                EngineGuard.success(app)
            } catch (t: Throwable) {
                closeDecoder()
                EngineGuard.success(app)
                throw t
            }
        }
        return decoder!!
    }

    private fun detectLanguage(app: Context, parts: List<ShortArray>,
                               languages: List<Language>): Pair<Language?, Float> {
        if (lidFailed) return null to 0f
        if (lid == 0L) {
            val loaded = runCatching {
                val first = Models.pack(app, languages.first())
                Models.ensureRuntime(app, first.root)
                TinyAsr.lidLoad(File(first.root, Models.lid.name).path, File(first.root, Models.vad.name).path)
            }.onFailure { Log.w("TinyFlow", "lidLoad failed", it) }.getOrDefault(0L)
            lid = loaded
            if (lid == 0L) {
                lidFailed = true
                return null to 0f
            }
        }
        // Only the newest 30 s can matter to TinyLID (and the JNI wrapper caps at 30 s anyway).
        // Copy a bounded tail instead of reallocating and copying the whole utterance on every poll;
        // this also lets late speech after a long thinking pause be detected.
        var available = 0
        for (part in parts) available += part.size
        val count = minOf(available, LID_MAX_SAMPLES)
        if (count <= 0) return null to 0f
        val pcm = ShortArray(count)
        var write = count
        for (i in parts.indices.reversed()) {
            if (write == 0) break
            val part = parts[i]
            if (part.isEmpty()) continue
            val take = minOf(part.size, write)
            part.copyInto(pcm, write - take, part.size - take, part.size)
            write -= take
        }
        if (write != 0) return null to 0f
        val candidates = languages.joinToString(",") { it.code }
        val detected = runCatching { TinyAsr.lidDetect(lid, pcm, count, candidates) }
            .onFailure { Log.w("TinyFlow", "lidDetect failed", it) }
            .getOrDefault("")
        val code = detected.substringBefore('|').trim()
        val score = detected.substringAfter('|', "").toFloatOrNull() ?: 0f
        val match = languages.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: languages.firstOrNull {
                it.code.substringBefore('-').substringBefore('_')
                    .equals(code.substringBefore('-').substringBefore('_'), ignoreCase = true)
            }
        return match to score
    }

    private fun scheduleUnload() {
        main.removeCallbacks(unload)
        idleSince = SystemClock.elapsedRealtime()
        main.postDelayed(unload, IDLE_UNLOAD_MS)
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON), RECEIVER_NOT_EXPORTED)
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!BubbleService.connected.value) {
            bailOut(null)
            return START_NOT_STICKY
        }
        if (running.value === this) return START_NOT_STICKY
        if (!Models.isReady(this)) {
            bailOut("Import your language pack in TinyFlow first.")
            return START_NOT_STICKY
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            bailOut("Allow microphone access and start TinyFlow again.")
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating bubble", NotificationManager.IMPORTANCE_LOW)
        )
        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            running.value = this
            BubbleTileService.notifyChanged(this)
        } catch (_: SecurityException) {
            Toast.makeText(this, "Allow microphone access and start TinyFlow again.", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val stop = PendingIntent.getService(this, 0, Intent(this, MicService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle(if (listening) "TinyFlow is listening" else "TinyFlow bubble is on")
            .setContentText(if (listening) {
                val lang = if (Models.isAuto(this)) "Auto-detect" else pack.language.label
                "Offline dictation · $lang"
            } else "Microphone idle")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build()).build()
    }

    private fun bailOut(message: String?) {
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        // A foreground start must observe startForeground() before stopping, even on an early bailout.
        runCatching { startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun setListening(value: Boolean) {
        if (listening == value) return
        listening = value
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            getSystemService(NotificationManager::class.java).notify(1, notification())
        }
    }

    override fun prime() {
        if (pending != null || listening) return
        main.removeCallbacks(unload)
        val stream = Capture(++generation)
        pending = stream
        main.postDelayed(expirePrime, 1000)
        recording = true
        val id = stream.id
        val frames = stream.frames
        fun fail(message: String) {
            main.post {
                if (generation == id) {
                    stream.failure = message
                    stream.error?.invoke(message)
                }
            }
        }

        capture.execute {
            var recorder: AudioRecord? = null
            try {
                if (generation != id || !recording) return@execute
                check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                val format = AudioFormat.ENCODING_PCM_16BIT
                val channel = AudioFormat.CHANNEL_IN_MONO
                val minimum = AudioRecord.getMinBufferSize(RATE, channel, format)
                check(minimum > 0)
                val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    channel, format, maxOf(minimum, 16000))
                recorder = audio
                if (generation != id || !recording) return@execute
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                while (generation == id && recording) {
                    val frame = ShortArray(RATE / 20)
                    val n = audio.read(frame, 0, frame.size)
                    check(n > 0)
                    if (frames.remainingCapacity() <= 1) {
                        fail("Speech recognition fell behind. Try a shorter recording.")
                        break
                    }
                    var power = 0.0
                    for (i in 0 until n) power += frame[i].toDouble() * frame[i]
                    val amplitude = (sqrt(power / n) / 4500).coerceAtMost(1.0).toFloat()
                    frames.add(if (n == frame.size) frame else frame.copyOf(n))
                    main.post { if (id == generation && recording) stream.level?.invoke(amplitude) }
                }
            } catch (t: Throwable) {
                Log.w("TinyFlow", "capture failed", t)
                fail(if (t is OutOfMemoryError) "Not enough memory. Try a shorter recording."
                    else "Microphone unavailable. Check access or close other recording apps.")
            } finally {
                recorder?.release()
                frames.offer(stream.eos)
            }
        }
    }

    override fun discardPrime() {
        if (pending != null) cancel()
    }

    override fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
                         partial: (String, Int) -> Unit, onEou: () -> Unit) {
        if (pending == null) prime()
        main.removeCallbacks(unload)
        idleSince = 0L
        val stream = pending ?: return error("Microphone is busy.")
        pending = null
        main.removeCallbacks(expirePrime)
        stream.failure?.let { return error(it) }
        stream.level = level
        stream.error = error
        val app = applicationContext
        val selectedPack = pack
        val auto = Models.isAuto(app)
        val autoLanguages = if (auto) Models.autoLanguages(app) else emptyList()
        val fixed = when {
            autoLanguages.size == 1 -> autoLanguages.first()
            auto -> selectedPack.language.takeIf { selectedPack.ready && it in autoLanguages }
                ?: autoLanguages.firstOrNull() ?: selectedPack.language
            else -> selectedPack.language
        }
        val orderedAuto = (listOfNotNull(selectedPack.language.takeIf { it in autoLanguages }) + autoLanguages)
            .distinctBy { it.code }
        val detect = auto && orderedAuto.size > 1
        val context = VoicePrefs.context(app)
        setListening(true)
        val id = stream.id
        fun fail(message: String) {
            main.post { if (generation == id) error(message) }
        }
        inference.execute {
            if (id != generation) return@execute
            try {
                lidFailed = false
                var language = fixed
                var source: () -> ShortArray? = { stream.frames.take().takeUnless { it === stream.eos } }
                if (detect) {
                    val buffered = ArrayList<ShortArray>()
                    var total = 0
                    var consumed = 0
                    var ended = false
                    var nextCheck = DETECT_FIRST
                    var chosen: Language? = null
                    var latestLang: Language? = null
                    var latestScore = -1f
                    var speechAt = -1
                    var lastCheckedTotal = -1
                    var sawAudio = false
                    // Keep a rolling window only until speech is first detected; after that keep the full
                    // utterance so thinking pauses do not drop earlier words before the language is chosen.
                    while (generation == id) {
                        val chunk = stream.frames.take()
                        if (chunk === stream.eos) {
                            ended = true
                            break
                        }
                        buffered.add(chunk)
                        total += chunk.size
                        consumed += chunk.size
                        if (!sawAudio) {
                            for (sample in chunk) {
                                if (abs(sample.toInt()) > 150) {
                                    sawAudio = true
                                    break
                                }
                            }
                        }
                        if (speechAt < 0 && !sawAudio) {
                            while (buffered.size > 1 && total > DETECT_MAX) {
                                total -= buffered.removeAt(0).size
                            }
                        }
                        if (consumed >= nextCheck && sawAudio) {
                            val (lang, score) = detectLanguage(app, buffered, orderedAuto)
                            lastCheckedTotal = total
                            if (lidFailed) break
                            if (lang != null) {
                                latestLang = lang
                                latestScore = score
                                if (speechAt < 0) speechAt = consumed
                            }
                            if (latestLang != null && (latestScore >= DETECT_ACCEPT ||
                                    (speechAt >= 0 && consumed - speechAt >= DETECT_WAIT))) {
                                chosen = latestLang
                                break
                            }
                            nextCheck = consumed + DETECT_STEP
                        }
                    }
                    if (generation != id) return@execute
                    if (chosen == null && !lidFailed && total > 0 && total != lastCheckedTotal) {
                        val (lang, score) = detectLanguage(app, buffered, orderedAuto)
                        if (lang != null) {
                            latestLang = lang
                            latestScore = score
                        }
                    }
                    chosen = chosen ?: latestLang
                    language = chosen ?: fixed
                    val iterator = buffered.iterator()
                    var finished = ended
                    source = {
                        when {
                            iterator.hasNext() -> iterator.next()
                            finished -> null
                            else -> {
                                val next = stream.frames.take()
                                if (next === stream.eos) {
                                    finished = true
                                    null
                                } else next
                            }
                        }
                    }
                }
                val engine = engineFor(app, language)
                val rawSource = source
                val autoFinish = VoicePrefs.autoFinish(app)
                var transcriptActivityAt = 0L
                var sawSpeech = false
                var reportedSilence = false
                var lastPreview = ""
                var lastCommitted = 0
                if (autoFinish) {
                    source = {
                        val chunk = rawSource()
                        if (chunk != null && sawSpeech && !reportedSilence &&
                            SystemClock.uptimeMillis() - transcriptActivityAt >= AUTO_FINISH_MS) {
                            reportedSilence = true
                            main.post { if (id == generation) onEou() }
                        }
                        chunk
                    }
                }
                var shown = ""
                var postedAt = 0L
                // Auto-finish waits for 6 s without transcript activity after speech instead of the model's
                // short end-of-turn pause, so pauses to think do not cut the speaker off.
                val text = engine.transcribe(source, { generation != id }, context,
                    onPartial = { preview, committed ->
                        if (autoFinish && (preview != lastPreview || committed != lastCommitted)) {
                            lastPreview = preview
                            lastCommitted = committed
                            transcriptActivityAt = SystemClock.uptimeMillis()
                            reportedSilence = false
                            if (preview.isNotEmpty() || committed > 0) sawSpeech = true
                        }
                        // Live captions are a preview only; throttle UI updates to about 10 per second.
                        val now = SystemClock.uptimeMillis()
                        if (preview != shown && (now - postedAt >= 80 || preview.isEmpty())) {
                            shown = preview
                            postedAt = now
                            main.post { if (id == generation) partial(preview, committed) }
                        }
                    })
                main.post { if (id == generation) result(text) }
                main.post { if (id == generation) scheduleUnload() }
            } catch (_: EnginePaused) {
                fail(EngineGuard.MESSAGE)
            } catch (t: Throwable) {
                Log.w("TinyFlow", "dictate failed", t)
                runCatching { closeDecoder() }
                fail(when (t) {
                    is LinkageError -> "TinyASR could not load on this device."
                    is OutOfMemoryError -> "Not enough memory. Try a shorter recording."
                    else -> "Could not transcribe. Check your language model in TinyFlow."
                })
            }
        }
    }

    override fun finish() {
        recording = false
        setListening(false)
    }

    override fun cancel() {
        main.removeCallbacks(expirePrime)
        pending = null
        generation++
        finish()
        scheduleUnload()
    }

    override fun unloadModels() {
        main.post {
            main.removeCallbacks(expirePrime)
            main.removeCallbacks(unload)
            idleSince = 0L
            pending = null
            generation++
            finish()
            inference.execute {
                runCatching { closeDecoder() }
                runCatching { unloadLid() }
            }
        }
    }

    override fun onDestroy() {
        running.value = null
        BubbleTileService.notifyChanged(this)
        generation++
        recording = false
        capture.shutdown()
        inference.execute {
            runCatching { closeDecoder() }
            runCatching { unloadLid() }
        }
        inference.shutdown()
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screen) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

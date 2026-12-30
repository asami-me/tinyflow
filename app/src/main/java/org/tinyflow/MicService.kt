// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.sqrt

interface DictationController {
    fun prime() {}
    fun discardPrime() {}
    fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
                partial: (String, Int) -> Unit = { _, _ -> })
    fun finish()
    fun cancel()
}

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

        /** User intent, persisted so the bubble can return after an accessibility service rebind. */
        fun enabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(ENABLED, on) }
        }
    }

    private val capture = Executors.newSingleThreadExecutor()
    private val inference = Executors.newSingleThreadExecutor()
    private var decoder: Decoder? = null
    private var decoderLanguage: Language? = null
    private val pack get() = Models.pack(this)
    @Volatile private var recording = false
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    private var listening = false
    private var pending: Capture? = null
    private val expirePrime = Runnable { discardPrime() }
    private val unload = Runnable {
        val at = generation
        inference.execute {
            if (generation == at) {
                decoder?.close()
                decoder = null
            }
        }
    }

    private fun scheduleUnload() {
        main.removeCallbacks(unload)
        main.postDelayed(unload, IDLE_UNLOAD_MS)
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!BubbleService.connected.value) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.value === this) return START_NOT_STICKY
        if (!pack.ready) {
            Toast.makeText(this, "Import your language pack in TinyFlow first.", Toast.LENGTH_LONG).show()
            stopSelf()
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
            .setContentText(if (listening) "Offline dictation · ${pack.language.label}" else "Microphone idle")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build()).build()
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
            } catch (_: RuntimeException) {
                fail("Microphone unavailable. Check access or close other recording apps.")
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
                         partial: (String, Int) -> Unit) {
        if (pending == null) prime()
        main.removeCallbacks(unload)
        val stream = pending ?: return error("Microphone is busy.")
        pending = null
        main.removeCallbacks(expirePrime)
        stream.failure?.let { return error(it) }
        stream.level = level
        stream.error = error
        val selectedPack = pack
        setListening(true)
        val id = stream.id
        fun fail(message: String) {
            main.post { if (generation == id) error(message) }
        }
        inference.execute {
            if (id != generation) return@execute
            try {
                // Decoder ownership stays on the inference thread, including during a language change.
                if (decoderLanguage != selectedPack.language) {
                    decoder?.close()
                    decoder = null
                    decoderLanguage = selectedPack.language
                }
                val engine = decoder ?: Decoder(selectedPack).also { decoder = it }
                var shown = ""
                var postedAt = 0L
                val text = engine.transcribe({ stream.frames.take().takeUnless { it === stream.eos } }, { generation != id }) { preview, committed ->
                    // Live captions are a preview only; throttle UI updates to about 10 per second.
                    val now = SystemClock.uptimeMillis()
                    if (preview != shown && (now - postedAt >= 80 || preview.isEmpty())) {
                        shown = preview
                        postedAt = now
                        main.post { if (id == generation) partial(preview, committed) }
                    }
                }
                main.post { if (id == generation) result(text) }
                main.post { if (id == generation) scheduleUnload() }
            } catch (_: Exception) {
                decoder?.close()
                decoder = null
                fail("Could not transcribe. Check your language model in TinyFlow.")
            } catch (_: LinkageError) {
                fail("TinyASR could not load on this device.")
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

    override fun onDestroy() {
        running.value = null
        BubbleTileService.notifyChanged(this)
        generation++
        recording = false
        capture.shutdown()
        inference.execute { decoder?.close(); decoder = null }
        inference.shutdown()
        main.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

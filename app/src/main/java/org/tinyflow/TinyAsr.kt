// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.json.JSONArray
import java.io.Closeable

internal object TinyAsr {
    init { System.loadLibrary("tinyflow") }
    external fun load(asr: String, vad: String, para: String): Long
    external fun start(model: Long, language: String): Long
    external fun push(session: Long, pcm: ShortArray, count: Int): ByteArray
    external fun finish(session: Long): ByteArray
    external fun end(session: Long)
    external fun unload(model: Long)
}

/** Only the final, full-context words may be inserted into the editor; partial guesses stay in the bubble. */
internal class Transcript {
    private val text = StringBuilder()
    private var partialText = ""
    private var partialJoin = false

    fun accept(json: String) {
        val events = JSONArray(json)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            when (event.getString("type")) {
                "commit" -> {
                    appendWords(text, event.optJSONArray("words") ?: JSONArray())
                    clearPartial()
                }
                "replace" -> {
                    text.clear() // TinyPar reflows the entire utterance on finish.
                    appendWords(text, event.optJSONArray("words") ?: JSONArray())
                    clearPartial()
                }
                "partial" -> {
                    val open = event.optJSONArray("open") ?: JSONArray()
                    val tail = event.optJSONArray("tail") ?: JSONArray()
                    val preview = StringBuilder()
                    val openJoin = appendWords(preview, open)
                    val tailJoin = appendWords(preview, tail)
                    partialJoin = openJoin ?: tailJoin ?: false
                    partialText = preview.toString()
                }
                else -> continue
            }
        }
    }

    private fun clearPartial() {
        partialText = ""
        partialJoin = false
    }

    /** Appends words honoring TinyASR's join flag; returns the join flag of the first non-empty word. */
    private fun appendWords(sb: StringBuilder, words: JSONArray): Boolean? {
        var firstJoin: Boolean? = null
        for (j in 0 until words.length()) {
            val word = words.getJSONObject(j)
            val part = word.getString("text")
            if (part.isEmpty()) continue
            val join = word.optBoolean("join", false)
            if (firstJoin == null) firstJoin = join
            if (sb.isNotEmpty() && !join &&
                !sb.last().isWhitespace() && !part.first().isWhitespace()) sb.append(' ')
            sb.append(part)
        }
        return firstJoin
    }

    /** Text shown while listening: finalized words plus the current in-progress guess. */
    fun preview(): String {
        val committed = text.toString()
        if (partialText.isEmpty()) return committed
        if (committed.isEmpty()) return partialText
        val needsSpace = !partialJoin && !committed.last().isWhitespace() && !partialText.first().isWhitespace()
        return committed + (if (needsSpace) " " else "") + partialText
    }

    /** Number of committed UTF-16 characters in [preview]; used to color the live caption. */
    fun committedLength(): Int = text.length

    override fun toString() = text.toString().trim()
}

/** The owning service serializes all calls, including cleanup, on one decoder thread. */
internal class Decoder(private val pack: Pack) : Closeable {
    private var model = TinyAsr.load(pack.asr.path, pack.vad.path, pack.para.path)

    fun transcribe(next: () -> ShortArray?, cancelled: () -> Boolean, onPartial: (String, Int) -> Unit = { _, _ -> }): String {
        check(model != 0L)
        val session = TinyAsr.start(model, pack.language.code)
        try {
            val transcript = Transcript()
            var shown = ""
            while (!cancelled()) {
                val chunk = next() ?: break
                transcript.accept(TinyAsr.push(session, chunk, chunk.size).decodeToString())
                val preview = transcript.preview()
                if (preview != shown) {
                    shown = preview
                    onPartial(preview, transcript.committedLength())
                }
            }
            if (cancelled()) return ""
            transcript.accept(TinyAsr.finish(session).decodeToString())
            return transcript.toString()
        } finally {
            TinyAsr.end(session)
        }
    }

    override fun close() {
        if (model != 0L) TinyAsr.unload(model)
        model = 0
    }
}

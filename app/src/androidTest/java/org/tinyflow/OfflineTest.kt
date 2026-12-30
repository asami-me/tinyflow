// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

/** Explicit device tests. Import the English pack in TinyFlow before running them. */
class OfflineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val pack = Models.pack(instrumentation.targetContext, Language.EN)

    @Test fun decodeOffline() {
        assertTrue("Install English first", pack.ready)
        val bytes = instrumentation.context.assets.open("speech.pcm").use { it.readBytes() }
        val audio = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        Decoder(pack).use { decoder ->
            fun decode(): String = decoder.transcribe({
                if (!audio.hasRemaining()) null
                else ShortArray(minOf(800, audio.remaining())).also { audio.get(it) }
            }, { false })
            val text = decode()
            assertTrue(text, text.contains("fox", true) && text.contains("dog", true) &&
                text.contains("beautiful", true))
            assertEquals("", decoder.transcribe({ error("Cancelled session consumed samples") }, { true }))
            assertEquals("", decoder.transcribe({ null }, { false }))
            audio.rewind()
            assertEquals(text, decode())
        }
    }
}

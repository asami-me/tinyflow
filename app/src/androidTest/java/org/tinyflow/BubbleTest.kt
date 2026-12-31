// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.inspector.WindowInspector
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Only interacts with this process's own views. Never records audio or changes system settings. */
class BubbleTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun awaitState(message: String, check: () -> Boolean) {
        repeat(80) {
            var ok = false
            inst.runOnMainSync { ok = check() }
            if (ok) return
            SystemClock.sleep(100)
        }
        fail(message)
    }

    @Test fun insertIntoOwnEditor() {
        val context = inst.targetContext
        val pcm = inst.context.assets.open("speech.pcm").use { it.readBytes() }
        val audio = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val spoken = Decoder(Models.pack(context, Language.EN)).use { decoder ->
            decoder.transcribe({
                if (!audio.hasRemaining()) null
                else ShortArray(minOf(800, audio.remaining())).also { audio.get(it) }
            }, { false })
        }
        assertTrue(spoken.contains("fox", true))
        val fixture = object : DictationController {
            var callback: ((String) -> Unit)? = null
            override fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
                                 partial: (String, Int) -> Unit, onEou: () -> Unit,
                                 onLanguage: (String, Boolean) -> Unit) {
                callback = result
                level(.6f)
            }
            override fun finish() { callback?.invoke(spoken) }
            override fun cancel() { callback = null }
        }
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            awaitState("Accessibility service not connected") { BubbleService.connected.value }
            lateinit var field: EditText
            inst.runOnMainSync {
                check(MicService.running.value == null)
                MicService.running.value = fixture
                field = EditText(activity).apply {
                    setText("Before  after")
                    setSelection(7)
                }
                activity.setContentView(field)
                field.requestFocus()
            }
            awaitState("Test field not focused") { field.hasWindowFocus() && field.isFocused }
            inst.runOnMainSync {
                activity.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
            }
            fun press(label: String) {
                awaitState("Missing button: $label") {
                    if (!field.hasWindowFocus() || !field.isFocused) return@awaitState false
                    val matches = ArrayList<View>()
                    for (root in WindowInspector.getGlobalWindowViews()) {
                        root.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    }
                    matches.firstOrNull { it.contentDescription == label && it.isShown }?.performClick() == true
                }
            }
            press("Start dictation")
            press("Cancel dictation")
            inst.runOnMainSync { assertEquals("Before  after", field.text.toString()) }
            press("Start dictation")
            press("Finish and insert dictation")
            awaitState("Failed to insert at cursor") { field.text.toString() == "Before $spoken after" }
        } finally {
            inst.runOnMainSync {
                if (MicService.running.value === fixture) MicService.running.value = null
                BubbleService.clearRecent()
                activity.finish()
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun Guide(prefs: SharedPreferences, tick: () -> Unit) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Using the bubble", style = MaterialTheme.typography.headlineSmall)
        Text("On Main, import a language pack, allow microphone and accessibility access, then turn on the bubble. Tap a text field to bring up your keyboard.",
            color = colors.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segment(listOf("Move", "Tap", "Hold"), mode) { mode = it; tick() }
                Preview(prefs.getInt(FloatingBubble.SIZE, 52),
                    prefs.getInt(BubbleStyle.BUBBLE, android.graphics.Color.BLACK), BubbleStyle.opacity(prefs, false),
                    prefs.getInt(BubbleStyle.CONTROLS, android.graphics.Color.BLACK), BubbleStyle.opacity(prefs, true),
                    prefs.getFloat("screenX", .97f) >= .5f, mode)
                Text(listOf("Find a comfortable spot", "Record hands-free", "Talk while holding")[mode],
                    style = MaterialTheme.typography.titleMedium)
                Text(when (mode) {
                    0 -> "Drag right away to move the bubble. You can leave it over the keys. Next time the keyboard opens, TinyFlow lifts it just above the keys and remembers that spot."
                    1 -> "Tap once and speak at your own pace; pauses to think are fine. Tap ✓ to insert or × to discard. Drag the waveform to move the controls."
                    else -> "Hold until the waveform appears. Speak and release to insert. To cancel, slide down to the red × and release when the bubble snaps in."
                }, color = colors.onSurfaceVariant)
            }
        }
        listOf(
            "Switch to hands-free" to "While holding, slide toward the double arrow until the circle fills. Release and keep talking; tap ✓ when you finish. If you prefer hands-free ending, turn on Finish after long pause in Voice.",
            "Take a break" to "Drag the idle bubble to the sleep icon for a 10-minute pause. Shake your phone or tap Resume now on Main to wake it.",
            "Take your time" to "Hesitation sounds such as “um”, “uh” and Arabic “اممم” (or two-meem “امم” beside a pause comma) are removed automatically without changing your words (toggle in Voice). Recording stays open while you think; tap ✓ when you are done. Finish after long pause is optional and waits 6 seconds of silence.",
            "Start from anywhere" to "Add the TinyFlow tile to Quick Settings to turn the bubble on or off without opening the app. The bubble turns itself off after 30 minutes with the screen locked; tap the tile to bring it back. The speech model is unloaded after 5 minutes idle to save memory.",
            "Change languages" to "Tap Change on Main. Search by name, open the pack link in your browser and import the file once. Turn on Auto-detect to let TinyLID choose between English and Arabic (Egypt) or any other imported packs. While recording hands-free in Auto-detect, tap the language badge on the live caption (e.g. EN ⇄) to switch languages and re-decode the current utterance. Tap Packs to verify or delete imported packs.",
            "Edit by voice" to "Open the Voice tab for spoken commands such as “delete that”, “new line” or “press enter”, replacement rules for recurring mishearings, context words to bias names and jargon, Remove fillers and Finish after long pause. In terminals and code fields that disable suggestions, text is lowercased and trailing punctuation is dropped.",
            "Recover your words" to "If an app misses your dictation, open Main and copy the last transcript within two minutes, before starting another recording."
        ).forEach { (name, detail) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(detail, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

private val commandReference = listOf(
    "new line" to "Insert a line break",
    "new paragraph" to "Insert a blank line",
    "delete that" to "Remove the last inserted utterance",
    "delete word" to "Remove the previous word",
    "backspace" to "Delete one character",
    "clear all" to "Clear the focused field",
    "select all · copy · cut · paste" to "Standard editor actions",
    "press enter" to "Send / go / next, or newline",
    "period · comma · question mark · exclamation mark" to "Insert punctuation"
)

@Composable
internal fun VoiceSettings(tick: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("voice", Context.MODE_PRIVATE) }
    var commands by rememberSaveable { mutableStateOf(VoicePrefs.commands(context)) }
    var autoFinish by rememberSaveable { mutableStateOf(VoicePrefs.autoFinish(context)) }
    var fillers by rememberSaveable { mutableStateOf(VoicePrefs.fillers(context)) }
    var contextWords by rememberSaveable { mutableStateOf(VoicePrefs.context(context)) }
    var rules by rememberSaveable { mutableStateOf(VoicePrefs.replacements(context)) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Voice editing", style = MaterialTheme.typography.headlineSmall)
        Text("Punctuation, capitalization and paragraphs already come from TinyPar on the device. Hesitation sounds are removed without rewording the rest. In terminals and code fields that disable suggestions, text is lowercased and trailing punctuation is dropped. The rules below run on the final transcript before it is inserted.",
            color = colors.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(22.dp)) {
            Row(Modifier.fillMaxWidth().toggleable(commands, role = Role.Switch) {
                commands = it
                prefs.edit { putBoolean(VoicePrefs.COMMANDS, it) }
                if (it) tick()
            }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Spoken editing commands", style = MaterialTheme.typography.titleMedium)
                    Text("Say one command on its own, e.g. “new line”, “delete that” or “period”.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(checked = commands, onCheckedChange = null)
            }
        }
        if (commands) Surface(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Commands", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                commandReference.forEach { (name, detail) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(name, Modifier.weight(4f), style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium)
                        Text(detail, Modifier.weight(5f), style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant)
                    }
                }
                Text("Use “literal …” to type command words verbatim.", style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
        }
        Surface(shape = RoundedCornerShape(22.dp)) {
            Row(Modifier.fillMaxWidth().toggleable(autoFinish, role = Role.Switch) {
                autoFinish = it
                prefs.edit { putBoolean(VoicePrefs.AUTO_FINISH, it) }
                if (it) tick()
            }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Finish after long pause", style = MaterialTheme.typography.titleMedium)
                    Text("Off by default: tap ✓ when you finish, so pauses to think never cut you off. When on, hands-free recording inserts after 6 seconds of silence. Hold-to-talk still finishes on release.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(checked = autoFinish, onCheckedChange = null)
            }
        }
        Surface(shape = RoundedCornerShape(22.dp)) {
            Row(Modifier.fillMaxWidth().toggleable(fillers, role = Role.Switch) {
                fillers = it
                prefs.edit { putBoolean(VoicePrefs.FILLERS, it) }
                if (it) tick()
            }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Remove fillers", style = MaterialTheme.typography.titleMedium)
                    Text("Drops hesitation sounds such as “um”, “uh”, “erm” and Arabic “اممم” (or two-meem “امم” beside a pause comma) and cleans nearby commas and spaces. Add other words as replacement rules; meaning is never rewritten.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(checked = fillers, onCheckedChange = null)
            }
        }
        Surface(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("Context words", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Words and names TinyASR should favour, separated by spaces or commas. Longer or rare words work best; add short misheard words as replacement rules instead.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp))
                OutlinedTextField(contextWords, {
                    contextWords = it
                    prefs.edit { putString(VoicePrefs.CONTEXT, it) }
                }, Modifier.fillMaxWidth().padding(top = 10.dp), minLines = 2,
                    placeholder = { Text("git status, ssh, kubectl, Ahmeds-Mac-mini, TinyFlow") },
                    shape = RoundedCornerShape(18.dp))
            }
        }
        Surface(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("Replacements", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("One rule per line: phrase => replacement. Prefix the phrase with re: for a regular expression ($1, $2 work).",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp))
                OutlinedTextField(rules, {
                    rules = it
                    prefs.edit { putString(VoicePrefs.REPLACEMENTS, it) }
                }, Modifier.fillMaxWidth().padding(top = 10.dp), minLines = 4,
                    placeholder = { Text("gonna => going to\nre:\\b(you know|I mean)\\b,?\\s* => ") },
                    shape = RoundedCornerShape(18.dp))
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

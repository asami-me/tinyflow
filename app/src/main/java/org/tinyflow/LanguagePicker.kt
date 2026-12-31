// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val popular = listOf(Language.EN, Language.AR_EG, Language.HI, Language.BN, Language.ES, Language.FR)

@Composable
internal fun LanguagePicker(selected: Language, auto: Boolean, dismiss: () -> Unit,
                            choose: (Language) -> Unit, onAuto: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var showPacks by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<InstalledPack?>(null) }
    var verified by remember { mutableStateOf(mapOf<String, String>()) }
    val changes by Models.changes.collectAsState()
    val matches = remember(query) { Language.entries.filter { it.matches(query) } }
    val autoSet = remember(changes) { Models.autoSet(context) }
    val autoLangs = remember(changes) { Models.autoLanguages(context) }
    val canAuto = remember(changes) { Models.canAuto(context) }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.imePadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight(.92f),
            shape = RoundedCornerShape(26.dp)) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showPacks) {
                        TextButton(onClick = { showPacks = false }) { Text("Back") }
                        Text("Language packs", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    } else {
                        Text("Dictation language", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { showPacks = true }) { Text("Packs") }
                    }
                    TextButton(onClick = dismiss) { Text("Close") }
                }
                if (showPacks) {
                    PackManager(context, verified,
                        onVerified = { name, result -> verified = verified + (name to result) },
                        onDelete = { pack -> confirmDelete = pack })
                } else {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Search languages") }, shape = RoundedCornerShape(18.dp),
                        trailingIcon = {
                            if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") }
                        })
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(Modifier.weight(1f), state = list) {
                        if (query.isBlank()) {
                            item {
                                Text("Packs are imported from a file downloaded in your browser. Some languages share a pack.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            item {
                                Heading("Auto-detect")
                                Row(Modifier.fillMaxWidth().clickable(enabled = canAuto) { onAuto() }
                                    .padding(vertical = 8.dp).heightIn(min = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("Auto-detect language", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            if (autoLangs.isEmpty()) "Add at least 2 ready languages below first"
                                            else if (!canAuto) "Add another distinct language below to enable"
                                            else autoLangs.joinToString(" · ") { it.label },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(if (auto && canAuto) "✓ Selected" else "Use auto",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (canAuto) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (autoSet.isNotEmpty()) {
                                    Text("Detect among", style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
                                    autoSet.forEach { lang ->
                                        Row(Modifier.fillMaxWidth().clickable {
                                            Models.setAutoLanguage(context, lang, false)
                                        }.heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = true, onCheckedChange = {
                                                Models.setAutoLanguage(context, lang, false)
                                            })
                                            Text(lang.label, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                    Text("Choose another ready language below to add it; picking one turns auto-detect off.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 6.dp))
                                } else {
                                    Text("Pick two ready languages below to enable automatic detection.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 6.dp))
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
                            }
                            item { Heading("Popular") }
                            items(popular, key = { "popular-" + it.code }) { choice ->
                                Choice(choice, if (auto) null else selected, Models.pack(context, choice).ready, choose)
                            }
                        }
                        item { Heading(if (query.isBlank()) "All languages · ${matches.size}" else "Results · ${matches.size}") }
                        if (matches.isEmpty()) item { Text("No matches. Try a different name or language code.") }
                        items(matches, key = { it.code }) { choice ->
                            Choice(choice, if (auto) null else selected, Models.pack(context, choice).ready, choose)
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete language pack?") },
            text = {
                Text("${packTitle(target)} (${target.name} · ${Filesize(target.size)}) will be removed from this phone. " +
                    "You can re-import ${target.name}.gz later; replacement rules and settings stay.")
            },
            confirmButton = {
                TextButton(onClick = {
                    Models.deletePack(context, target.name)
                    verified = verified - target.name
                    MicService.running.value?.unloadModels()
                    if (!Models.isReady(context)) {
                        MicService.setEnabled(context, false)
                        context.stopService(Intent(context, MicService::class.java))
                    }
                    confirmDelete = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Heading(title: String) {
    Text(title, Modifier.padding(top = 18.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ColumnScope.PackManager(context: android.content.Context, verified: Map<String, String>,
                                    onVerified: (String, String) -> Unit, onDelete: (InstalledPack) -> Unit) {
    val scope = rememberCoroutineScope()
    val changes by Models.changes.collectAsState()
    val packs = remember(changes) { Models.installedPacks(context) }
    val blocked = remember(changes) { EngineGuard.blockedName(context) }
    var verifying by remember { mutableStateOf(setOf<String>()) }
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.weight(1f)) {
        item {
            Text("Imported packs are stored on this phone and checked by SHA-256 when imported.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp))
        }
        if (packs.isEmpty()) item { Text("No language packs installed yet.", style = MaterialTheme.typography.bodyMedium) }
        items(packs, key = { it.name }) { pack ->
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(packTitle(pack), style = MaterialTheme.typography.bodyLarge)
                Text("${pack.name} · ${Filesize(pack.size)}", style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                val busy = pack.name in verifying
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (busy) return@OutlinedButton
                        verifying = verifying + pack.name
                        scope.launch {
                            try {
                                val ok = withContext(Dispatchers.IO) { Models.verifyPack(context, pack.name) }
                                onVerified(pack.name, when (ok) {
                                    true -> "Verified ✓"
                                    false -> "Checksum mismatch"
                                    null -> "No checksum recorded"
                                })
                            } finally {
                                verifying = verifying - pack.name
                            }
                        }
                    }, enabled = !busy, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                        Text(if (busy) "Verifying…" else "Verify")
                    }
                    TextButton(onClick = { onDelete(pack) }) {
                        Text("Delete", color = colors.error)
                    }
                }
                verified[pack.name]?.let { result ->
                    Text(result, style = MaterialTheme.typography.bodySmall,
                        color = if (result.startsWith("Verified")) colors.primary else colors.error)
                }
            }
            HorizontalDivider(color = colors.onSurface.copy(alpha = .08f))
        }
        item {
            Spacer(Modifier.height(14.dp))
            Text("Bundled runtime", style = MaterialTheme.typography.titleMedium)
            Text("Silero VAD, TinyPar and TinyLID are bundled inside the app and copied on demand (about 7 MiB). " +
                "TinyLID powers automatic language detection.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
            if (blocked != null) {
                Text("Speech engine paused after a crash while loading $blocked.",
                    style = MaterialTheme.typography.bodySmall, color = colors.error,
                    modifier = Modifier.padding(top = 8.dp))
            }
            OutlinedButton(onClick = {
                EngineGuard.reset(context)
                MicService.running.value?.unloadModels()
                Models.changes.value++
            }, modifier = Modifier.padding(top = 8.dp)) { Text("Reset speech engine") }
        }
    }
}

private fun packTitle(pack: InstalledPack): String {
    val base = pack.languages.map { it.label.substringBefore(" (") }.distinct()
    return if (base.size <= 4) base.joinToString(", ")
    else base.take(3).joinToString(", ") + " +${base.size - 3} more"
}

@Composable
private fun Choice(choice: Language, selected: Language?, ready: Boolean, choose: (Language) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable { choose(choice) }.heightIn(min = 58.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(choice.label, style = MaterialTheme.typography.bodyLarge)
            if (!choice.label.equals(choice.nativeName, true)) {
                Text(choice.nativeName, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Text(when {
            !ready -> "Import · ${(choice.model.bytes + 1048575) / 1048576} MiB"
            choice == selected -> "✓ Selected"
            else -> "Use offline"
        }, style = MaterialTheme.typography.labelMedium, color = if (ready) colors.primary else colors.onSurfaceVariant)
    }
    HorizontalDivider(color = colors.onSurface.copy(alpha = .08f))
}

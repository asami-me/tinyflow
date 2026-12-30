// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlin.math.*

private val Ink = Color(0xff1a1b19)
private val Lime = Color(0xffdafa87)
private val Paper = Color(0xfff6f6f1)

class MainActivity : ComponentActivity() {
    private val permission = Manifest.permission.RECORD_AUDIO
    private var mic by mutableStateOf(false)
    private val requestMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        mic = it
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onResume() {
        super.onResume()
        mic = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun allowMic() {
        val prefs = getPreferences(MODE_PRIVATE)
        if (prefs.getBoolean("asked", false) && !shouldShowRequestPermissionRationale(permission)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
        } else {
            prefs.edit { putBoolean("asked", true) }
            requestMic.launch(permission)
        }
    }

    private fun toggle(on: Boolean) {
        val service = Intent(this, MicService::class.java)
        if (!on) {
            MicService.setEnabled(this, false)
            stopService(service)
            return
        }
        if (!MicService.start(this)) {
            MicService.setEnabled(this, false)
            Toast.makeText(this, "Could not start. Check microphone access and try again.", Toast.LENGTH_LONG).show()
            return
        }
        MicService.setEnabled(this, true)
        val prefs = getPreferences(MODE_PRIVATE)
        if (!prefs.getBoolean("offeredNotifications", false)) {
            prefs.edit { putBoolean("offeredNotifications", true) }
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = if (dark) darkColorScheme(
                primary = Lime, onPrimary = Ink, background = Color(0xff101110), surface = Color(0xff242522),
                onSurface = Paper, onSurfaceVariant = Color(0xffbcbeb6)
            ) else lightColorScheme(
                primary = Ink, onPrimary = Color.White, background = Paper, surface = Color.White,
                onSurface = Ink, onSurfaceVariant = Color(0xff61635b)
            )
            MaterialTheme(colorScheme = colors) {
                val connected by BubbleService.connected.collectAsState()
                val service by MicService.running.collectAsState()
                Home(mic, connected, service != null, ::allowMic, ::toggle,
                    openAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    copy = { text ->
                        val clip = ClipData.newPlainText("TinyFlow", text)
                        clip.description.extras = android.os.PersistableBundle().apply {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    })
            }
        }
    }
}

@Composable
private fun Home(
    mic: Boolean, connected: Boolean, enabled: Boolean,
    allowMic: () -> Unit, toggle: (Boolean) -> Unit, openAccessibility: () -> Unit, copy: (String) -> Unit
) {
    var consent by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val placement = remember(context) { FloatingBubble.preferences(context) }
    var snap by remember { mutableStateOf(placement.getBoolean(FloatingBubble.SNAP, true)) }
    val feedback = remember(context) { InteractionSounds.preferences(context) }
    var sounds by remember { mutableStateOf(feedback.getBoolean(InteractionSounds.KEY, true)) }
    val view = LocalView.current
    val tick = { BubbleStyle.tick(view, placement) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var haptics by remember { mutableStateOf(placement.getBoolean(BubbleStyle.HAPTICS, true)) }
    val selected by Models.current.collectAsState()
    val autoState by Models.currentAuto.collectAsState()
    val changes by Models.changes.collectAsState()
    LaunchedEffect(Unit) { Models.refresh(context) }
    val language = selected ?: Models.selected(context)
    val autoLangs = remember(changes, language) { Models.autoLanguages(context) }
    val auto = autoState && autoLangs.isNotEmpty()
    val pack = remember(language, changes) { Models.pack(context, language) }
    val importing by Models.importing.collectAsState()
    val recent by BubbleService.recent.collectAsState()
    val until by BubbleService.snoozeUntil.collectAsState()
    val snoozed = enabled && until != 0L
    var minutes by remember(until) { mutableIntStateOf(10) }
    LaunchedEffect(until) {
        while (until > 0) {
            val remaining = until - android.os.SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            minutes = ((remaining + 59999) / 60000).toInt()
            kotlinx.coroutines.delay((remaining - (minutes - 1) * 60000L).coerceAtLeast(1))
        }
    }
    val importingNow = importing?.let { it.error == null } == true
    val installed = remember(changes, autoState, language) { Models.isReady(context) }
    val ready = mic && connected && installed
    var picker by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(language)
    val importPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Models.import(context, current, uri)
    }
    val openPack = { target: Language ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Models.downloadUrl(target).toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No browser found. Download ${Models.packFile(target)} elsewhere and copy it here.",
                Toast.LENGTH_LONG).show()
        }
    }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onSurface) {
        Column(
            Modifier.safeDrawingPadding().imePadding().wrapContentWidth().widthIn(max = 560.dp)
                .fillMaxWidth().padding(horizontal = 18.dp)
        ) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_wave), null, Modifier.size(30.dp))
                Spacer(Modifier.width(9.dp))
                Text("TinyFlow", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                Spacer(Modifier.weight(1f))
                Text(if (importingNow) "Importing" else if (installed) "Offline" else "Setup", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                    modifier = Modifier.border(1.dp, colors.onSurfaceVariant.copy(alpha = .25f), CircleShape)
                        .padding(horizontal = 13.dp, vertical = 6.dp))
            }
            Spacer(Modifier.height(16.dp))
            Segment(listOf("Main", "Voice", "Style", "Guide"), page) { page = it; tick() }
            Spacer(Modifier.height(12.dp))
            val scroll = rememberScrollState()
            if (page == 3) {
                Guide(placement, tick)
                return@Column
            }
            if (page == 1) {
                VoiceSettings(tick)
                return@Column
            }
            if (page == 2) {
                Appearance(placement, tick) {
                    Surface(shape = RoundedCornerShape(20.dp)) {
                        Column {
                            PreferenceSwitch("Snap to side", "Slide to the nearest edge after dragging", snap) {
                                tick()
                                snap = it
                                placement.edit { putBoolean(FloatingBubble.SNAP, snap) }
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = colors.background)
                            PreferenceSwitch("Dictation sounds", "Start, cancel and finish", sounds) {
                                tick()
                                sounds = it
                                feedback.edit { putBoolean(InteractionSounds.KEY, sounds) }
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = colors.background)
                            PreferenceSwitch("Haptics", "Light taps for gestures and settings", haptics) {
                                if (!it) tick()
                                haptics = it
                                placement.edit { putBoolean(BubbleStyle.HAPTICS, it) }
                                if (it) tick()
                            }
                        }
                    }
                }
                return@Column
            }
            Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                Spacer(Modifier.height(6.dp))
                Surface(shape = RoundedCornerShape(28.dp), color = Ink, contentColor = Paper) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 22.dp, top = 16.dp, end = 18.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Floating bubble", style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold)
                                Text(when {
                                    snoozed -> "Snoozed · $minutes min left"
                                    enabled -> "On · ${if (auto) "Auto" else language.label}"
                                    ready -> "Off · Ready to turn on"
                                    else -> "Off · Finish setup below"
                                }, color = Color(0xffc8cac0), style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(enabled, onCheckedChange = { tick(); toggle(it) }, enabled = ready || enabled,
                                colors = SwitchDefaults.colors(checkedTrackColor = Lime, checkedThumbColor = Ink,
                                    uncheckedTrackColor = Color(0xff42443e), uncheckedThumbColor = Paper,
                                    disabledUncheckedTrackColor = Color(0xff333530),
                                    disabledUncheckedThumbColor = Color(0xff999b92)))
                        }
                        WaveArt(enabled && !snoozed)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Dictation language", style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant)
                                Text(if (auto) "Auto-detect" else language.label, style = MaterialTheme.typography.titleLarge)
                                if (auto) Text(autoLangs.joinToString(" · ") { it.label },
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = { tick(); picker = true }, enabled = !importingNow) { Text("Change") }
                        }
                        val task = importing
                        if (task != null && task.error == null) {
                            LinearProgressIndicator(progress = { task.percent / 100f },
                                modifier = Modifier.padding(vertical = 12.dp).fillMaxWidth())
                            Text("Importing ${task.language.label} · ${task.percent}%", style = MaterialTheme.typography.bodySmall)
                        } else if (!installed || task?.error != null) {
                            val requested = task?.language ?: language
                            Text(task?.error ?: "One-time import. Open the pack link in your browser, then import the downloaded file. TinyFlow has no internet permission and verifies every pack by SHA-256.",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (task?.error != null) colors.error else colors.onSurfaceVariant)
                            Row(Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(onClick = { tick(); openPack(requested) }, Modifier.weight(1f)) {
                                    Text("Open pack link")
                                }
                                Button(onClick = { tick(); importPack.launch(arrayOf("*/*")) }, Modifier.weight(1f)) {
                                    Text("Import file")
                                }
                            }
                            Text("${Models.packFile(requested)} · ${Filesize(requested.model.bytes)}",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                Text(if (snoozed) "Bubble paused" else if (enabled) "Try dictation" else if (ready) "Ready to dictate" else "Set up TinyFlow", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(when {
                    snoozed -> "The bubble will return automatically. Shake your phone to wake it on supported devices."
                    enabled -> "Hold to talk. Release to insert or drag down to × to cancel. For hands-free, tap once or slide inward during a hold until you feel a tick, take your time, then tap ✓ when you're done."
                    ready -> "Use your usual keyboard. Hold the bubble to talk or tap once for hands-free dictation."
                    else -> "Choose a language and allow access to dictate in your apps."
                },
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(18.dp))
                if (snoozed) {
                    Button(onClick = { tick(); BubbleService.resumeBubble() }, Modifier.fillMaxWidth()) { Text("Resume now") }
                } else if (!enabled) {
                    Surface(shape = RoundedCornerShape(22.dp)) {
                        Column {
                            PermissionRow(1, "Microphone", "Audio starts on touch. Drags discard it.", mic, "Allow") { tick(); allowMic() }
                            HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = colors.background, thickness = 2.dp)
                            PermissionRow(2, "Accessibility", "Show the bubble and insert text", connected, "Set up") {
                                tick()
                                consent = true
                            }
                        }
                    }
                    if (ready) {
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { tick(); toggle(true) }, Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                            Text("Turn on bubble", fontSize = 16.sp)
                        }
                        Text("Optional notifications let you turn it off from the notification shade.",
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp))
                    }
                } else {
                    OutlinedTextField(value = draft, onValueChange = { draft = it }, minLines = 3,
                        placeholder = { Text("Tap to open your keyboard") }, modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { tick(); draft = "" }, enabled = draft.isNotEmpty()) { Text("Clear") }
                    }
                    Text("Drag right away to move the bubble. Drop it on the sleep icon to snooze for 10 minutes.",
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(16.dp))
                recent?.let { text ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Last dictation", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { tick(); copy(text) }) { Text("Copy") }
                        TextButton(onClick = { tick(); BubbleService.clearRecent() }) { Text("Dismiss") }
                    }
                    Text("Available for two minutes if an app missed your text.", color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp))
                }
                HorizontalDivider(color = colors.onSurfaceVariant.copy(alpha = .16f))
                Spacer(Modifier.height(16.dp))
                Text("TinyFlow is open source · GPL-3.0-or-later\nTinyASR processes speech on this device. No recordings are saved or uploaded.",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(32.dp))
            }
        }
    }
    if (picker) LanguagePicker(language, auto, { picker = false }, { choice ->
        tick()
        Models.select(context, choice)
        picker = false
    }, {
        tick()
        Models.setAuto(context, true)
        picker = false
    })
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text("Allow accessibility access?") },
        text = { Text("Android gives accessibility services broad access to screen content. TinyFlow checks the focused app, input type and keyboard visibility to show the bubble and insert your dictation. It skips password fields and does not read surrounding text.\n\nIn Accessibility settings, select TinyFlow and turn on the service. If Android says “Not working”, switch the service off and back on. Return here to enable the bubble.") },
        confirmButton = { TextButton(onClick = { consent = false; openAccessibility() }) { Text("Agree and continue") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("Cancel") } }
    )
}

internal fun Filesize(bytes: Long) = "${(bytes + 1048575) / 1048576} MiB"

@Composable
private fun PreferenceSwitch(title: String, detail: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = change)
        .padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = value, onCheckedChange = null)
    }
}

@Composable
private fun PermissionRow(number: Int, name: String, detail: String, granted: Boolean, action: String, onTap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).background(if (granted) Lime else colors.background, CircleShape),
            contentAlignment = Alignment.Center) {
            Text(if (granted) "✓" else number.toString(), fontWeight = FontWeight.SemiBold,
                color = if (granted) Ink else colors.onSurface)
        }
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (!granted) OutlinedButton(onClick = onTap, contentPadding = PaddingValues(horizontal = 14.dp)) {
            Text(action)
        }
    }
}

@Composable
private fun WaveArt(on: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(78.dp).padding(top = 12.dp, bottom = 14.dp)) {
        val count = (size.width / 6.dp.toPx()).toInt().coerceAtLeast(1)
        for (i in 0..count) {
            val t = i.toFloat() / count
            val shape = exp(-((t - .33f) * 8).pow(2)) + .7f * exp(-((t - .68f) * 10).pow(2))
            val height = size.height * (.035f + shape * (.22f + .20f * abs(sin(i * .92f))))
            val x = size.width * t
            drawLine(Lime.copy(alpha = if (on) 1f else .72f), Offset(x, center.y - height),
                Offset(x, center.y + height), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

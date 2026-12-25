package com.mumble.app.ui.settings

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.audio.MicChoice
import com.mumble.app.data.AppSettings
import com.mumble.app.data.ThemePreference
import com.mumble.app.llm.ModelStatus
import com.mumble.app.triggers.DictationTileService
import com.mumble.app.triggers.PasteAccessibilityService
import com.mumble.app.ui.components.CardShape
import com.mumble.app.ui.components.Divider
import com.mumble.app.ui.components.Group
import com.mumble.app.ui.components.GroupRow
import com.mumble.app.ui.components.Label
import com.mumble.app.ui.components.MicSheet
import com.mumble.app.ui.components.More
import com.mumble.app.ui.components.PrimaryButton
import com.mumble.app.ui.components.Segmented
import com.mumble.app.ui.components.Symbol
import com.mumble.app.ui.components.count
import com.mumble.app.ui.components.micIcon
import com.mumble.app.ui.dictate.micLabel
import com.mumble.app.ui.theme.MonoText
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    container: AppContainer,
    onModels: () -> Unit,
    onVocabulary: () -> Unit,
    onCloud: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val status by container.models.status.collectAsStateWithLifecycle()
    val vocabulary by container.vocabulary.entries.collectAsStateWithLifecycle(emptyList())
    var serviceOn by remember { mutableStateOf(PasteAccessibilityService.isEnabled(context)) }
    val headset by container.microphones.headset.collectAsStateWithLifecycle()
    var pickMic by rememberSaveable { mutableStateOf(false) }
    var explainPaste by rememberSaveable { mutableStateOf(false) }
    // The user turns the service on in system settings, so check again whenever they come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { serviceOn = PasteAccessibilityService.isEnabled(context) }

    fun save(block: suspend com.mumble.app.data.SettingsRepository.() -> Unit) {
        scope.launch { container.settings.block() }
    }

    SettingsPage(title = "settings", onBack = null) {
        Section("Listening", grouped = true) {
            GroupRow(
                "Microphone", icon = micIcon(settings.mic, headset != null), onClick = { pickMic = true },
                subtitle = if (settings.mic == MicChoice.AUTO) "Auto, using ${headset ?: "the phone"}" else micLabel(settings.mic, headset),
                trailing = { More() },
            )
        }

        Section("Text", grouped = true) {
            GroupRow(
                "On-device model", icon = R.drawable.ic_memory, onClick = onModels,
                subtitle = settings.model.label + when (val current = status) {
                    is ModelStatus.Ready -> ", ready on ${current.backend}"
                    is ModelStatus.Loading -> ", loading"
                    is ModelStatus.Error -> ", couldn't load"
                    ModelStatus.NotLoaded -> ", not loaded"
                },
                trailing = { More() },
            )
            Divider()
            GroupRow(
                "Vocabulary", icon = R.drawable.ic_spellcheck, onClick = onVocabulary,
                subtitle = if (vocabulary.isEmpty()) "Names and terms to spell your way" else count(vocabulary.size, "term"),
                trailing = { More() },
            )
            Divider()
            GroupRow(
                "Cloud rewrites", icon = R.drawable.ic_cloud, onClick = onCloud,
                subtitle = if (settings.cloudEnabled) "On, using your Gemini key" else "Off. Everything stays on this phone",
                trailing = { More() },
            )
        }

        Section("When text is ready", grouped = true) {
            GroupRow(
                "Copy to clipboard", icon = R.drawable.ic_content_copy,
                trailing = { Switch(settings.autoCopy, onCheckedChange = { save { setAutoCopy(it) } }) },
            )
            Divider()
            GroupRow(
                "Paste into the app you were using", icon = R.drawable.ic_accessibility_new,
                subtitle = when {
                    settings.autoPaste && !serviceOn -> "Needs the Mumble accessibility service turned on"
                    else -> "Works when you dictate from Quick Settings"
                },
                onClick = if (settings.autoPaste && !serviceOn) ({ explainPaste = true }) else null,
                trailing = {
                    Switch(settings.autoPaste && serviceOn, onCheckedChange = { on ->
                        save { setAutoPaste(on) }
                        if (on && !serviceOn) explainPaste = true
                    })
                },
            )
        }

        Section("Shortcuts and feel", grouped = true) {
            GroupRow(
                "Quick Settings tile", icon = R.drawable.ic_mic,
                subtitle = "Swipe down from any app and tap Dictate",
                trailing = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        TextButton(onClick = { requestTile(context) }) { Text("Add") }
                    }
                },
            )
            Divider()
            GroupRow(
                "Vibration", icon = R.drawable.ic_vibration,
                subtitle = "On start, stop and finish",
                trailing = { Switch(settings.haptics, onCheckedChange = { save { setHaptics(it) } }) },
            )
            Divider()
            TypingSpeed(settings) { save { setTypingWpm(it) } }
        }

        Section("Appearance") {
            Segmented(
                options = ThemePreference.entries,
                selected = settings.theme,
                onSelect = { save { setTheme(it) } },
                label = { it.label },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Colophon()
    }

    if (pickMic) {
        MicSheet(settings.mic, headset, onSelect = { save { setMic(it) } }, onDismiss = { pickMic = false })
    }

    if (explainPaste) {
        AlertDialog(
            onDismissRequest = { explainPaste = false },
            icon = { Symbol(R.drawable.ic_accessibility_new, null) },
            title = { Text("Turn on auto-paste") },
            text = {
                Text(
                    "Android only lets an accessibility service type into other apps. Mumble's looks for the text " +
                        "field you were using at the moment your dictation is ready, skips password fields, and never " +
                        "sends anything off your phone.\n\nOn the next screen, open Mumble auto-paste and turn it on. " +
                        "If it's greyed out, open Mumble's App info, tap ⋮ and choose Allow restricted settings.",
                )
            },
            confirmButton = {
                PrimaryButton(onClick = {
                    explainPaste = false
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { explainPaste = false }) { Text("Not now") } },
        )
    }
}

private fun requestTile(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(context, DictationTileService::class.java),
        context.getString(R.string.tile_label),
        Icon.createWithResource(context, R.drawable.ic_mic),
        context.mainExecutor,
    ) { }
}

@Composable
private fun TypingSpeed(settings: AppSettings, onChange: (Int) -> Unit) {
    var dragged by remember(settings.typingWpm) { mutableFloatStateOf(settings.typingWpm.toFloat()) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Symbol(R.drawable.ic_keyboard, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Your typing speed", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("${dragged.roundToInt()} wpm", style = MonoText.copy(fontSize = 14.sp))
        }
        Slider(
            value = dragged,
            onValueChange = { dragged = it },
            onValueChangeFinished = { onChange(dragged.roundToInt()) },
            valueRange = 15f..120f,
        )
    }
}

/** The end of the page, set like the site's own footer. */
@Composable
private fun Colophon() {
    val links = LocalUriHandler.current
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            "mumble.",
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.padding(horizontal = 8.dp).clearAndSetSemantics { },
        )
        Row(
            Modifier
                .clip(CardShape)
                .clickable(onClickLabel = "Open saltlab.app") { links.openUri("https://www.saltlab.app/") }
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Symbol(R.drawable.ic_saltlab, null, size = 28.dp)
            Column(Modifier.weight(1f)) {
                Text("saltlab", style = MaterialTheme.typography.titleLarge)
                Text("Small apps. Sharp purpose.", style = MaterialTheme.typography.bodyMedium, color = quiet)
            }
            Symbol(R.drawable.ic_arrow_up_right, null, size = 18.dp, tint = quiet)
        }
        Text("built somewhere between india and lithuania", Modifier.padding(horizontal = 8.dp), style = MonoText, color = quiet)
    }
}

@Composable
fun CloudScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    var key by remember { mutableStateOf("") } // Not saveable, so the key never lands in saved state.
    var model by remember(settings.cloudModel) { mutableStateOf(settings.cloudModel) }

    SettingsPage("cloud rewrites", onBack) {
        Text(
            "Mumble works fully offline. If you turn this on, Key points, Formal, Short, Long and voice edits are sent " +
                "to Google's Gemini as text while you're online. Audio and everyday clean-up always stay on this phone.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Group {
            GroupRow(
                "Use Gemini for rewrites",
                icon = R.drawable.ic_cloud,
                subtitle = if (settings.hasApiKey) null else "Add an API key first",
                trailing = {
                    Switch(
                        settings.cloudEnabled,
                        enabled = settings.hasApiKey,
                        onCheckedChange = { scope.launch { container.settings.setCloudEnabled(it) } },
                    )
                },
            )
            if (settings.hasApiKey) {
                Divider()
                GroupRow(
                    "API key saved",
                    icon = R.drawable.ic_key,
                    subtitle = "Encrypted on this phone",
                    trailing = {
                        TextButton(onClick = { scope.launch { container.settings.setApiKey(null) } }) { Text("Remove") }
                    },
                )
            }
        }
        if (!settings.hasApiKey) {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text("Gemini API key") },
                supportingText = { Text("Create one at aistudio.google.com/apikey") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = CardShape,
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton(
                onClick = {
                    val entered = key
                    key = ""
                    scope.launch {
                        container.settings.setApiKey(entered)
                        container.settings.setCloudEnabled(true)
                    }
                },
                enabled = key.isNotBlank(),
            ) { Text("Save key and turn on") }
        }
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Gemini model") },
            singleLine = true,
            shape = CardShape,
            trailingIcon = {
                if (model != settings.cloudModel) {
                    IconButton(onClick = { scope.launch { container.settings.setCloudModel(model) } }) {
                        Symbol(R.drawable.ic_check, "Save model")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun SettingsPage(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(onClick = onBack) { Symbol(R.drawable.ic_arrow_back, "Back") }
                Text(title, Modifier.padding(8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
            }
            content()
        }
    }
}

/** A labelled part of a page. [grouped] puts its rows on one card. */
@Composable
fun Section(title: String, grouped: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(title, Modifier.padding(start = 8.dp))
        if (grouped) Group(content = content) else content()
    }
}

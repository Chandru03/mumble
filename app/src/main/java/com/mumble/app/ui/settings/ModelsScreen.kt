package com.mumble.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.llm.BackendPreference
import com.mumble.app.llm.GemmaModel
import com.mumble.app.llm.ImportState
import com.mumble.app.llm.ModelStatus
import com.mumble.app.speech.SpeechModel
import com.mumble.app.ui.components.CardShape
import com.mumble.app.ui.components.Divider
import com.mumble.app.ui.components.Panel
import com.mumble.app.ui.components.PrimaryButton
import com.mumble.app.ui.components.Segmented
import com.mumble.app.ui.components.Symbol
import com.mumble.app.ui.theme.MonoText
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun ModelsScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val models = container.models
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val status by models.status.collectAsStateWithLifecycle()
    val installed by models.installed.collectAsStateWithLifecycle()
    val importing by models.importState.collectAsStateWithLifecycle()
    val speech by container.speech.installed.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<GemmaModel?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) models.importModel(uri)
    }
    // Picks up a model that was pushed over adb while this screen was in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        models.warmUp()
        container.speech.warmUp(settings.language)
    }

    SettingsPage("on-device model", onBack) {
        Section("Speech to text", grouped = true) {
            SpeechModel.entries.forEachIndexed { index, model ->
                if (index > 0) Divider()
                SpeechRow(model, installed = model in speech)
            }
        }

        Section("Clean-up and rewrites", grouped = true) {
            GemmaModel.entries.forEachIndexed { index, model ->
                if (index > 0) Divider()
                ModelRow(
                    model = model,
                    selected = model == settings.model,
                    installed = model in installed,
                    status = status,
                    onSelect = {
                        scope.launch {
                            container.settings.setModel(model)
                            models.warmUp()
                        }
                    },
                    onDelete = { deleting = model },
                )
            }
        }

        ImportPanel(
            state = importing,
            onPick = { picker.launch(arrayOf("*/*")) },
            onCancel = models::cancelImport,
        )

        Section("Run on") {
            Segmented(
                options = BackendPreference.entries,
                selected = settings.backend,
                onSelect = {
                    scope.launch {
                        models.resetGpuGuard()
                        container.settings.setBackend(it)
                        models.warmUp()
                    }
                },
                label = { it.label },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Auto uses the GPU and falls back to the CPU if the GPU can't run the model.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        AdbPanel(container, settings.model)
    }

    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${model.label}?") },
            text = { Text("This frees ${gigabytes(model.approxBytes)}. You'll need to add the file again to use it.") },
            confirmButton = {
                PrimaryButton(onClick = {
                    deleting = null
                    scope.launch { models.delete(model) }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun SpeechRow(model: SpeechModel, installed: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.label, style = MaterialTheme.typography.titleMedium)
            Text(model.summary, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (installed) "On this phone" else "Not on this phone, ${gigabytes(model.approxBytes)}. Gemma listens instead.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (installed) Symbol(R.drawable.ic_check_circle, null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ModelRow(
    model: GemmaModel,
    selected: Boolean,
    installed: Boolean,
    status: ModelStatus,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.primary.copy(alpha = 0.08f) else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.label, style = MaterialTheme.typography.titleMedium)
            Text(model.summary, style = MaterialTheme.typography.bodyMedium)
            Text(
                when {
                    !installed -> "Not on this phone, ${gigabytes(model.approxBytes)}"
                    !selected -> "On this phone"
                    status is ModelStatus.Ready -> "Ready on ${status.backend}"
                    status is ModelStatus.Loading -> "Loading"
                    status is ModelStatus.Error -> status.message
                    else -> "On this phone, not loaded"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected && status is ModelStatus.Error) colors.error else colors.onSurfaceVariant,
            )
        }
        if (selected) Symbol(R.drawable.ic_check_circle, "Selected", tint = colors.primary)
        if (installed) IconButton(onClick = onDelete) { Symbol(R.drawable.ic_delete, "Delete ${model.label}") }
    }
}

@Composable
private fun ImportPanel(state: ImportState, onPick: () -> Unit, onCancel: () -> Unit) {
    val links = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            is ImportState.Copying -> {
                Text("Copying ${state.model.label}, ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = { })
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
            else -> {
                if (state is ImportState.Failed) Text(state.message, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(onClick = onPick) {
                        Symbol(R.drawable.ic_folder_open, null, size = 20.dp)
                        Text("Choose file", Modifier.padding(start = 8.dp))
                    }
                    TextButton(onClick = { links.openUri(GemmaModel.E2B.downloadPage) }) { Text("Get the model") }
                }
            }
        }
    }
}

@Composable
private fun AdbPanel(container: AppContainer, model: GemmaModel) {
    val context = LocalContext.current
    val command = "adb push ${model.fileName} /sdcard/Android/data/${context.packageName}/files/models/"
    Section("From a computer") {
        Panel(Modifier.fillMaxWidth(), shape = CardShape) {
            Row(
                Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(command, Modifier.weight(1f), style = MonoText)
                IconButton(onClick = { container.clipboard.copy(command) }) {
                    Symbol(R.drawable.ic_content_copy, "Copy command")
                }
            }
        }
    }
}

private fun gigabytes(bytes: Long) = String.format(Locale.getDefault(), "%.1f GB", bytes / 1e9)

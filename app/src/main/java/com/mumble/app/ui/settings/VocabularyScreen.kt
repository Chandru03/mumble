package com.mumble.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.data.VocabEntity
import com.mumble.app.ui.components.Divider
import com.mumble.app.ui.components.Group
import com.mumble.app.ui.components.GroupRow
import com.mumble.app.ui.components.PrimaryButton
import com.mumble.app.ui.components.Symbol
import kotlinx.coroutines.launch

@Composable
fun VocabularyScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val entries by container.vocabulary.entries.collectAsStateWithLifecycle(emptyList())
    var editing by remember { mutableStateOf<VocabEntity?>(null) }

    SettingsPage("vocabulary", onBack) {
        Text(
            "Names, acronyms, slang and technical terms Mumble should always spell your way.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        PrimaryButton(onClick = { editing = VocabEntity(term = "") }) {
            Symbol(R.drawable.ic_add, null, size = 20.dp)
            Text("Add a term", Modifier.padding(start = 8.dp))
        }
        if (entries.isNotEmpty()) Group {
            entries.forEachIndexed { index, entry ->
                if (index > 0) Divider()
                GroupRow(
                    title = entry.term,
                    subtitle = entry.soundsLike.ifBlank { null }?.let { "Heard as $it" },
                    onClick = { editing = entry },
                    trailing = {
                        IconButton(onClick = { scope.launch { container.vocabulary.delete(entry) } }) {
                            Symbol(R.drawable.ic_delete, "Delete ${entry.term}")
                        }
                    },
                )
            }
        }
    }

    editing?.let { entry ->
        TermDialog(
            entry = entry,
            taken = { term -> entries.any { it.id != entry.id && it.term.equals(term, ignoreCase = true) } },
            onDismiss = { editing = null },
            onSave = {
                editing = null
                scope.launch { container.vocabulary.save(it) }
            },
        )
    }
}

@Composable
private fun TermDialog(
    entry: VocabEntity,
    taken: (String) -> Boolean,
    onDismiss: () -> Unit,
    onSave: (VocabEntity) -> Unit,
) {
    var term by remember { mutableStateOf(entry.term) }
    var soundsLike by remember { mutableStateOf(entry.soundsLike) }
    val duplicate = taken(term.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entry.id == 0L) "Add a term" else "Edit term") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = term,
                    onValueChange = { term = it },
                    label = { Text("Spell it like this") },
                    isError = duplicate,
                    supportingText = if (duplicate) ({ Text("Already in your vocabulary") }) else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = soundsLike,
                    onValueChange = { soundsLike = it },
                    label = { Text("Often misheard as (optional)") },
                    supportingText = { Text("Separate with commas, like: cooper netties, kuber nets") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            PrimaryButton(
                onClick = { onSave(entry.copy(term = term.trim(), soundsLike = soundsLike.trim())) },
                enabled = term.isNotBlank() && !duplicate,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

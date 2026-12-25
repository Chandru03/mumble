package com.mumble.app.triggers

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.container
import com.mumble.app.ui.components.PrimaryButton
import com.mumble.app.ui.components.rememberMicPermission
import com.mumble.app.ui.dictate.VoiceEditPane
import com.mumble.app.ui.theme.MumbleTheme

/** Voice edit for text selected in another app; hands the result back to replace the selection. */
class EditSelectionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        val controller = container.selectionEdit
        if (savedInstanceState == null) {
            controller.load(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty())
        }
        setContent {
            val settings by container.settings.state.collectAsStateWithLifecycle()
            val state by controller.state.collectAsStateWithLifecycle()
            MumbleTheme(settings.theme) {
                OverlayPanel(onGone = ::finish) { close ->
                    val leave = {
                        if (state.phase.isBusy) controller.cancel()
                        close()
                    }
                    BackHandler(onBack = leave)
                    VoiceEditPane(
                        container, container.selectionEdit, state,
                        micAllowed = rememberMicPermission(onDenied = {}),
                        modifier = Modifier.weight(1f, fill = false).heightIn(max = 380.dp),
                        compact = true,
                    )
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = leave) { Text("Cancel") }
                        PrimaryButton(
                            enabled = !state.phase.isBusy && state.document.isNotBlank(),
                            onClick = {
                                if (readOnly) {
                                    container.clipboard.copy(state.document)
                                } else {
                                    setResult(Activity.RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, state.document))
                                }
                                close()
                            },
                        ) { Text(if (readOnly) "Copy" else "Replace") }
                    }
                }
            }
        }
    }
}

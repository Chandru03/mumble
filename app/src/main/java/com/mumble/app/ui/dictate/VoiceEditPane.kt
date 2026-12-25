package com.mumble.app.ui.dictate

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.dictation.Phase
import com.mumble.app.dictation.VoiceEditController
import com.mumble.app.dictation.VoiceEditState
import com.mumble.app.ui.components.LiveWaveform
import com.mumble.app.ui.components.PanelShape
import com.mumble.app.ui.components.QuietButton
import com.mumble.app.ui.components.RecordButton
import com.mumble.app.ui.components.hairline

/** Text on top, a spoken instruction below. Select part of the text to change only that part. */
@Composable
fun VoiceEditPane(
    container: AppContainer,
    controller: VoiceEditController,
    state: VoiceEditState,
    micAllowed: () -> Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val context = LocalContext.current
    var field by remember { mutableStateOf(TextFieldValue(state.document)) }
    LaunchedEffect(state.document) {
        if (field.text != state.document) field = TextFieldValue(state.document, TextRange(state.document.length))
    }
    val selection = field.selection.takeIf { !it.collapsed }?.let { it.min until it.max }

    Column(
        modifier.fillMaxSize().wrapContentWidth().widthIn(max = 720.dp).imePadding().padding(horizontal = if (compact) 0.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextField(
            value = field,
            onValueChange = {
                val typed = it.text != field.text
                field = it
                if (typed) controller.onTyped(it.text)
            },
            readOnly = state.phase.isBusy,
            placeholder = { Text("Type or paste text here, then say how to change it") },
            textStyle = MaterialTheme.typography.bodyLarge,
            shape = PanelShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().weight(1f).border(hairline(), PanelShape),
        )
        Prompt(container, state, hasText = field.text.isNotBlank(), hasSelection = selection != null)
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = if (compact) 0.dp else 8.dp).padding(bottom = if (compact) 4.dp else 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton(
                    R.drawable.ic_content_paste, "Replace with clipboard",
                    onClick = {
                        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                        clip?.getItemAt(0)?.coerceToText(context)?.toString()?.let(controller::load)
                    },
                    enabled = !state.phase.isBusy,
                )
            }
            RecordButton(
                phase = state.phase,
                levels = container.capture.levels,
                onStart = {
                    field.text.isNotBlank() && micAllowed() && controller.start(selection)
                },
                onStop = controller::stop,
                size = if (compact) 80.dp else 104.dp,
                label = "Say how to change the text",
            )
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (state.phase.isBusy) {
                    QuietButton(R.drawable.ic_close, "Cancel", onClick = controller::cancel)
                } else {
                    QuietButton(R.drawable.ic_undo, "Undo last edit", onClick = controller::undo, enabled = state.undo.isNotEmpty())
                    QuietButton(
                        if (state.copied) R.drawable.ic_check else R.drawable.ic_content_copy, "Copy",
                        onClick = { container.clipboard.copy(field.text) },
                        enabled = field.text.isNotBlank(),
                    )
                }
            }
        }
    }
}

/** One line that is a hint, a waveform, or the instruction as it was heard. */
@Composable
private fun Prompt(container: AppContainer, state: VoiceEditState, hasText: Boolean, hasSelection: Boolean) {
    val motion = MaterialTheme.motionScheme
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
        AnimatedContent(
            targetState = state.phase == Phase.LISTENING,
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)) togetherWith
                    fadeOut(motion.fastEffectsSpec())
            },
            label = "prompt",
        ) { listening ->
            if (listening) {
                LiveWaveform(container.capture.levels, Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 24.dp))
            } else {
                val heard = state.command.isNotEmpty()
                Text(
                    text = when {
                        heard -> "“${state.command}”"
                        state.phase == Phase.TRANSCRIBING -> "Working out what you asked for"
                        !hasText -> "Your edits appear in place, and you can undo them"
                        hasSelection -> "Changing only the selected text"
                        else -> "Try “make this shorter and friendlier”"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (heard) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
        }
    }
}

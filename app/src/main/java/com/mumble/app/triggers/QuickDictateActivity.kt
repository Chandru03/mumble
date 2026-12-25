package com.mumble.app.triggers

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.R
import com.mumble.app.container
import com.mumble.app.dictation.Phase
import com.mumble.app.text.LiveMerge
import com.mumble.app.ui.components.ElapsedTime
import com.mumble.app.ui.components.LiveWaveform
import com.mumble.app.ui.components.PanelShape
import com.mumble.app.ui.components.QuietButton
import com.mumble.app.ui.components.RecordButton
import com.mumble.app.ui.components.StreamingText
import com.mumble.app.ui.components.hairline
import com.mumble.app.ui.components.rememberMicPermission
import com.mumble.app.ui.theme.MonoText
import com.mumble.app.ui.theme.MumbleTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Starts recording the moment it opens, floats over whatever app is in use, and gets out of the way
 * when the text is ready, so auto-paste lands back in the field the user came from.
 */
class QuickDictateActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        // Recording carries on in the background. Coming back later should start a new one rather
        // than pasting this text into whatever app is open by then.
        if (!isChangingConfigurations) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settings by container.settings.state.collectAsStateWithLifecycle()
            MumbleTheme(settings.theme) { OverlayPanel(onGone = ::finish) { close -> QuickDictation(close) } }
        }
    }

    @Composable
    private fun ColumnScope.QuickDictation(close: () -> Unit) {
        val controller = container.dictation
        val state by controller.state.collectAsStateWithLifecycle()
        var started by remember { mutableStateOf(false) }
        val micAllowed = rememberMicPermission(
            onGranted = { started = controller.start() },
            onDenied = close,
        )

        LaunchedEffect(Unit) {
            // False when a recording from the app is still going; this panel then only shows it.
            if (micAllowed()) started = controller.start()
        }
        LaunchedEffect(started, state.phase) {
            if (started && state.phase == Phase.DONE) {
                val text = state.text
                val copied = state.copied
                val paste = container.settings.current().autoPaste
                delay(if (paste) 250 else 1_400) // Long enough to see that it worked.
                close()
                // Outlives this activity, which has to be gone before the other app has focus again.
                if (paste) container.scope.launch { PasteAccessibilityService.paste(text, copied) }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LiveWaveform(container.capture.levels, Modifier.weight(1f).height(36.dp))
            ElapsedTime(container.capture.elapsedMs, style = MonoText.copy(fontSize = 14.sp))
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 240.dp), contentAlignment = Alignment.CenterStart) {
            val showing = state.text.ifEmpty { LiveMerge.join(state.live, state.tail) }
            AnimatedContent(
                targetState = state.error ?: if (showing.isEmpty()) "Listening" else null,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "message",
            ) { message ->
                if (message != null) {
                    Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val scroll = rememberScrollState()
                    LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
                    StreamingText(
                        showing,
                        streaming = state.phase.isBusy,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.verticalScroll(scroll),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state.phase) {
                    Phase.DONE -> if (state.copied) "Copied" else "Done"
                    Phase.TRANSCRIBING, Phase.WRITING -> "Tidying up"
                    else -> ""
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            RecordButton(
                phase = state.phase,
                levels = container.capture.levels,
                onStart = {
                    val began = micAllowed() && controller.start()
                    if (began) started = true
                    began
                },
                onStop = controller::stop,
                size = 72.dp,
                label = "Start dictating",
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                QuietButton(
                    R.drawable.ic_close, if (started && state.phase.isBusy) "Cancel" else "Close",
                    onClick = {
                        if (started && state.phase.isBusy) controller.cancel()
                        close()
                    },
                )
            }
        }
        BackHandler {
            if (started && state.phase.isBusy) controller.cancel()
            close()
        }
    }
}

/** A card that springs up from the bottom over another app, and calls [onGone] once it has left. */
@Composable
fun OverlayPanel(onGone: () -> Unit, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val motion = MaterialTheme.motionScheme
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = { visible.targetState = false }
    LaunchedEffect(visible.isIdle, visible.currentState) {
        if (visible.isIdle && !visible.currentState && !visible.targetState) onGone()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(visible, enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f)))
        }
        AnimatedVisibility(
            visible,
            enter = slideInVertically(motion.defaultSpatialSpec()) { it } + fadeIn(motion.defaultEffectsSpec()),
            exit = slideOutVertically(motion.fastSpatialSpec()) { it } + fadeOut(motion.fastEffectsSpec()),
        ) {
            Surface(
                shape = PanelShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = hairline(),
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .clickable(enabled = false) { },
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content(close) }
            }
        }
    }
}

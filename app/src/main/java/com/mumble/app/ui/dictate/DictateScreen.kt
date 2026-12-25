package com.mumble.app.ui.dictate

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.audio.MicChoice
import com.mumble.app.audio.MicKind
import com.mumble.app.data.AppSettings
import com.mumble.app.dictation.DictationState
import com.mumble.app.dictation.Heard
import com.mumble.app.dictation.Phase
import com.mumble.app.model.OutputStyle
import com.mumble.app.triggers.shareText
import com.mumble.app.ui.components.ElapsedTime
import com.mumble.app.ui.components.Headline
import com.mumble.app.ui.components.LanguageSheet
import com.mumble.app.ui.components.LatticeMode
import com.mumble.app.ui.components.LiveCaptions
import com.mumble.app.ui.components.LiveWaveform
import com.mumble.app.ui.components.MicSheet
import com.mumble.app.ui.components.ModelStatusPill
import com.mumble.app.ui.components.OutputCard
import com.mumble.app.ui.components.PickerChip
import com.mumble.app.ui.components.QuietButton
import com.mumble.app.ui.components.RecordButton
import com.mumble.app.ui.components.SaltLattice
import com.mumble.app.ui.components.Segmented
import com.mumble.app.ui.components.StyleSelector
import com.mumble.app.ui.components.Symbol
import com.mumble.app.ui.components.hairline
import com.mumble.app.ui.components.micIcon
import com.mumble.app.ui.components.openAppSettings
import com.mumble.app.ui.components.rememberMicPermission
import com.mumble.app.ui.theme.MonoText
import kotlinx.coroutines.launch

private enum class Mode(val label: String) { DICTATE("Dictate"), EDIT("Voice edit") }

@Composable
fun DictateScreen(container: AppContainer, onOpenModels: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val status by container.models.status.collectAsStateWithLifecycle()
    val dictation by container.dictation.state.collectAsStateWithLifecycle()
    val edit by container.voiceEdit.state.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(Mode.DICTATE) }
    val busy = dictation.phase.isBusy || edit.phase.isBusy

    val micAllowed = rememberMicPermission(onDenied = {
        scope.launch {
            val result = snackbar.showSnackbar("Mumble needs the microphone to hear you.", "Settings")
            if (result == SnackbarResult.ActionPerformed) context.openAppSettings()
        }
    })

    val error = dictation.error ?: edit.error
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        val action = if (dictation.modelMissing || edit.modelMissing) "Add model" else null
        val result = snackbar.showSnackbar(error, action, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) onOpenModels()
        container.dictation.dismissError()
        container.voiceEdit.dismissError()
    }

    val guides = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.03f)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { insets ->
        BoxWithConstraints(
            Modifier
                // The site's three faint column lines.
                .drawBehind {
                    for (i in 1..3) drawRect(guides, Offset(size.width * i / 4, 0f), Size(1.dp.toPx(), size.height))
                }
                .padding(insets)
                .fillMaxSize(),
        ) {
            val shape = when {
                maxWidth >= 600.dp && maxWidth > maxHeight * 1.15f -> Shape.WIDE
                maxHeight < 720.dp -> Shape.SQUAT
                else -> Shape.TALL
            }
            val roomy = maxWidth >= 600.dp
            val oneRow = shape != Shape.TALL || roomy
            val modes = @Composable {
                Segmented(Mode.entries, mode, onSelect = { mode = it }, label = { it.label }, enabled = !busy)
            }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = if (shape == Shape.TALL) 12.dp else 4.dp)) {
                    // On the cover screen the mark stands alone, which leaves the middle to the switch.
                    Wordmark(Modifier.align(Alignment.CenterStart), name = !oneRow || roomy)
                    if (oneRow) Box(Modifier.align(Alignment.Center)) { modes() }
                    ModelStatusPill(status, onClick = onOpenModels, Modifier.align(Alignment.CenterEnd))
                }
                if (!oneRow) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp)) { modes() }
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = { fadeIn(MODE_FADE) togetherWith fadeOut(MODE_FADE) },
                    label = "mode",
                    modifier = Modifier.weight(1f).padding(top = if (shape == Shape.TALL) 16.dp else 8.dp),
                ) { current ->
                    when (current) {
                        Mode.DICTATE -> DictatePane(container, dictation, shape, micAllowed, onEdit = {
                            container.voiceEdit.load(it)
                            mode = Mode.EDIT
                        })
                        Mode.EDIT -> VoiceEditPane(container, container.voiceEdit, edit, micAllowed)
                    }
                }
            }
        }
    }
}

/**
 * How the page is laid out. TALL is an ordinary phone. SQUAT is short and wide like a passport, which
 * is a Fold's cover screen. WIDE is a Fold opened out, or a phone on its side.
 */
private enum class Shape { TALL, SQUAT, WIDE }

@Composable
private fun Wordmark(modifier: Modifier = Modifier, name: Boolean = true) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Symbol(R.drawable.ic_mumble, "Mumble".takeUnless { name }, size = 28.dp)
        if (name) Text("mumble", style = MaterialTheme.typography.titleLarge)
    }
}

private val MODE_FADE = tween<Float>(180)

@Composable
private fun DictatePane(
    container: AppContainer,
    state: DictationState,
    shape: Shape,
    micAllowed: () -> Boolean,
    onEdit: (String) -> Unit,
) {
    if (shape == Shape.WIDE) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Stage(container, state, shape, onEdit, Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp))
            Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                Controls(container, state, shape, micAllowed)
            }
        }
    } else {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Stage(
                container, state, shape, onEdit,
                Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp),
            )
            Column(Modifier.widthIn(max = 560.dp)) { Controls(container, state, shape, micAllowed) }
        }
    }
}

/** Everything above the controls: the crystals, the words as they're heard, then the finished text. */
@Composable
private fun Stage(
    container: AppContainer,
    state: DictationState,
    shape: Shape,
    onEdit: (String) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = state.phase == Phase.WRITING || state.phase == Phase.DONE,
        transitionSpec = {
            (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 24 }) togetherWith
                fadeOut(motion.fastEffectsSpec())
        },
        label = "stage",
        modifier = modifier,
    ) { finished ->
        if (!finished) {
            Hearing(container, state)
        } else {
            // Close to the controls: just above them, or level with them when they're at the side.
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = if (shape == Shape.WIDE) Alignment.Center else Alignment.BottomCenter,
            ) {
                OutputCard(
                    raw = state.raw,
                    text = state.text,
                    language = state.language,
                    streaming = state.phase == Phase.WRITING,
                    copied = state.copied,
                    stats = state.stats,
                    onCopy = container.clipboard::copy,
                    onShare = context::shareText,
                    modifier = Modifier.fillMaxWidth(),
                    compact = shape == Shape.SQUAT,
                    actions = {
                        QuietButton(
                            R.drawable.ic_edit_note, "Edit with your voice",
                            onClick = { onEdit(state.text) },
                            enabled = state.phase == Phase.DONE,
                        )
                    },
                )
            }
        }
    }
}

private enum class Below { WELCOME, WAITING, WORDS }

/** The crystals, which step back to make room as soon as there are words to read. */
@Composable
private fun Hearing(container: AppContainer, state: DictationState) {
    val motion = MaterialTheme.motionScheme
    val heard = Heard(state.live, state.tail)
    val below = when {
        state.phase == Phase.IDLE -> Below.WELCOME
        heard.isEmpty -> Below.WAITING
        else -> Below.WORDS
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        val large = room >= 380.dp && maxWidth >= 380.dp
        // The words come first: the crystals get whatever height the welcome text leaves over.
        var welcome by remember { mutableStateOf(200.dp) }
        val density = LocalDensity.current
        val lattice by animateDpAsState(
            when (below) {
                Below.WELCOME -> (room - welcome).coerceIn(0.dp, 340.dp)
                Below.WAITING -> (room * 0.7f).coerceAtMost(380.dp)
                Below.WORDS -> minOf(room * 0.4f, room - 200.dp, 260.dp).coerceAtLeast(0.dp)
            },
            motion.slowSpatialSpec(), label = "lattice",
        )
        val above by animateDpAsState(
            if (below == Below.WELCOME) ((room - welcome - 340.dp) / 2).coerceAtLeast(0.dp) else 0.dp,
            motion.slowSpatialSpec(), label = "above",
        )
        // Springs overshoot, and a negative padding or height is an error.
        Column(Modifier.fillMaxSize().padding(top = above.coerceAtLeast(0.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
            SaltLattice(
                mode = when (state.phase) {
                    Phase.LISTENING -> LatticeMode.VOICE
                    Phase.TRANSCRIBING -> LatticeMode.WORKING
                    else -> LatticeMode.REST
                },
                levels = container.capture.levels,
                modifier = Modifier.fillMaxWidth().height(lattice.coerceAtLeast(0.dp)),
            )
            AnimatedContent(
                targetState = below,
                transitionSpec = {
                    (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 12 }) togetherWith
                        fadeOut(motion.fastEffectsSpec())
                },
                contentAlignment = Alignment.TopCenter,
                label = "below",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { shown ->
                when (shown) {
                    Below.WELCOME -> Welcome(
                        large = large,
                        modifier = Modifier.onSizeChanged { welcome = with(density) { it.height.toDp() } },
                    )
                    Below.WAITING -> Text(
                        if (state.phase == Phase.LISTENING) "listening" else "writing it down",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    )
                    Below.WORDS -> LiveCaptions(
                        heard,
                        MaterialTheme.typography.headlineSmall,
                        Modifier.fillMaxSize().padding(horizontal = 8.dp).padding(bottom = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Welcome(large: Boolean, modifier: Modifier = Modifier) {
    // The outer box takes the height on offer, so the column inside can be measured at its own.
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(
            modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (large) 16.dp else 12.dp),
        ) {
            val type = MaterialTheme.typography
            Headline("say it messy.", "read it sharp.", if (large) type.displayMedium else type.displaySmall)
            Text(
                "Tap to start and stop, or hold while you talk.",
                style = type.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
    }
}

/** Thumb zone: language and microphone, which become the waveform; then style; then record. */
@Composable
private fun Controls(container: AppContainer, state: DictationState, shape: Shape, micAllowed: () -> Boolean) {
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val settings by container.settings.state.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = if (shape == Shape.SQUAT) 4.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (shape == Shape.WIDE) 20.dp else 12.dp),
    ) {
        // Both live in the same pill, so nothing jumps when recording starts.
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = hairline(),
            modifier = Modifier.padding(horizontal = if (shape == Shape.WIDE) 0.dp else 24.dp).fillMaxWidth().height(52.dp),
        ) {
            AnimatedContent(
                targetState = state.phase == Phase.LISTENING,
                transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                contentAlignment = Alignment.Center,
                label = "input",
            ) { listening ->
                if (listening) ListeningStrip(container) else InputPickers(container, settings, enabled = !state.phase.isBusy)
            }
        }
        StyleSelector(
            selected = if (state.stats != null) state.style else settings.style,
            onSelect = { style: OutputStyle ->
                scope.launch { container.settings.setStyle(style) }
                container.dictation.restyle(style)
            },
            contentPadding = PaddingValues(horizontal = if (shape == Shape.WIDE) 0.dp else 16.dp),
            wrap = shape == Shape.WIDE,
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.phase != Phase.IDLE,
                    enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) {
                    QuietButton(
                        R.drawable.ic_close, if (state.phase.isBusy) "Cancel" else "Clear",
                        onClick = { if (state.phase.isBusy) container.dictation.cancel() else container.dictation.clear() },
                    )
                }
            }
            RecordButton(
                phase = state.phase,
                levels = container.capture.levels,
                onStart = { micAllowed() && container.dictation.start() },
                onStop = container.dictation::stop,
                label = "Start dictating",
                size = if (shape == Shape.SQUAT) 88.dp else 104.dp,
            )
            Spacer(Modifier.weight(1f))
        }
    }
}

/** What's being heard right now, through which microphone, and for how long. */
@Composable
private fun ListeningStrip(container: AppContainer) {
    val active by container.microphones.active.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
        Crossfade(active, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "active mic") { kind ->
            Symbol(
                if (kind == MicKind.HEADSET) R.drawable.ic_headset_mic else R.drawable.ic_smartphone,
                if (kind == MicKind.HEADSET) "Listening through your earphones" else "Listening through the phone",
                size = 18.dp,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LiveWaveform(container.capture.levels, Modifier.weight(1f).height(36.dp))
        ElapsedTime(container.capture.elapsedMs, style = MonoText.copy(fontSize = 14.sp))
    }
}

@Composable
private fun InputPickers(container: AppContainer, settings: AppSettings, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    val headset by container.microphones.headset.collectAsStateWithLifecycle()
    val live by container.live.languages.collectAsStateWithLifecycle()
    val speech by container.speech.installed.collectAsStateWithLifecycle()
    var pickLanguage by rememberSaveable { mutableStateOf(false) }
    var pickMic by rememberSaveable { mutableStateOf(false) }

    Row(
        Modifier.fillMaxSize().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        PickerChip(
            icon = R.drawable.ic_translate,
            label = settings.language.label,
            description = "Language",
            enabled = enabled,
            onClick = { pickLanguage = true },
            modifier = Modifier.weight(1f, fill = false),
        )
        Box(Modifier.size(1.dp, 20.dp).background(MaterialTheme.colorScheme.outlineVariant))
        PickerChip(
            icon = micIcon(settings.mic, headset != null),
            label = micLabel(settings.mic, headset),
            description = "Microphone",
            enabled = enabled,
            onClick = { pickMic = true },
            modifier = Modifier.weight(1f, fill = false),
        )
    }

    if (pickLanguage) {
        LanguageSheet(
            selected = settings.language,
            live = live,
            hasSpeechModel = speech.isNotEmpty(),
            onSelect = {
                container.speech.warmUp(it)
                scope.launch { container.settings.setLanguage(it) }
            },
            onDownload = { container.scope.launch { container.live.download(it) } },
            onDismiss = { pickLanguage = false },
        )
    }
    if (pickMic) {
        MicSheet(
            selected = settings.mic,
            headset = headset,
            onSelect = { scope.launch { container.settings.setMic(it) } },
            onDismiss = { pickMic = false },
        )
    }
}

/** Names the microphone that will really be used, not just the setting. */
fun micLabel(choice: MicChoice, headset: String?) = when {
    headset == null -> "Phone"
    choice == MicChoice.PHONE -> "Phone"
    choice == MicChoice.BOTH -> "Both"
    else -> headset
}

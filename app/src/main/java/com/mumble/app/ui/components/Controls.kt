package com.mumble.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mumble.app.R
import com.mumble.app.audio.MicChoice
import com.mumble.app.dictation.LiveLanguages
import com.mumble.app.dictation.LiveSpeed
import com.mumble.app.llm.ModelStatus
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import com.mumble.app.ui.theme.LocalBrand
import com.mumble.app.ui.theme.MonoLabel
import com.mumble.app.ui.theme.MonoText
import java.util.Locale
import kotlinx.coroutines.launch

val CardShape = RoundedCornerShape(16.dp)
val PanelShape = RoundedCornerShape(24.dp)

@Composable
fun Symbol(
    @DrawableRes id: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
) = Icon(painterResource(id), contentDescription, modifier.size(size), tint)

@Composable
fun hairline() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/** Two lines, salt then signal, the way saltlab.app writes its headlines. */
@Composable
fun Headline(first: String, second: String, style: TextStyle, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Center) {
    val brush = LocalBrand.current.headline
    Text(
        buildAnnotatedString {
            append(first)
            append("\n")
            withStyle(SpanStyle(brush = brush)) { append(second) }
        },
        style = style,
        textAlign = textAlign,
        modifier = modifier.semantics { heading() },
    )
}

/** A small blue section label. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) = Text(
    text.uppercase(Locale.getDefault()),
    style = MonoLabel,
    color = color,
    modifier = modifier.semantics {
        contentDescription = text
        heading()
    },
)

/** The site's card: a shade up from the page, held by a hairline. One per screen may carry the [accent] corner. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    shape: Shape = PanelShape,
    accent: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val signal = LocalBrand.current.signal
    Surface(modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, border = hairline()) {
        Box(
            if (!accent) Modifier else Modifier.drawBehind {
                val radius = 168.dp.toPx()
                drawCircle(
                    Brush.linearGradient(
                        listOf(signal.copy(alpha = 0.16f), signal.copy(alpha = 0f)),
                        start = Offset(size.width, 0f),
                        end = Offset(size.width - radius * 0.8f, radius * 0.8f),
                    ),
                    radius,
                    Offset(size.width, 0f),
                )
            },
            content = content,
        )
    }
}

/** The one thing to do next: solid signal blue. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = LocalBrand.current.fill,
    contentColor: Color = Color.White,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        interactionSource = source,
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = contentColor,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContentColor = MaterialTheme.colorScheme.outline,
        ),
        modifier = modifier.heightIn(min = 48.dp).pressable(source),
        content = content,
    )
}

/** A round, outlined icon button for everything that isn't the main action. */
@Composable
fun QuietButton(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 52.dp,
) {
    val source = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        contentColor = if (enabled) colors.onSurface else colors.outline.copy(alpha = 0.6f),
        border = hairline(),
        interactionSource = source,
        modifier = modifier.size(size).pressable(source),
    ) { Box(contentAlignment = Alignment.Center) { Symbol(icon, description) } }
}

/** Gives a little under the finger. */
@Composable
fun Modifier.pressable(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** A few choices side by side, equally wide. The marker slides to the chosen one. */
@Composable
fun <T> Segmented(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val position by animateFloatAsState(options.indexOf(selected).toFloat(), motion.defaultSpatialSpec(), label = "marker")
    val dim by animateFloatAsState(if (enabled) 1f else 0.4f, motion.defaultEffectsSpec(), label = "dim")
    Row(
        modifier
            .width(IntrinsicSize.Max)
            .graphicsLayer { alpha = dim }
            .border(hairline(), CircleShape)
            .drawBehind {
                val inset = 4.dp.toPx()
                val width = (size.width - inset * 2) / options.size
                val at = Offset(inset + width * position, inset)
                val area = Size(width, size.height - inset * 2)
                val round = CornerRadius(area.height / 2)
                drawRoundRect(colors.surfaceContainerHighest, at, area, round)
                drawRoundRect(colors.outlineVariant, at, area, round, Stroke(1.dp.toPx()))
            }
            .padding(4.dp)
            .selectableGroup(),
    ) {
        options.forEach { option ->
            val chosen = option == selected
            val color by animateColorAsState(
                if (chosen) colors.onSurface else colors.onSurfaceVariant, motion.defaultEffectsSpec(), label = "label",
            )
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(CircleShape)
                    .selectable(chosen, enabled = enabled, role = Role.RadioButton) { onSelect(option) }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label(option), color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
        }
    }
}

/** The five ways to write it, as outlined pills: in one scrolling row, or on several lines with [wrap]. */
@Composable
fun StyleSelector(
    selected: OutputStyle,
    onSelect: (OutputStyle) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    wrap: Boolean = false,
) {
    val pills = @Composable { OutputStyle.entries.forEach { StylePill(it, it == selected, enabled) { onSelect(it) } } }
    if (wrap) {
        FlowRow(
            modifier.fillMaxWidth().padding(contentPadding).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = 3,
        ) { pills() }
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .wrapContentWidth()
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pills()
    }
}

@Composable
private fun StylePill(style: OutputStyle, chosen: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val visible = remember { BringIntoViewRequester() }
    LaunchedEffect(chosen) { if (chosen) visible.bringIntoView() }
    val fill by animateColorAsState(
        if (chosen) colors.primary.copy(alpha = 0.14f) else colors.onSurface.copy(alpha = 0.04f),
        motion.defaultEffectsSpec(), label = "fill",
    )
    val edge by animateColorAsState(
        if (chosen) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant, motion.defaultEffectsSpec(), label = "edge",
    )
    val text by animateColorAsState(
        if (chosen) colors.onPrimaryContainer else colors.onSurfaceVariant, motion.defaultEffectsSpec(), label = "text",
    )
    Box(
        Modifier
            .bringIntoViewRequester(visible)
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .drawBehind { drawRect(fill) }
            .border(1.dp, edge, CircleShape)
            .selectable(chosen, enabled = enabled, role = Role.RadioButton) { onSelect() }
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center,
    ) { Text(style.label, color = text, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
}

/** Whether the on-device model is awake, in the site's pill: a green dot means it's live. */
@Composable
fun ModelStatusPill(status: ModelStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val failed = status is ModelStatus.Error
    val dot by animateColorAsState(
        when (status) {
            is ModelStatus.Ready -> colors.tertiary
            is ModelStatus.Error -> colors.error
            else -> colors.outline
        },
        motion.defaultEffectsSpec(), label = "dot",
    )
    val tone by animateColorAsState(if (failed) colors.error else colors.primary, motion.defaultEffectsSpec(), label = "tone")
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = tone.copy(alpha = 0.08f),
        contentColor = tone,
        border = BorderStroke(1.dp, tone.copy(alpha = 0.25f)),
        modifier = modifier.heightIn(min = 32.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp).animateContentSize(motion.defaultSpatialSpec()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (status is ModelStatus.Loading) {
                CrystalLoader(16.dp)
            } else {
                Box(Modifier.size(6.dp).background(dot, CircleShape))
            }
            AnimatedContent(
                targetState = when (status) {
                    ModelStatus.NotLoaded -> "Not loaded"
                    is ModelStatus.Loading -> "Loading"
                    is ModelStatus.Ready -> "Ready"
                    is ModelStatus.Error -> "Error"
                },
                transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                label = "status",
            ) {
                Text(
                    it.uppercase(Locale.getDefault()),
                    style = MonoLabel,
                    modifier = Modifier.semantics { contentDescription = "Model: $it" },
                )
            }
        }
    }
}

/** One small fact about a dictation. */
@Composable
fun StatChip(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MonoText,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier
        .border(hairline(), CircleShape)
        .padding(horizontal = 12.dp, vertical = 6.dp),
)

/** Says what's chosen and opens a list to change it. */
@Composable
fun PickerChip(
    @DrawableRes icon: Int,
    label: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$description: $label" }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Symbol(icon, null, size = 18.dp, tint = colors.primary)
        AnimatedContent(
            targetState = label,
            transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
            label = "picker",
            modifier = Modifier.weight(1f, fill = false),
        ) { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge) }
        Symbol(R.drawable.ic_arrow_drop_down, null, size = 16.dp, tint = colors.onSurfaceVariant)
    }
}

@Composable
fun LanguageSheet(
    selected: Language,
    live: LiveLanguages,
    hasSpeechModel: Boolean,
    onSelect: (Language) -> Unit,
    onDownload: (Language) -> Unit,
    onDismiss: () -> Unit,
) {
    ChoiceSheet("spoken language", onDismiss) { choose ->
        items(Language.entries, key = { it.code }) { language ->
            val speed = if (hasSpeechModel) LiveSpeed.INSTANT else live.speed(language)
            ChoiceRow(
                title = language.nativeName,
                subtitle = when (speed) {
                    LiveSpeed.INSTANT -> if (language == Language.AUTO) "English or Lithuanian" else null
                    LiveSpeed.DOWNLOADING -> "Getting instant words"
                    LiveSpeed.DOWNLOADABLE, LiveSpeed.DELAYED -> "Words appear a moment behind"
                },
                chosen = language == selected,
                onClick = { choose { onSelect(language) } },
                trailing = if (speed == LiveSpeed.DOWNLOADABLE) {
                    {
                        TextButton(onClick = { onDownload(language) }) {
                            Symbol(R.drawable.ic_bolt, null, size = 16.dp)
                            Text("Make instant", Modifier.padding(start = 6.dp))
                        }
                    }
                } else {
                    null
                },
            )
        }
    }
}

@DrawableRes
fun micIcon(choice: MicChoice, headsetConnected: Boolean): Int = when (choice) {
    MicChoice.AUTO -> if (headsetConnected) R.drawable.ic_headset_mic else R.drawable.ic_mic
    MicChoice.PHONE -> R.drawable.ic_smartphone
    MicChoice.HEADSET -> R.drawable.ic_headset_mic
    MicChoice.BOTH -> R.drawable.ic_hearing
}

/** Which microphone to use. Earphone options stay visible but explain themselves when none are connected. */
@Composable
fun MicSheet(selected: MicChoice, headset: String?, onSelect: (MicChoice) -> Unit, onDismiss: () -> Unit) {
    ChoiceSheet("microphone", onDismiss) { choose ->
        items(MicChoice.entries, key = { it.name }) { choice ->
            val needsHeadset = choice == MicChoice.HEADSET || choice == MicChoice.BOTH
            ChoiceRow(
                icon = micIcon(choice, headset != null),
                title = if (choice == MicChoice.HEADSET && headset != null) headset else choice.label,
                subtitle = if (needsHeadset && headset == null) "None connected, so the phone is used" else choice.summary,
                chosen = choice == selected,
                onClick = { choose { onSelect(choice) } },
            )
        }
        item {
            Text(
                "Music pauses while Bluetooth earphones are listening.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

/** A bottom sheet with one choice to make. Choosing slides it away. */
@Composable
private fun ChoiceSheet(title: String, onDismiss: () -> Unit, rows: LazyListScope.(choose: (() -> Unit) -> Unit) -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).semantics { heading() },
        )
        LazyColumn(
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            rows { action ->
                action()
                scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    subtitle: String?,
    chosen: Boolean,
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        colors.primary.copy(alpha = if (chosen) 0.1f else 0f), MaterialTheme.motionScheme.fastEffectsSpec(), label = "chosen",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .drawBehind { drawRect(background) }
            .selectable(chosen, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Symbol(icon, null, tint = if (chosen) colors.primary else colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        trailing?.invoke()
        if (chosen) Symbol(R.drawable.ic_check, null, tint = colors.primary)
    }
}

/** Rows that belong together, on one card. Separate them with [Divider]. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Panel(modifier.fillMaxWidth(), shape = CardShape) { Column(content = content) }
}

@Composable
fun Divider(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))

@Composable
fun GroupRow(
    title: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 68.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Symbol(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.invoke()
    }
}

/** Marks a row that opens another page. */
@Composable
fun More() = Symbol(R.drawable.ic_chevron_right, null, size = 18.dp, tint = MaterialTheme.colorScheme.outline)

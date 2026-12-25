package com.mumble.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.mumble.app.R
import com.mumble.app.dictation.SessionStats
import com.mumble.app.model.Language
import com.mumble.app.text.Fillers
import com.mumble.app.ui.theme.MonoText

/**
 * The finished text, with the raw transcript one tap away. Used on Dictate and in History.
 *
 * @param compact folds everything around the text into two rows, for screens with little height.
 */
@Composable
fun OutputCard(
    raw: String,
    text: String,
    language: Language,
    streaming: Boolean,
    copied: Boolean,
    stats: SessionStats?,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    val motion = MaterialTheme.motionScheme
    var showRaw by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()

    LaunchedEffect(streaming, scroll.maxValue) {
        if (streaming && !showRaw) scroll.animateScrollTo(scroll.maxValue)
    }

    Panel(modifier) {
        Column(
            Modifier.animateContentSize(motion.defaultSpatialSpec()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        ) {
            val visibleText = if (showRaw) raw else text
            val buttons = @Composable {
                QuietButton(R.drawable.ic_share, "Share", onClick = { onShare(visibleText) }, enabled = !streaming)
                actions()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Segmented(
                    options = listOf(false, true),
                    selected = showRaw,
                    onSelect = { showRaw = it },
                    label = { if (it) "Raw" else "Cleaned" },
                    modifier = Modifier.weight(1f),
                )
                if (compact) buttons()
            }
            AnimatedContent(
                targetState = showRaw,
                transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                label = "cleaned or raw",
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 8.dp),
            ) { rawVisible ->
                if (rawVisible) {
                    RawTranscript(raw, language)
                } else {
                    StreamingText(text, streaming, MaterialTheme.typography.bodyLarge)
                }
            }
            AnimatedVisibility(
                visible = !streaming && stats != null && !compact,
                enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
            ) { stats?.let { StatChips(it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (compact) {
                    Text(
                        stats?.takeUnless { streaming }?.let { facts(it).joinToString("\n") }.orEmpty(),
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MonoText,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                    )
                }
                CopyButton(copied && !showRaw, enabled = !streaming, Modifier.weight(1f)) { onCopy(visibleText) }
                if (!compact) buttons()
            }
        }
    }
}

@Composable
fun CopyButton(copied: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    PrimaryButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 52.dp)) {
        AnimatedContent(
            targetState = copied,
            transitionSpec = { fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
            label = "copy",
        ) { done ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(if (done) R.drawable.ic_check else R.drawable.ic_content_copy, null, size = 18.dp)
                Text(if (done) "Copied" else "Copy", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun RawTranscript(raw: String, language: Language) {
    val struck = SpanStyle(color = MaterialTheme.colorScheme.outline, textDecoration = TextDecoration.LineThrough)
    val text = remember(raw, language, struck) {
        buildAnnotatedString {
            append(raw)
            Fillers.hardRanges(raw, language).forEach { addStyle(struck, it.first, it.last + 1) }
        }
    }
    SelectionContainer {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatChips(stats: SessionStats) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        facts(stats).forEach { StatChip(it) }
    }
}

private fun facts(stats: SessionStats) = buildList {
    if (stats.wpm > 0) add("${stats.wpm} wpm")
    if (stats.fillersRemoved > 0) add(count(stats.fillersRemoved, "filler") + " removed")
    if (stats.vocabFixes > 0) add(count(stats.vocabFixes, "spelling") + " fixed")
    if (stats.timeSavedMs >= 1000) add(formatDuration(stats.timeSavedMs) + " saved")
}

fun count(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

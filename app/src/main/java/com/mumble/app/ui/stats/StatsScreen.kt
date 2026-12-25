package com.mumble.app.ui.stats

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.AppContainer
import com.mumble.app.data.Totals
import com.mumble.app.text.TextStats
import com.mumble.app.ui.components.Label
import com.mumble.app.ui.components.Panel
import com.mumble.app.ui.components.SITE_EASE
import com.mumble.app.ui.components.formatDuration
import com.mumble.app.ui.theme.LocalBrand
import com.mumble.app.ui.theme.MonoText
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.flow.map

@Composable
fun StatsScreen(container: AppContainer) {
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val totals by remember { container.sessions.totals() }.collectAsStateWithLifecycle(null)
    val savedMs by remember(settings.typingWpm) { container.sessions.timeSavedMs(settings.typingWpm) }
        .collectAsStateWithLifecycle(0L)
    val week by remember { weekOfWords(container) }.collectAsStateWithLifecycle(emptyList())
    val current = totals ?: return

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                "stats",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp).semantics { heading() },
            )
            TimeSaved(savedMs, current)
            Figures(current)
            Speed(TextStats.wordsPerMinute(current.words, current.speakingMs), settings.typingWpm)
            WeekChart(week)
        }
    }
}

@Composable
private fun TimeSaved(savedMs: Long, totals: Totals) {
    Panel(Modifier.fillMaxWidth(), accent = true) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Time saved")
            val shown = remember { Animatable(0f) }
            LaunchedEffect(savedMs) { shown.animateTo(savedMs.toFloat(), tween(900, easing = SITE_EASE)) }
            Text(
                formatDuration(shown.value.toLong()),
                style = MaterialTheme.typography.displayLarge.copy(brush = LocalBrand.current.headline),
            )
            Text(
                if (totals.sessions == 0) "Dictate something and your numbers show up here" else "Compared with typing the same words",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Four numbers in a hairline grid, like the facts on saltlab.app. */
@Composable
private fun Figures(totals: Totals) {
    Panel(Modifier.fillMaxWidth()) {
        val line = MaterialTheme.colorScheme.outlineVariant
        Column(
            Modifier.drawBehind {
                val width = 1.dp.toPx()
                drawRect(line, Offset(size.width / 2, 0f), Size(width, size.height))
                drawRect(line, Offset(0f, size.height / 2), Size(size.width, width))
            },
        ) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                Figure("Spoken", totals.words, "words so far", Modifier.weight(1f))
                Figure("Sessions", totals.sessions, "dictations", Modifier.weight(1f))
            }
            Row(Modifier.height(IntrinsicSize.Min)) {
                Figure("Fillers", totals.fillers, "ums removed", Modifier.weight(1f))
                Figure("Spelling", totals.vocabFixes, "terms fixed", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Figure(label: String, value: Int, caption: String, modifier: Modifier) {
    Column(
        modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Label(label)
        Text(number(value), style = MaterialTheme.typography.displaySmall)
        Text(
            caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Two bars on one scale: how fast you talk against how fast you type. */
@Composable
private fun Speed(speakingWpm: Int, typingWpm: Int) {
    Chart("Words per minute") {
        val scale = maxOf(speakingWpm, typingWpm, 1).toFloat()
        SpeedBar("Speaking", speakingWpm, speakingWpm / scale, MaterialTheme.colorScheme.primary)
        SpeedBar("Typing", typingWpm, typingWpm / scale, MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun SpeedBar(label: String, value: Int, fraction: Float, color: Color) {
    val shown = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(fraction) { shown.animateTo(fraction, spec) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(if (value == 0) "–" else "$value", style = MonoText.copy(fontSize = 14.sp))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .graphicsLayer {
                    scaleX = shown.value.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
                .background(color),
        )
    }
}

private data class Day(val date: LocalDate, val words: Int)

private fun weekOfWords(container: AppContainer) = LocalDate.now().let { today ->
    val zone = ZoneId.systemDefault()
    val first = today.minusDays(6)
    container.sessions.wordsSince(first.atStartOfDay(zone).toInstant().toEpochMilli()).map { points ->
        val byDay = points.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
        (0L..6L).map { offset ->
            val date = first.plusDays(offset)
            Day(date, byDay[date].orEmpty().sumOf { it.spokenWords })
        }
    }
}

/** Words spoken per day. Tapping a day shows its number; the latest is selected to begin with. */
@Composable
private fun WeekChart(week: List<Day>) {
    if (week.isEmpty()) return
    var selected by remember { mutableIntStateOf(week.lastIndex) }
    val day = week[selected]
    val max = week.maxOf { it.words }.coerceAtLeast(1)
    Chart("Last 7 days") {
        Text(
            "${number(day.words)} words on ${day.date.format(DateTimeFormatter.ofPattern("EEEE"))}",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().height(148.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            week.forEachIndexed { index, item ->
                DayBar(item, item.words / max.toFloat(), index == selected, Modifier.weight(1f)) { selected = index }
            }
        }
    }
}

@Composable
private fun DayBar(day: Day, fraction: Float, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val grown = remember { Animatable(0f) }
    LaunchedEffect(fraction) { grown.animateTo(fraction, motion.slowSpatialSpec()) }
    val fill by animateColorAsState(if (selected) colors.primary else colors.outline, motion.defaultEffectsSpec(), label = "fill")
    Column(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${day.date.dayOfWeek}: ${day.words} words" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.weight(1f).widthIn(max = 28.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            if (day.words > 0) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(grown.value.coerceIn(0.03f, 1f))
                        .background(fill, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
        Text(
            day.date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
            style = MonoText,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Chart(title: String, content: @Composable ColumnScope.() -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Label(title)
            content()
        }
    }
}

private fun number(value: Int): String = NumberFormat.getIntegerInstance().format(value)

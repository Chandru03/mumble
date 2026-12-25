package com.mumble.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mumble.app.ui.theme.MonoText
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val FRAME_NANOS = 40_000_000f

/** Recent loudness as bars that glide left. New bars grow in on the right edge. */
@Composable
fun LiveWaveform(levels: Flow<Float>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val history = remember { ArrayDeque<Float>() }
    var now by remember { mutableLongStateOf(0L) }
    var lastArrival by remember { mutableLongStateOf(0L) }

    LaunchedEffect(levels) {
        launch {
            levels.collect {
                history.addLast(it)
                if (history.size > 400) history.removeFirst()
                lastArrival = System.nanoTime()
            }
        }
        // Levels arrive 25 times a second; interpolating between them keeps motion at full frame rate.
        while (true) withFrameNanos { now = System.nanoTime() }
    }

    Canvas(modifier.clipToBounds().clearAndSetSemantics { }) {
        val barWidth = 2.dp.toPx()
        val pitch = barWidth + 3.dp.toPx()
        val glide = ((now - lastArrival) / FRAME_NANOS).coerceIn(0f, 1f)
        val count = (size.width / pitch).toInt() + 2
        for (i in 0 until count) {
            val x = size.width - barWidth - (i - 1 + glide) * pitch
            val level = history.getOrNull(history.size - 1 - i) ?: 0f
            val growth = if (i == 0) glide else 1f
            val height = maxOf(barWidth, size.height * level * level * growth)
            val fade = (x / (size.width * 0.35f)).coerceIn(0f, 1f)
            drawRoundRect(
                color = color.copy(alpha = color.alpha * fade),
                topLeft = Offset(x, (size.height - height) / 2),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

/** m:ss, in its own composable so ticking only redraws these few digits. */
@Composable
fun ElapsedTime(elapsedMs: StateFlow<Long>, modifier: Modifier = Modifier, style: TextStyle = MonoText) {
    val elapsed by elapsedMs.collectAsStateWithLifecycle()
    Text(formatClock(elapsed / 1000), modifier, style = style)
}

fun formatClock(totalSeconds: Long): String =
    String.format(Locale.ROOT, "%d:%02d", totalSeconds / 60, totalSeconds % 60)

/** "45 sec", "12 min", "3 h 20 min". */
fun formatDuration(ms: Long): String {
    val seconds = ms / 1000
    val minutes = seconds / 60
    return when {
        seconds < 60 -> "$seconds sec"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

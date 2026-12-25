package com.mumble.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.mumble.app.dictation.Heard
import kotlinx.coroutines.launch

/**
 * Speech as it happens. The newest line stays at the bottom, older ones glide up and fade out at the
 * top. Words Gemma hasn't confirmed yet are a shade lighter.
 */
@Composable
fun LiveCaptions(heard: Heard, style: TextStyle, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val glide = remember { Animatable(0f) }
    var pendingShift by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val text = heard.all

    Box(
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fade = 56.dp.toPx().coerceAtMost(size.height / 3)
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = fade),
                    blendMode = BlendMode.DstIn,
                )
            },
        contentAlignment = Alignment.BottomStart,
    ) {
        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true)) {
            StreamingText(
                text,
                streaming = true,
                style = style,
                settledUntil = heard.settled.length,
                unsettledColor = MaterialTheme.colorScheme.onSurfaceVariant,
                from = captionStart(text),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationY = pendingShift + glide.value }
                    .onSizeChanged { size ->
                        val grown = size.height - height
                        if (height > 0 && grown > 0) {
                            // Hold the text where it was for this frame, then let it rise.
                            pendingShift = grown.toFloat()
                            scope.launch {
                                glide.snapTo(glide.value + grown)
                                pendingShift = 0f
                                glide.animateTo(0f, spec)
                            }
                        }
                        height = size.height
                    },
            )
        }
    }
}

/** Skips what has long since scrolled away, in steps, so an hour of talking costs no more than a minute. */
private fun captionStart(text: String): Int {
    if (text.length < 1_200) return 0
    val step = (text.length - 800) / 400 * 400
    return text.indexOf(' ', step).let { if (it < 0) step else it + 1 }
}

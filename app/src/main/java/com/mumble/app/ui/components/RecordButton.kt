package com.mumble.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mumble.app.R
import com.mumble.app.dictation.Phase
import kotlin.math.PI
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** Presses longer than this are push-to-talk: letting go stops the recording. */
private const val HOLD_MS = 450L

/** How round the crystal's corners are, as a share of its side. */
private const val CORNER = 0.26f

/**
 * The big button. Tap to start and tap to stop, or hold while talking. A blue salt crystal at rest;
 * listening turns it a notch, bleaches it to salt, and sends hairline echoes out with the voice.
 *
 * @param onStart returns whether recording actually began (it won't without mic permission).
 */
@Composable
fun RecordButton(
    phase: Phase,
    levels: Flow<Float>,
    onStart: () -> Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 104.dp,
    label: String = "Record",
) {
    val listening = phase == Phase.LISTENING
    val working = phase.isBusy && !listening
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme

    val currentPhase by rememberUpdatedState(phase)
    val currentStart by rememberUpdatedState(onStart)
    val currentStop by rememberUpdatedState(onStop)
    var pressed by remember { mutableStateOf(false) }

    val turn by animateFloatAsState(if (listening) 90f else 45f, spring(dampingRatio = 0.72f, stiffness = 260f), label = "turn")
    val press by animateFloatAsState(if (pressed) 0.93f else 1f, motion.fastSpatialSpec(), label = "press")
    val shrink by animateFloatAsState(if (working) 0.8f else 1f, motion.defaultSpatialSpec(), label = "shrink")
    val container by animateColorAsState(
        when {
            listening -> colors.onSurface
            working -> colors.surfaceContainerHigh
            else -> colors.primary
        },
        motion.defaultEffectsSpec(), label = "container",
    )
    val content by animateColorAsState(
        if (listening) colors.surface else colors.onPrimary,
        motion.defaultEffectsSpec(), label = "content",
    )

    val level = remember { Animatable(0f) }
    LaunchedEffect(listening) {
        if (listening) {
            levels.collectLatest { level.animateTo(it, spring(dampingRatio = 0.8f, stiffness = 500f)) }
        } else {
            level.animateTo(0f)
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size * 1.25f)
            .graphicsLayer {
                scaleX = press * shrink
                scaleY = press * shrink
            }
            .drawBehind {
                // Everything animated is read here, in the draw phase, so talking never recomposes.
                val side = size.toPx() * 0.72f
                val loud = level.value
                if (loud > 0.01f) {
                    val hairline = Stroke(1.dp.toPx())
                    crystal(side * (1.06f + 0.5f * loud), turn, container.copy(alpha = 0.22f * loud), hairline)
                    crystal(side * (1.03f + 0.26f * loud), turn, container.copy(alpha = 0.5f * loud), hairline)
                }
                crystal(side, turn, container)
            }
            .semantics {
                role = Role.Button
                contentDescription = when {
                    listening -> "Stop recording"
                    working -> "Working"
                    else -> label
                }
                onClick {
                    if (currentPhase == Phase.LISTENING) currentStop() else currentStart()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val wasListening = currentPhase == Phase.LISTENING
                    if (currentPhase.isBusy && !wasListening) return@awaitEachGesture
                    pressed = true
                    val started = !wasListening && currentStart()
                    var lastEvent = down.uptimeMillis
                    if (started) {
                        // Holding to talk ends when the finger lifts, even if it slid off the button.
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            change?.consume()
                            lastEvent = change?.uptimeMillis ?: lastEvent
                        } while (change?.pressed == true)
                        pressed = false
                        if (lastEvent - down.uptimeMillis > HOLD_MS) currentStop()
                    } else {
                        val up = waitForUpOrCancellation()
                        pressed = false
                        if (wasListening && up != null) currentStop()
                    }
                }
            },
    ) {
        AnimatedContent(
            targetState = when {
                listening -> R.drawable.ic_stop
                working -> 0
                else -> R.drawable.ic_mic
            },
            transitionSpec = {
                (scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f) + fadeIn(motion.fastEffectsSpec())) togetherWith
                    (scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f) + fadeOut(motion.fastEffectsSpec()))
            },
            contentAlignment = Alignment.Center,
            label = "icon",
        ) { icon ->
            if (icon == 0) {
                CrystalLoader(size, strokeWidth = 2.5.dp)
            } else if (icon == R.drawable.ic_stop) {
                Icon(painterResource(icon), contentDescription = null, Modifier.size(size * 0.36f), tint = content)
            } else {
                Icon(painterResource(icon), contentDescription = null, Modifier.size(size * 0.29f), tint = content)
            }
        }
    }
}

/** A light running around the edge of a crystal, for as long as something is being worked on. */
@Composable
fun CrystalLoader(size: Dp, modifier: Modifier = Modifier, strokeWidth: Dp = 1.5.dp) {
    val color = MaterialTheme.colorScheme.primary
    val lap = remember { Animatable(0f) }
    LaunchedEffect(Unit) { lap.animateTo(1f, infiniteRepeatable(tween(1_400, easing = LinearEasing))) }
    Canvas(modifier.size(size)) {
        val side = this.size.minDimension * 0.72f - strokeWidth.toPx()
        val radius = side * CORNER
        val around = 4 * (side - 2 * radius) + 2 * PI.toFloat() * radius
        crystal(side, 45f, color.copy(alpha = 0.2f), Stroke(strokeWidth.toPx()))
        crystal(
            side, 45f, color,
            Stroke(
                strokeWidth.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(around * 0.24f, around * 0.76f), -lap.value * around),
            ),
        )
    }
}

private fun DrawScope.crystal(side: Float, angle: Float, color: Color, style: DrawStyle = Fill) = rotate(angle) {
    drawRoundRect(color, Offset(center.x - side / 2, center.y - side / 2), Size(side, side), CornerRadius(side * CORNER), style)
}

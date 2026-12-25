package com.mumble.app.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.mumble.app.ui.theme.LocalBrand
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private const val SIDE = 7
private const val MIDDLE = SIDE / 2
private const val FRAME_NANOS = 40_000_000L

/** Rest heights, in steps: a salt crystal that grew a little unevenly. */
private val REST = arrayOf(
    intArrayOf(0, 1, 0, 1, 1, 0, 0),
    intArrayOf(1, 1, 2, 3, 2, 1, 0),
    intArrayOf(0, 2, 4, 5, 3, 2, 1),
    intArrayOf(1, 3, 5, 7, 5, 2, 1),
    intArrayOf(1, 2, 3, 5, 4, 2, 0),
    intArrayOf(0, 1, 2, 2, 2, 1, 1),
    intArrayOf(0, 0, 1, 1, 0, 1, 0),
)

enum class LatticeMode { REST, VOICE, WORKING }

/**
 * Salt crystals in hairlines, seen from above the corner. They ripple outwards from the middle with
 * the voice, sweep while Mumble is thinking, and rise under a finger.
 *
 * The isometric line style takes after Hairline by Lucas Marques (MIT).
 */
@Composable
fun SaltLattice(mode: LatticeMode, levels: Flow<Float>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val brand = LocalBrand.current
    val still = remember { !ValueAnimator.areAnimatorsEnabled() }
    val renderer = remember { LatticeRenderer() }
    var now by remember { mutableLongStateOf(0L) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val touched = remember { Animatable(0f) }
    val grown = remember { Animatable(if (still) 1f else 0f) }
    val voice = remember { Animatable(0f) }
    val working = remember { Animatable(0f) }

    LaunchedEffect(Unit) { grown.animateTo(1f, tween(900, easing = SITE_EASE)) }
    LaunchedEffect(mode) {
        launch { voice.animateTo(if (mode == LatticeMode.VOICE) 1f else 0f, tween(400, easing = SITE_EASE)) }
        launch { working.animateTo(if (mode == LatticeMode.WORKING) 1f else 0f, tween(400, easing = SITE_EASE)) }
        if (mode == LatticeMode.REST || still) return@LaunchedEffect
        // Only runs while there is something to show, so an idle screen costs nothing.
        launch { levels.collect { renderer.heard(it, System.nanoTime()) } }
        while (true) withFrameNanos { now = System.nanoTime() }
    }

    Canvas(
        modifier
            .clearAndSetSemantics { }
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        touch = awaitFirstDown(requireUnconsumed = false).position
                        launch { touched.animateTo(1f, tween(250, easing = SITE_EASE)) }
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull()
                            change?.let { touch = it.position }
                        } while (change?.pressed == true)
                        launch { touched.animateTo(0f, tween(700, easing = SITE_EASE)) }
                    }
                }
            },
    ) {
        with(renderer) {
            draw(
                now = now,
                grown = grown.value,
                voice = voice.value,
                working = working.value,
                touch = touch,
                touched = touched.value,
                ink = colors.onSurface,
                ground = colors.surface,
                signal = brand.signal,
            )
        }
    }
}

val SITE_EASE = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/** Keeps its paths and buffers between frames, so drawing allocates next to nothing. */
private class LatticeRenderer {
    private val recent = FloatArray(64)
    private var written = 0
    private var lastAt = 0L
    private var smooth = 0f
    private var average = 0f
    private val lift = FloatArray(SIDE * SIDE)
    private val sides = Path()
    private val tops = Path()
    private val edges = Path()
    private val top = Path()

    fun heard(level: Float, at: Long) {
        // Quick to rise, slower to fall: syllables stay visible without flicker.
        smooth += (level - smooth) * if (level > smooth) 0.65f else 0.35f
        average += (level - average) * 0.04f
        // Mostly what changes, so steady talking still travels outwards as rings.
        recent[written % recent.size] = (0.3f * smooth * smooth + 2.2f * (smooth - average)).coerceIn(0f, 1f)
        written++
        lastAt = at
    }

    /** Loudness [ago] nanoseconds before now, between the samples that surround it. */
    private fun loudness(now: Long, ago: Long): Float {
        if (written == 0) return 0f
        // One sample behind the newest, so there is always a next one to move towards.
        val back = (FRAME_NANOS + ago - (now - lastAt)).coerceAtLeast(0L) / FRAME_NANOS.toFloat()
        val whole = back.toInt()
        val part = back - whole
        fun sample(i: Int) = if (i < written && i < recent.size) recent[(written - 1 - i) % recent.size] else 0f
        return sample(whole) * (1 - part) + sample(whole + 1) * part
    }

    fun DrawScope.draw(
        now: Long, grown: Float, voice: Float, working: Float, touch: Offset?, touched: Float,
        ink: Color, ground: Color, signal: Color,
    ) {
        // Fit: the plan is SIDE*2 half-widths across, half that deep, plus room for the tallest
        // pillar at rest. Loud speech may rise past the top edge.
        val half = minOf(size.width / (SIDE * 2f), size.height / (SIDE + 2.8f))
        val quarter = half / 2
        val step = half * 0.44f
        val gap = 0.86f
        val originX = size.width / 2
        val originY = size.height - quarter * SIDE * 2 - half * 0.2f
        val seconds = (now / 1_000_000L % 3_600_000L) / 1000f

        for (row in 0 until SIDE) for (column in 0 until SIDE) {
            val away = hypot((row - MIDDLE).toFloat(), (column - MIDDLE).toFloat())
            val rest = REST[row][column] * step
            val entered = ((grown * 1.6f) - away * 0.14f).coerceIn(0f, 1f)
            var height = rest * entered * (1f - 0.62f * voice - 0.5f * working)
            if (voice > 0f) {
                val level = loudness(now, (away * 2.6f * FRAME_NANOS).toLong())
                height += voice * level * half * 3.4f * (1f - away * 0.1f)
            }
            if (working > 0f) {
                val wave = sin(seconds * 4.2f - (row + column) * 0.62f)
                height += working * max(0f, wave) * half * 1.5f
            }
            if (touch != null && touched > 0f) {
                val x = originX + (column - row) * half
                val y = originY + (column + row + 1) * quarter - rest
                val near = hypot(touch.x - x, (touch.y - y) * 1.6f) / (half * 2.1f)
                height += touched * exp(-near * near) * half * 2.4f
            }
            lift[row * SIDE + column] = height
        }

        val hairline = Stroke(1.dp.toPx(), join = StrokeJoin.Round)
        val left = lerp(ground, ink, 0.025f)
        val right = lerp(ground, ink, 0.055f)
        val roof = lerp(ground, ink, 0.1f)
        // Back to front. Pillars on one diagonal never overlap, so each diagonal is a single batch.
        for (diagonal in 0..(SIDE - 1) * 2) {
            sides.rewind(); tops.rewind(); edges.rewind()
            val firstRow = max(0, diagonal - SIDE + 1)
            val lastRow = minOf(diagonal, SIDE - 1)
            for (row in firstRow..lastRow) {
                val column = diagonal - row
                val x = originX + (column - row) * half
                val base = originY + (diagonal + 1) * quarter
                val y = base - lift[row * SIDE + column]
                val w = half * gap
                val h = quarter * gap
                sides.moveTo(x, y + h); sides.lineTo(x + w, y); sides.lineTo(x + w, base); sides.lineTo(x, base + h); sides.close()
                edges.moveTo(x - w, y); edges.lineTo(x, y + h); edges.lineTo(x, base + h); edges.lineTo(x - w, base); edges.close()
                tops.diamond(x, y, w, h)
            }
            drawPath(edges, left)
            drawPath(sides, right)
            drawPath(tops, roof)
            drawPath(edges, ink.copy(alpha = 0.13f), style = hairline)
            drawPath(sides, ink.copy(alpha = 0.13f), style = hairline)
            drawPath(tops, ink.copy(alpha = 0.42f), style = hairline)
            // The taller it stands, the more it turns signal blue.
            for (row in firstRow..lastRow) {
                val column = diagonal - row
                val height = lift[row * SIDE + column] / half
                val heat = ((height - 1.1f) / 2.1f).coerceIn(0f, 1f)
                if (heat <= 0.02f) continue
                top.rewind()
                top.diamond(
                    originX + (column - row) * half,
                    originY + (diagonal + 1) * quarter - lift[row * SIDE + column],
                    half * gap, quarter * gap,
                )
                drawPath(top, signal.copy(alpha = 0.55f * heat))
                drawPath(top, signal.copy(alpha = heat), style = hairline)
            }
        }
    }

    private fun Path.diamond(x: Float, y: Float, w: Float, h: Float) {
        moveTo(x, y - h); lineTo(x + w, y); lineTo(x, y + h); lineTo(x - w, y); close()
    }
}

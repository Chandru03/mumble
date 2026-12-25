package com.mumble.app.ui.components

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString

/**
 * Text that is still arriving. Every word is on screen the moment it's known and fades in quickly;
 * nothing is held back to look smooth. Words that get corrected change with a soft shimmer.
 *
 * Fades cover whole words, never single letters, because styling letters separately breaks up the
 * ones a font draws together.
 *
 * @param settledUntil text after this position is shown lighter, as not yet certain.
 * @param from where to start showing [text], for live captions that only need the last few lines.
 */
@Composable
fun StreamingText(
    text: String,
    streaming: Boolean,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    settledUntil: Int = text.length,
    unsettledColor: Color = color,
    from: Int = 0,
) {
    val fader = remember { WordFader() }
    val fades = remember(text) { if (streaming) fader.update(text, System.nanoTime()) else emptyList() }
    var now by remember { mutableLongStateOf(System.nanoTime()) }
    LaunchedEffect(text) {
        while (fades.any { it.progress(now) < 1f }) withFrameNanos { now = System.nanoTime() }
    }

    val fading = fades.filter { it.end > from && it.progress(now) < 1f }
    if (!streaming && fading.isEmpty()) {
        SelectionContainer(modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(text, style = style, color = color)
        }
        return
    }
    val shown = buildAnnotatedString {
        append(text, from, text.length)
        val split = settledUntil.coerceIn(from, text.length)
        if (split < text.length) addStyle(SpanStyle(unsettledColor), split - from, text.length - from)
        fading.forEach { word ->
            val base = if (word.start >= split) unsettledColor else color
            addStyle(
                SpanStyle(base.copy(alpha = base.alpha * word.alpha(now))),
                (word.start - from).coerceAtLeast(0), word.end - from,
            )
        }
    }
    Text(shown, modifier, style = style, color = color)
}

/** Works out which words are new or changed between two versions of a text. */
internal class WordFader {
    class Fade(val start: Int, val end: Int, private val bornAt: Long, private val startAlpha: Float) {
        fun progress(now: Long) = ((now - bornAt) / FADE_NANOS).coerceIn(0f, 1f)
        fun alpha(now: Long) = startAlpha + (1f - startAlpha) * progress(now)
        fun moved(by: Int, newEnd: Int = end + by) = Fade(start + by, newEnd, bornAt, startAlpha)
    }

    private var text = ""
    private var fades = emptyList<Fade>()

    fun update(new: String, now: Long): List<Fade> {
        val old = text
        text = new
        val prefix = old.commonPrefixWith(new).length
        val suffix = old.substring(prefix).commonSuffixWith(new.substring(prefix)).length
        val changedEnd = new.length - suffix
        val appended = prefix == old.length
        val shift = new.length - old.length

        // Long rewrites change everything at once; fading only the end of them is plenty.
        val region = wordsIn(new, maxOf(prefix, changedEnd - MAX_REGION), changedEnd)
        val regionStart = region.firstOrNull()?.first ?: prefix
        val kept = fades.filter { it.progress(now) < 1f }.mapNotNull {
            when {
                it.end <= minOf(prefix, regionStart) -> it
                it.start >= old.length - suffix -> it.moved(shift)
                else -> null
            }
        }
        val words = region.mapIndexed { i, (start, end) ->
            // A word that merely got longer ("thin", "thinking") keeps the fade it already had.
            val growing = if (start < prefix) fades.firstOrNull { it.start == start } else null
            when {
                growing != null -> growing.moved(0, end)
                start < prefix -> null
                else -> Fade(start, end, now + i.coerceAtMost(8) * STAGGER_NANOS, if (appended) 0f else 0.45f)
            }
        }
        fades = kept + words.filterNotNull()
        return fades
    }

    /** Every word touching the range, whole. */
    private fun wordsIn(text: String, from: Int, until: Int): List<Pair<Int, Int>> {
        if (from >= until) return emptyList()
        fun joins(i: Int) = !text[i].isWhitespace()
        var i = from
        while (i > 0 && joins(i) && joins(i - 1)) i--
        val words = mutableListOf<Pair<Int, Int>>()
        while (i < until) {
            val start = i++
            if (text[start].isWhitespace()) continue
            if (joins(start)) while (i < text.length && joins(i)) i++
            words += start to i
        }
        return words
    }

    private companion object {
        const val FADE_NANOS = 180_000_000f
        const val STAGGER_NANOS = 18_000_000L
        const val MAX_REGION = 400
    }
}

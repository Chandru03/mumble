package com.mumble.app.dictation

import android.util.Log
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import com.mumble.app.text.LiveMerge
import com.mumble.app.text.TextChunker
import com.mumble.app.text.TextStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/**
 * Tidies a dictation while it's still being spoken, so "Thursday, no, Friday" turns into "Friday" on
 * screen, and little or nothing is left to do when the recording ends.
 *
 * Sentences that are certainly over are written once, for good. In a pause, the rest is written too,
 * but only as a draft: the next words may change it, and then it's written again together with them.
 */
class LiveWriter(
    private val language: (String) -> Language,
    private val style: () -> OutputStyle,
    private val rewrite: suspend (String, OutputStyle, Language) -> String,
) {
    /** @param length how much of the transcript this covers. */
    private class Piece(val length: Int, val clean: String)

    /** Clean text for the first [upTo] characters of the transcript. */
    data class View(val text: String = "", val upTo: Int = 0)

    private data class Transcript(
        val text: String = "",
        val talking: Boolean = false,
        val joints: Set<Int> = emptySet(),
        val ended: Boolean = false,
    )

    private sealed interface Work {
        class Finish(val length: Int) : Work
        data object Draft : Work
        class Restyle(val paragraph: String, val style: OutputStyle) : Work
        data object Leave : Work
    }

    private val transcript = MutableStateFlow(Transcript())
    private val pieces = mutableListOf<Piece>()
    private val restyled = mutableMapOf<Pair<OutputStyle, String>, String>()
    private var draft: Piece? = null
    private var draftedUpTo = 0

    private val _view = MutableStateFlow(View())
    val view: StateFlow<View> = _view.asStateFlow()

    /** How much of the start of the transcript [clean] covers. Final after [settle], like the rest. */
    var taken = 0
        private set

    /** What's finished, in paragraphs. */
    val clean: String get() = paragraphs().joinToString(PARAGRAPH)

    /** What goes between [clean] and the text that follows it. */
    val gap: String get() = if (paragraphs().lastOrNull()?.let(::isFull) == false) " " else PARAGRAPH

    /** The paragraphs from the start of [clean] that are already written in [style]. */
    fun restyled(style: OutputStyle): List<Pair<String, String>> =
        paragraphs().map { it to restyled[style to it] }.takeWhile { it.second != null }.map { it.first to it.second!! }

    /**
     * @param settled everything heard so far; it only ever grows at the end.
     * @param talking whether there are newer words that aren't certain yet.
     */
    fun onHeard(settled: String, talking: Boolean) {
        val before = transcript.value
        transcript.value = before.copy(
            text = settled,
            talking = talking,
            joints = if (settled.length > before.text.length) before.joints + settled.length else before.joints,
        )
    }

    /** [settled] with everything tidied so far in its tidy form. */
    fun show(settled: String): String = _view.value.let {
        if (it.upTo == 0) settled else LiveMerge.join(it.text, settled.drop(it.upTo).trim())
    }

    /** Lets the piece being written finish, and starts no more: the rest is quicker written in one go. */
    fun end() {
        transcript.value = transcript.value.copy(ended = true)
    }

    /** Call once [run] has returned. If nothing in [everything] came after the last draft, that one is final. */
    fun settle(everything: String) {
        val last = draft ?: return
        if (taken + last.length < everything.trimEnd().length) return
        pieces += last
        taken += last.length
        draft = null
    }

    suspend fun run() {
        try {
            while (true) {
                var work: Work? = null
                val now = transcript.first { heard -> next(heard).also { work = it } != null }
                when (val todo = work) {
                    is Work.Finish -> finish(now, todo.length)
                    is Work.Draft -> draft(now)
                    is Work.Restyle -> restyled[todo.style to todo.paragraph] = rewrite(todo.paragraph, todo.style, language(now.text))
                    else -> break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("LiveWriter", "Leaving the rest until the end", e)
        }
    }

    private fun next(heard: Transcript): Work? {
        if (heard.ended) return Work.Leave
        val rest = heard.text.substring(taken)
        val length = TextChunker.finishedLength(rest, heard.joints.mapTo(mutableSetOf()) { it - taken })
        if (length > 0) return Work.Finish(length)
        if (!heard.talking && rest.isNotBlank() && heard.text.length > draftedUpTo) return Work.Draft
        val wanted = style().takeIf { it in PIECE_BY_PIECE } ?: return null
        return paragraphs().firstOrNull { isFull(it) && wanted to it !in restyled }?.let { Work.Restyle(it, wanted) }
    }

    private suspend fun finish(now: Transcript, length: Int) {
        val clean = rewrite(now.text.substring(taken, taken + length).trim(), OutputStyle.CLEAN, language(now.text))
        check(clean.isNotBlank()) { "Nothing came back" }
        pieces += Piece(length, clean)
        taken += length
        draft = null
        // A draft on screen may reach further. Going back to the raw words after it would undo a fix.
        if (taken >= _view.value.upTo) _view.value = View(flat(), taken)
    }

    private suspend fun draft(now: Transcript) {
        delay(BREATH_MS)
        if (transcript.value.let { it.talking || it.text.length != now.text.length }) return
        draftedUpTo = now.text.length
        val rest = now.text.substring(taken)
        val clean = coroutineScope {
            val writing = async { rewrite(rest.trim(), OutputStyle.CLEAN, language(now.text)) }
            val outdated = async { transcript.first { it.text.length > now.text.length } }
            select {
                writing.onAwait { it }
                outdated.onAwait { null }
            }.also {
                writing.cancel()
                outdated.cancel()
            }
        }
        if (clean.isNullOrBlank()) return
        draft = Piece(rest.length, clean)
        _view.value = View(LiveMerge.join(flat(), clean.replace(SPACE, " ")), now.text.length)
    }

    /** On screen while talking, paragraphs would only make the lines jump. */
    private fun flat() = pieces.joinToString(" ") { it.clean }.replace(SPACE, " ")

    private fun paragraphs(): List<String> {
        val paragraphs = mutableListOf<String>()
        for (piece in pieces) {
            val last = paragraphs.lastOrNull()
            if (last == null || isFull(last)) paragraphs += piece.clean else paragraphs[paragraphs.lastIndex] = "$last ${piece.clean}"
        }
        return paragraphs
    }

    private fun isFull(paragraph: String) = TextStats.countWords(paragraph) >= PARAGRAPH_WORDS

    companion object {
        const val PARAGRAPH = "\n\n"
        private const val PARAGRAPH_WORDS = 70
        private const val BREATH_MS = 250L
        private val SPACE = Regex("\\s+")

        /** Styles that keep the length of the text. The others have to see all of it to sum it up. */
        private val PIECE_BY_PIECE = setOf(OutputStyle.FORMAL, OutputStyle.LONG)
    }
}

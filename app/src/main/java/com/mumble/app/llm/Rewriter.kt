package com.mumble.app.llm

import android.util.Log
import com.mumble.app.data.SettingsRepository
import com.mumble.app.data.VocabularyRepository
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import com.mumble.app.text.TextChunker
import com.mumble.app.text.VocabTerm
import com.mumble.app.text.VocabularyFixer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Turns transcripts into finished text and applies spoken edits. Emits the full text so far. */
class Rewriter(
    private val local: TextGenerator,
    private val cloud: GeminiClient,
    private val settings: SettingsRepository,
    private val vocabulary: VocabularyRepository,
) {
    /** [text] is a raw transcript for [OutputStyle.CLEAN] and already clean text for every other style. */
    fun rewrite(text: String, style: OutputStyle, language: Language): Flow<String> = flow {
        // Plain clean-up is what the local model is good at, so it never goes to the cloud.
        stream(text, separator = if (style == OutputStyle.KEY_POINTS) "\n" else "\n\n", allowCloud = style.isRewrite) { input, terms ->
            if (style.isRewrite) Prompts.restyle(input, style, language, terms) else Prompts.clean(input, language, terms)
        }
    }.flowOn(Dispatchers.Default).conflate()

    fun edit(text: String, command: String): Flow<String> = flow {
        stream(text, separator = "\n\n", allowCloud = true) { input, terms -> Prompts.edit(input, command, terms) }
    }.flowOn(Dispatchers.Default).conflate()

    private suspend fun FlowCollector<String>.stream(
        input: String,
        separator: String,
        allowCloud: Boolean,
        prompt: (String, List<VocabTerm>) -> LlmRequest,
    ) {
        val terms = vocabulary.terms()
        if (allowCloud && settings.current().cloudEnabled && settings.apiKey() != null && cloud.isOnline()) {
            try {
                val text = collect("", cloud.generate(prompt(input, terms.filter { it.appearsIn(input) })))
                if (text.isNotBlank()) {
                    emit(VocabularyFixer.apply(text.trimEnd(), terms))
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Rewriter", "Cloud rewrite failed, using the local model", e)
            }
        }
        var done = ""
        for (chunk in TextChunker.split(input)) {
            val prefix = if (done.isEmpty()) "" else done + separator
            done = collect(prefix, local.generate(prompt(chunk, terms))).trimEnd()
        }
        emit(VocabularyFixer.apply(done, terms))
    }

    /** Names go to the cloud only when they're part of the text being sent anyway. */
    private fun VocabTerm.appearsIn(text: String) = (soundsLike + term).any { text.contains(it, ignoreCase = true) }

    private suspend fun FlowCollector<String>.collect(
        prefix: String,
        pieces: Flow<String>,
    ): String {
        val output = StringBuilder()
        pieces.collect { piece ->
            output.append(piece)
            emit(prefix + Prompts.tidy(output.toString()))
        }
        return prefix + Prompts.tidy(output.toString())
    }
}

package com.mumble.app.llm

import kotlinx.coroutines.flow.Flow

data class LlmRequest(
    val system: String,
    val user: String,
    /** Earlier turns to imitate, as (user, model) pairs. Small models copy these better than rules. */
    val examples: List<Pair<String, String>> = emptyList(),
    /** Optional 16 kHz mono WAV, at most 30 seconds. */
    val audioWav: ByteArray? = null,
    val temperature: Double = 0.2,
    val topK: Int = 40,
    val maxOutputTokens: Int = 1536,
)

/** Anything that turns a prompt into a stream of text pieces: on-device Gemma, or Gemini. */
fun interface TextGenerator {
    fun generate(request: LlmRequest): Flow<String>
}

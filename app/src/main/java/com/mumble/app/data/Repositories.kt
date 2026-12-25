package com.mumble.app.data

import com.mumble.app.model.OutputStyle
import com.mumble.app.text.VocabTerm
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class SessionRepository(private val dao: SessionDao) {
    fun observe(id: Long): Flow<SessionEntity?> = dao.observe(id)
    suspend fun get(id: Long): SessionEntity? = dao.get(id)
    suspend fun variants(id: Long): Map<OutputStyle, String> = dao.variants(id).associate { it.style to it.text }

    fun search(query: String): Flow<List<SessionEntity>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return dao.all()
        val match = SearchQuery.toFtsMatch(trimmed)
        return if (match == null) dao.searchSubstring(trimmed) else dao.search(match)
    }

    suspend fun save(session: SessionEntity, variants: Map<OutputStyle, String>): Long =
        dao.insertWithVariants(session, variants)

    suspend fun saveStyle(id: Long, style: OutputStyle, text: String) = dao.saveStyle(id, style, text)
    suspend fun delete(id: Long) = dao.delete(id)

    fun totals(): Flow<Totals> = dao.totals()
    fun timeSavedMs(typingWpm: Int): Flow<Long> = dao.timeSavedMs(typingWpm)
    fun wordsSince(since: Long): Flow<List<DayPoint>> = dao.wordsSince(since)
}

object SearchQuery {
    private val SPACELESS = setOf(
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
    )

    /**
     * Builds a prefix match ("meet tues" finds "meeting on Tuesday"), or null when the query needs a
     * plain substring search. Quoting each word keeps FTS operators typed by the user harmless.
     */
    fun toFtsMatch(query: String): String? {
        if (query.codePoints().anyMatch { Character.UnicodeScript.of(it) in SPACELESS }) return null
        val words = query.split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return words.joinToString(" ") { "\"$it*\"" }
    }
}

class VocabularyRepository(private val dao: VocabDao) {
    val entries: Flow<List<VocabEntity>> = dao.all()

    suspend fun terms(): List<VocabTerm> = entries.map { list -> list.map { it.toTerm() } }.first()
    suspend fun save(entry: VocabEntity) = dao.upsert(entry)
    suspend fun delete(entry: VocabEntity) = dao.delete(entry)

    private fun VocabEntity.toTerm() =
        VocabTerm(term, soundsLike.split(',').map { it.trim() }.filter { it.isNotEmpty() })
}

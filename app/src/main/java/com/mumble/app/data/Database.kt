package com.mumble.app.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "sessions", indices = [Index("createdAt")])
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val rawText: String,
    /** Text in [style], the one last shown. Other styles live in [VariantEntity]. */
    val cleanText: String,
    val style: OutputStyle,
    val language: Language,
    val durationMs: Long,
    val spokenWords: Int,
    val wpm: Int,
    val fillerCount: Int,
    val vocabFixes: Int,
)

/** Every style generated for a session, so switching back to one is instant. */
@Entity(
    tableName = "variants",
    primaryKeys = ["sessionId", "style"],
    foreignKeys = [
        ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class VariantEntity(val sessionId: Long, val style: OutputStyle, val text: String)

@Fts4(contentEntity = SessionEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "sessions_fts")
data class SessionFts(val rawText: String, val cleanText: String)

@Entity(tableName = "vocabulary", indices = [Index("term", unique = true)])
data class VocabEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val term: String,
    /** Comma-separated mishearings. */
    val soundsLike: String = "",
)

data class Totals(
    val sessions: Int,
    val words: Int,
    val speakingMs: Long,
    val fillers: Int,
    val vocabFixes: Int,
)

data class DayPoint(val createdAt: Long, val spokenWords: Int)

@Dao
interface SessionDao {
    @Insert suspend fun insert(session: SessionEntity): Long
    @Upsert suspend fun upsertVariant(variant: VariantEntity)
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun delete(id: Long)

    @Query("SELECT * FROM sessions WHERE id = :id") fun observe(id: Long): Flow<SessionEntity?>
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun get(id: Long): SessionEntity?
    @Query("SELECT * FROM variants WHERE sessionId = :id") suspend fun variants(id: Long): List<VariantEntity>

    @Query("UPDATE sessions SET cleanText = :text, style = :style WHERE id = :id")
    suspend fun updateText(id: Long, text: String, style: OutputStyle): Int

    @Query("SELECT * FROM sessions ORDER BY createdAt DESC") fun all(): Flow<List<SessionEntity>>

    @Query(
        "SELECT sessions.* FROM sessions JOIN sessions_fts ON sessions.id = sessions_fts.docid " +
            "WHERE sessions_fts MATCH :match ORDER BY sessions.createdAt DESC",
    )
    fun search(match: String): Flow<List<SessionEntity>>

    /** For scripts without spaces, where the full-text index can't find words mid-sentence. */
    @Query(
        "SELECT * FROM sessions WHERE instr(rawText, :text) > 0 OR instr(cleanText, :text) > 0 " +
            "ORDER BY createdAt DESC",
    )
    fun searchSubstring(text: String): Flow<List<SessionEntity>>

    @Query(
        "SELECT COUNT(*) AS sessions, IFNULL(SUM(spokenWords), 0) AS words, IFNULL(SUM(durationMs), 0) AS speakingMs, " +
            "IFNULL(SUM(fillerCount), 0) AS fillers, IFNULL(SUM(vocabFixes), 0) AS vocabFixes FROM sessions",
    )
    fun totals(): Flow<Totals>

    /** Sums per session, so one slow recording can't cancel out time saved by the others. */
    @Query("SELECT IFNULL(SUM(MAX(0, spokenWords * 60000 / :typingWpm - durationMs)), 0) FROM sessions")
    fun timeSavedMs(typingWpm: Int): Flow<Long>

    @Query("SELECT createdAt, spokenWords FROM sessions WHERE createdAt >= :since")
    fun wordsSince(since: Long): Flow<List<DayPoint>>

    @Transaction
    suspend fun saveStyle(id: Long, style: OutputStyle, text: String) {
        // The session may have been deleted from History while this was being written.
        if (updateText(id, text, style) > 0) upsertVariant(VariantEntity(id, style, text))
    }

    @Transaction
    suspend fun insertWithVariants(session: SessionEntity, variants: Map<OutputStyle, String>): Long {
        val id = insert(session)
        variants.forEach { (style, text) -> upsertVariant(VariantEntity(id, style, text)) }
        return id
    }
}

@Dao
interface VocabDao {
    @Query("SELECT * FROM vocabulary ORDER BY term COLLATE NOCASE") fun all(): Flow<List<VocabEntity>>
    @Upsert suspend fun upsert(entry: VocabEntity)
    @Delete suspend fun delete(entry: VocabEntity)
}

@Database(
    entities = [SessionEntity::class, VariantEntity::class, SessionFts::class, VocabEntity::class],
    version = 2,
)
abstract class MumbleDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun vocabulary(): VocabDao

    companion object {
        fun create(context: Context): MumbleDatabase =
            Room.databaseBuilder(context, MumbleDatabase::class.java, "mumble.db").addMigrations(TWO_LANGUAGES).build()

        /** Only these are offered now, and a language Room doesn't know would make History unreadable. */
        private val TWO_LANGUAGES = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE sessions SET language = 'AUTO' WHERE language NOT IN ('ENGLISH', 'LITHUANIAN')")
            }
        }
    }
}

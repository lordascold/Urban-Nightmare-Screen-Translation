package com.kimght.limbusscreentranslator.seamless

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/** Every English string of the game, full-text indexed on its normalized words. */
@Fts4(notIndexed = ["path"])
@Entity(tableName = "en_string")
data class EnStringEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int = 0,
    val path: String,
    val normalized: String,
)

/** The same strings from an installed translation pack, by path. */
@Entity(tableName = "tr_string", primaryKeys = ["localizationId", "path"])
data class TrStringEntity(
    val localizationId: String,
    val path: String,
    val text: String,
)

@Dao
interface SeamlessDao {
    @Insert
    suspend fun insertEn(rows: List<EnStringEntity>)

    @Query("DELETE FROM en_string")
    suspend fun clearEn()

    @Query("SELECT COUNT(*) FROM en_string")
    suspend fun enCount(): Int

    @Query("SELECT rowid, path, normalized FROM en_string WHERE normalized MATCH :query LIMIT :limit")
    suspend fun searchEn(query: String, limit: Int): List<EnStringEntity>

    @Query("SELECT rowid, path, normalized FROM en_string WHERE rowid BETWEEN :from AND :to")
    suspend fun enRows(from: Int, to: Int): List<EnStringEntity>

    @Query(
        "SELECT rowid, path, normalized FROM en_string WHERE path LIKE 'ScenarioModelCodes%' " +
            "OR ((path LIKE 'StoryData/%' OR path LIKE 'RPGSystem/%') AND (path LIKE '%/teller' OR " +
            "path LIKE '%/title' OR path LIKE '%/place' OR path LIKE '%/speaker')) " +
            "OR path GLOB 'StoryTheaterDanteNote[|_]*'",
    )
    suspend fun enLabels(): List<EnStringEntity>

    /** Short strings of the Identity / E.G.O screens (names, titles, buttons, tabs). */
    @Query(
        "SELECT rowid, path, normalized FROM en_string WHERE length(normalized) <= 48 AND (" +
            "path LIKE 'Personalities|%/title' OR path LIKE 'Egos|%/name' OR path LIKE 'Skills%/name' OR " +
            "path LIKE 'Passive%/name' OR path LIKE 'Bufs|%/name' OR path LIKE 'BattleKeywords|%/name' OR " +
            "path LIKE '%/abName' OR path LIKE 'MainUIText|%' OR path LIKE 'BattleUIText|%' OR " +
            "path LIKE 'ResistText|%' OR path LIKE 'PanicInfo|%')",
    )
    suspend fun enInfoLabels(): List<EnStringEntity>

    /** Skills and passives of one Identity or E.G.O ([owner]: its id, e.g. "10116"). */
    @Query(
        "SELECT rowid, path, normalized FROM en_string WHERE (path LIKE 'Skills%' OR path LIKE 'Passive%') " +
            "AND path LIKE '%|dataList/' || :owner || '%'",
    )
    suspend fun enOwned(owner: String): List<EnStringEntity>

    @Query(
        "SELECT * FROM tr_string WHERE localizationId = :localizationId AND path LIKE '%/name' AND " +
            "(path LIKE '%BattleKeywords%' OR path LIKE '%Bufs%' OR path LIKE '%SkillTag%')",
    )
    suspend fun trInfoKeywords(localizationId: String): List<TrStringEntity>

    @Query("SELECT * FROM tr_string WHERE localizationId = :localizationId AND path LIKE :pattern LIMIT 4")
    suspend fun trLike(localizationId: String, pattern: String): List<TrStringEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTr(rows: List<TrStringEntity>)

    @Query("DELETE FROM tr_string WHERE localizationId = :localizationId")
    suspend fun clearTr(localizationId: String)

    @Query("SELECT COUNT(*) FROM tr_string WHERE localizationId = :localizationId")
    suspend fun trCount(localizationId: String): Int

    @Query("SELECT * FROM tr_string WHERE localizationId = :localizationId AND path LIKE 'BattleKeywords%' AND path LIKE '%/name'")
    suspend fun trKeywords(localizationId: String): List<TrStringEntity>

    @Query("SELECT * FROM tr_string WHERE localizationId = :localizationId AND path IN (:paths)")
    suspend fun trFor(localizationId: String, paths: List<String>): List<TrStringEntity>
}

@Database(entities = [EnStringEntity::class, TrStringEntity::class], version = 1, exportSchema = false)
abstract class SeamlessDatabase : RoomDatabase() {
    abstract fun dao(): SeamlessDao

    companion object {
        const val NAME = "seamless.db"
    }
}

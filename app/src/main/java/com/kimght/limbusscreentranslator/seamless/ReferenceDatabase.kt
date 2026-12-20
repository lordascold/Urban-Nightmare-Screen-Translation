package com.kimght.limbusscreentranslator.seamless

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/**
 * English reference script, full-text indexed on its normalized words. Kept in its own database
 * so it can be rebuilt from the bundled asset at any time without touching user data.
 */
@Fts4(notIndexed = ["scenarioCode", "lineIndex"])
@Entity(tableName = "reference_line")
data class ReferenceLineEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int = 0,
    val scenarioCode: String,
    val lineIndex: Int,
    val normalized: String,
)

@Dao
interface ReferenceDao {
    @Insert
    suspend fun insert(lines: List<ReferenceLineEntity>)

    @Query("DELETE FROM reference_line")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM reference_line")
    suspend fun count(): Int

    @Query("SELECT rowid, scenarioCode, lineIndex, normalized FROM reference_line WHERE normalized MATCH :query LIMIT :limit")
    suspend fun search(query: String, limit: Int): List<ReferenceLineEntity>

    @Query("SELECT rowid, scenarioCode, lineIndex, normalized FROM reference_line WHERE scenarioCode = :scenarioCode")
    suspend fun scenario(scenarioCode: String): List<ReferenceLineEntity>
}

@Database(entities = [ReferenceLineEntity::class], version = 1, exportSchema = false)
abstract class ReferenceDatabase : RoomDatabase() {
    abstract fun referenceDao(): ReferenceDao

    companion object {
        const val NAME = "reference_en.db"
    }
}

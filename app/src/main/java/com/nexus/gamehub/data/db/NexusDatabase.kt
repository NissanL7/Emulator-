package com.nexus.gamehub.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val platformId: String,
    val filePath: String,
    val fileName: String,
    val fileSize: Long,
    val crc32: Long?,
    val coreStatus: String,
    val coverPath: String?,
    val isFavorite: Boolean = false,
    val notes: String = "",
    val playtimeMs: Long = 0,
    val launchCount: Int = 0,
    val lastPlayedMs: Long? = null,
    val addedAtMs: Long,
    val touchLayout: String? = null,
    val cyclesOverride: Int? = null,
)

@Entity(tableName = "save_states")
data class SaveStateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gameId: Long,
    val slot: Int,
    val createdAtMs: Long,
    val screenshotPath: String?,
    val filePath: String,
    val stateSize: Long,
)

@Dao
interface GameDao {

    @Query("SELECT * FROM games ORDER BY addedAtMs DESC")
    fun observeAll(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games WHERE id = :id")
    fun observeById(id: Long): Flow<GameEntity?>

    @Query("SELECT * FROM games WHERE id = :id")
    suspend fun getById(id: Long): GameEntity?

    @Query("SELECT * FROM games WHERE isFavorite = 1 ORDER BY lastPlayedMs DESC")
    fun observeFavorites(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games WHERE lastPlayedMs IS NOT NULL ORDER BY lastPlayedMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<GameEntity>>

    @Query("SELECT COUNT(*) FROM games WHERE fileName = :fileName AND fileSize = :size")
    suspend fun countDuplicates(fileName: String, size: Long): Int

    @Query("SELECT * FROM games WHERE fileName = :fileName AND fileSize = :size")
    suspend fun findDuplicates(fileName: String, size: Long): List<GameEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(game: GameEntity): Long

    @Update
    suspend fun update(game: GameEntity)

    @Delete
    suspend fun delete(game: GameEntity)

    @Query("UPDATE games SET playtimeMs = playtimeMs + :deltaMs, lastPlayedMs = :nowMs, launchCount = launchCount + 1 WHERE id = :id")
    suspend fun recordSession(id: Long, deltaMs: Long, nowMs: Long)

    @Query("UPDATE games SET isFavorite = :fav WHERE id = :id")
    suspend fun setFavorite(id: Long, fav: Boolean)

    @Query("UPDATE games SET notes = :notes WHERE id = :id")
    suspend fun setNotes(id: Long, notes: String)

    @Query("UPDATE games SET coverPath = :path WHERE id = :id")
    suspend fun setCover(id: Long, path: String?)

    @Query("UPDATE games SET touchLayout = :layout WHERE id = :id")
    suspend fun setTouchLayout(id: Long, layout: String?)

    @Query("UPDATE games SET cyclesOverride = :cycles WHERE id = :id")
    suspend fun setCyclesOverride(id: Long, cycles: Int?)

    @Query("DELETE FROM games")
    suspend fun clear()

    @Query("SELECT * FROM games")
    suspend fun all(): List<GameEntity>
}

@Dao
interface SaveStateDao {

    @Query("SELECT * FROM save_states WHERE gameId = :gameId ORDER BY slot ASC")
    fun observeForGame(gameId: Long): Flow<List<SaveStateEntity>>

    @Query("SELECT * FROM save_states WHERE gameId = :gameId AND slot = :slot")
    suspend fun get(gameId: Long, slot: Int): SaveStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: SaveStateEntity): Long

    @Delete
    suspend fun delete(state: SaveStateEntity)

    @Query("DELETE FROM save_states WHERE gameId = :gameId AND slot = :slot")
    suspend fun deleteSlot(gameId: Long, slot: Int)

    @Query("SELECT * FROM save_states")
    suspend fun all(): List<SaveStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(states: List<SaveStateEntity>)

    @Query("DELETE FROM save_states")
    suspend fun clear()
}

@Database(
    entities = [GameEntity::class, SaveStateEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class NexusDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
    abstract fun saveStateDao(): SaveStateDao

    companion object {
        fun create(context: Context): NexusDatabase =
            Room.databaseBuilder(context, NexusDatabase::class.java, "nexus_hub.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}

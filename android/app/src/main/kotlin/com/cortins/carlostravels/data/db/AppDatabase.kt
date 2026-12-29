package com.cortins.carlostravels.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The log: every change, local or remote. [outbox] marks local ones not uploaded yet. */
@Entity(tableName = "events", indices = [Index("outbox"), Index("hlc")])
data class EventRow(
    @PrimaryKey val id: String,
    val entity: String,
    val entityId: String,
    val tripId: String,
    val op: String,
    val hlc: String,
    val data: String,
    val outbox: Boolean,
)

/** Materialised entities: the newest event of each one, tombstones included. */
@Entity(tableName = "entities", primaryKeys = ["entity", "entityId"], indices = [Index("tripId")])
data class EntityRow(
    val entity: String,
    val entityId: String,
    val tripId: String,
    val hlc: String,
    val deleted: Boolean,
    val data: String,
)

@Entity(tableName = "meta")
data class MetaRow(@PrimaryKey val key: String, val value: String)

/**
 * Lists that can pass 2 MB are read in a transaction: SQLite hands them over in pieces, and a
 * write between two of them would lose rows or stop the reading.
 */
@Dao
interface AppDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: EventRow): Long

    @Transaction
    @Query("SELECT * FROM events WHERE outbox = 1 ORDER BY hlc")
    suspend fun outbox(): List<EventRow>

    @Query("UPDATE events SET outbox = 0 WHERE id IN (:ids)")
    suspend fun markSent(ids: List<String>)

    @Query("UPDATE events SET outbox = 1 WHERE tripId IN (:tripIds)")
    suspend fun requeue(tripIds: List<String>)

    @Query("SELECT DISTINCT tripId FROM events")
    suspend fun tripIds(): List<String>

    @Query("SELECT COUNT(*) FROM events WHERE tripId = :tripId")
    suspend fun eventsOfTrip(tripId: String): Int

    @Query("DELETE FROM events WHERE tripId IN (:tripIds)")
    suspend fun eraseEvents(tripIds: List<String>)

    @Query("DELETE FROM entities WHERE tripId IN (:tripIds)")
    suspend fun eraseEntities(tripIds: List<String>)

    @Query("DELETE FROM meta WHERE `key` LIKE :prefix || '%'")
    suspend fun eraseMeta(prefix: String)

    /** Every change ever written, tombstones and overwritten values included, a page at a time. */
    @Query("SELECT data FROM events ORDER BY id LIMIT :limit OFFSET :offset")
    suspend fun eventData(limit: Int, offset: Int): List<String>

    @Query("SELECT MAX(hlc) FROM events")
    suspend fun maxHlc(): String?

    @Query("SELECT COUNT(*) FROM events")
    fun changes(): Flow<Int>

    @Query("SELECT * FROM entities WHERE entity = :entity AND entityId = :entityId")
    suspend fun entity(entity: String, entityId: String): EntityRow?

    @Upsert
    suspend fun upsertEntity(row: EntityRow)

    @Transaction
    @Query("SELECT * FROM entities WHERE entity = :entity AND deleted = 0")
    fun observeByType(entity: String): Flow<List<EntityRow>>

    @Transaction
    @Query("SELECT * FROM entities WHERE tripId = :tripId AND deleted = 0")
    fun observeTrip(tripId: String): Flow<List<EntityRow>>

    @Transaction
    @Query("SELECT * FROM entities WHERE tripId = :tripId AND deleted = 0")
    suspend fun tripRows(tripId: String): List<EntityRow>

    @Transaction
    @Query("SELECT * FROM entities WHERE entity = :entity AND deleted = 0")
    suspend fun byType(entity: String): List<EntityRow>

    @Query("SELECT value FROM meta WHERE `key` = :key")
    suspend fun meta(key: String): String?

    @Upsert
    suspend fun setMeta(row: MetaRow)
}

@Database(entities = [EventRow::class, EntityRow::class, MetaRow::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): AppDao
}

package ru.tulsu.corpguide.storage

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "directory", primaryKeys = ["scope", "id"], indices = [
    Index("scope", "kind", "category", "sortTitle"), Index("scope", "department"), Index("scope", "parent")
])
data class StoredObject(
    val scope: String, val id: String, val kind: String, val category: String,
    val department: String, val parent: String, val sortTitle: String, val searchText: String,
    val offlineUntil: Long, val payload: String,
)

@Entity(tableName = "sync_state", primaryKeys = ["scope"])
data class StoredSync(
    val scope: String,
    val version: Long = 0,
    val lastSuccess: Long = 0,
    val lastAttempt: Long = 0,
    val result: String = "",
    val notice: Long = 0,
    val seenNotice: Long = 0,
)

@Entity(tableName = "favorites", primaryKeys = ["scope", "objectId"])
data class Favorite(val scope: String, val objectId: String, val addedAt: Long)

@Entity(tableName = "history", primaryKeys = ["scope", "objectId"])
data class HistoryEntry(val scope: String, val objectId: String, val openedAt: Long)

@Entity(tableName = "drafts", primaryKeys = ["scope", "objectId"])
data class StoredDraft(
    val scope: String, val objectId: String, val version: Long, val text: String,
    val operationKey: String, val status: String,
)

@Dao
interface DirectoryDao {
    @Query("SELECT * FROM directory WHERE scope=:scope AND id=:id AND offlineUntil>:now")
    suspend fun find(scope: String, id: String, now: Long): StoredObject?

    @RawQuery
    suspend fun search(query: SupportSQLiteQuery): List<StoredObject>

    @Query("SELECT MIN(offlineUntil) FROM directory WHERE scope=:scope")
    suspend fun earliestExpiry(scope: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(items: List<StoredObject>)

    @Query("DELETE FROM directory WHERE scope=:scope AND id=:id")
    suspend fun remove(scope: String, id: String)

    @Query("DELETE FROM directory WHERE scope=:scope")
    suspend fun clear(scope: String)

    @Query("SELECT * FROM sync_state WHERE scope=:scope")
    suspend fun state(scope: String): StoredSync?

    @Query("SELECT * FROM sync_state WHERE scope=:scope")
    fun observeState(scope: String): Flow<StoredSync?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setState(value: StoredSync)

    @Query("UPDATE sync_state SET seenNotice=notice WHERE scope=:scope")
    suspend fun dismissNotice(scope: String)
}

@Dao
interface UserDataDao {
    @Query("SELECT EXISTS (SELECT 1 FROM favorites WHERE scope=:scope AND objectId=:id)")
    suspend fun hasFavorite(scope: String, id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFavorite(value: Favorite)

    @Query("DELETE FROM favorites WHERE scope=:scope AND objectId=:id")
    suspend fun removeFavorite(scope: String, id: String)

    @Query("SELECT objectId FROM favorites WHERE scope=:scope ORDER BY addedAt DESC, objectId")
    suspend fun favorites(scope: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addHistory(value: HistoryEntry)

    @Query("SELECT objectId FROM history WHERE scope=:scope ORDER BY openedAt DESC, objectId LIMIT 50")
    suspend fun history(scope: String): List<String>

    @Query("SELECT * FROM drafts WHERE scope=:scope AND objectId=:id")
    suspend fun draft(scope: String, id: String): StoredDraft?

    @Query("SELECT * FROM drafts WHERE scope=:scope ORDER BY objectId")
    suspend fun drafts(scope: String): List<StoredDraft>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDraft(value: StoredDraft)

    @Query("DELETE FROM drafts WHERE scope=:scope AND objectId=:id")
    suspend fun removeDraft(scope: String, id: String)
}

@Database(
    entities = [StoredObject::class, StoredSync::class, Favorite::class, HistoryEntry::class, StoredDraft::class],
    version = 1,
)
abstract class LocalDatabase : RoomDatabase() {
    abstract fun directory(): DirectoryDao
    abstract fun people(): UserDataDao
}

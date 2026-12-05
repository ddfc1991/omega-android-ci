package com.omegabot.feed

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * [omegabot 1.0.10] 动态 (feed) storage: its own Room file `omega_feed.db`, separate
 * from the chat database (no existing table or key is touched).
 */
@Entity(tableName = "feed_source")
data class FeedSourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Fallback URLs, one per line, tried in order. */
    val urls: String,
    val enabled: Boolean,
    val builtin: Boolean,
    /** Default tags (comma separated) for items the keyword tagger cannot place. */
    val tags: String,
    val lastFetch: Long = 0L,
    val lastError: String? = null,
    val lastOkUrl: String? = null,
    val lastCount: Int = 0,
)

@Entity(tableName = "feed_item", indices = [Index("published"), Index("sourceId")])
data class FeedItemEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val sourceName: String,
    val title: String,
    val link: String,
    /** Plain-text description (≤ 400 chars). */
    val summary: String,
    /** Plain-text body for the reader (≤ 4000 chars). */
    val content: String,
    val aiSummary: String? = null,
    val image: String? = null,
    val published: Long,
    val fetched: Long,
    val tags: String,
    val titleKey: String,
    val opened: Boolean = false,
    val liked: Boolean = false,
    val hidden: Boolean = false,
    val shared: Boolean = false,
    val dwellMs: Long = 0L,
)

@Entity(tableName = "feed_interest")
data class FeedInterestEntity(
    /** "t:AI" tag · "s:ithome" source · "c:AI" prior from chats / memory. */
    @PrimaryKey val id: String,
    val weight: Double,
    val updated: Long,
)

@Dao
interface FeedDao {
    @Query("SELECT * FROM feed_source ORDER BY builtin DESC, name")
    suspend fun sources(): List<FeedSourceEntity>

    @Query("SELECT * FROM feed_source ORDER BY builtin DESC, name")
    fun observeSources(): Flow<List<FeedSourceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSource(s: FeedSourceEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSourcesIgnore(list: List<FeedSourceEntity>)

    @Query("DELETE FROM feed_source WHERE id = :id")
    suspend fun deleteSource(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItems(list: List<FeedItemEntity>): List<Long>

    @Query("SELECT * FROM feed_item WHERE hidden = 0 AND published > :since ORDER BY published DESC LIMIT :limit")
    suspend fun recent(since: Long, limit: Int): List<FeedItemEntity>

    @Query("SELECT * FROM feed_item WHERE id = :id")
    suspend fun item(id: String): FeedItemEntity?

    @Update
    suspend fun updateItem(i: FeedItemEntity)

    @Query("UPDATE feed_item SET aiSummary = :s WHERE id = :id")
    suspend fun setSummary(id: String, s: String)

    @Query("DELETE FROM feed_item WHERE published < :before AND liked = 0")
    suspend fun prune(before: Long)

    @Query("DELETE FROM feed_item WHERE sourceId = :sourceId AND liked = 0")
    suspend fun deleteItemsOf(sourceId: String)

    @Query("SELECT COUNT(*) FROM feed_item")
    suspend fun count(): Int

    @Query("SELECT * FROM feed_interest")
    suspend fun interests(): List<FeedInterestEntity>

    @Query("SELECT * FROM feed_interest")
    fun observeInterests(): Flow<List<FeedInterestEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInterests(list: List<FeedInterestEntity>)

    @Query("DELETE FROM feed_interest")
    suspend fun clearInterests()

    @Query("DELETE FROM feed_interest WHERE id LIKE :prefix || '%'")
    suspend fun clearInterestsWithPrefix(prefix: String)

    @Query("UPDATE feed_item SET opened = 0, liked = 0, hidden = 0, dwellMs = 0")
    suspend fun clearSignals()
}

@Database(entities = [FeedSourceEntity::class, FeedItemEntity::class, FeedInterestEntity::class], version = 1, exportSchema = false)
abstract class FeedDb : RoomDatabase() {
    abstract fun dao(): FeedDao

    companion object {
        @Volatile private var inst: FeedDb? = null
        fun get(ctx: Context): FeedDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, FeedDb::class.java, "omega_feed.db")
                .fallbackToDestructiveMigration()
                .build().also { inst = it }
        }
    }
}

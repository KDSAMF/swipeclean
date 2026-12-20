package dev.hwkds.swipeclean.data

import android.content.Context
import androidx.room.*

@Entity(tableName = "reviews")
data class ReviewEntity(
    @PrimaryKey val uri: String,
    val status: String,
    val reviewedAt: Long
)

@Dao
interface ReviewDao {
    @Query("SELECT * FROM reviews") suspend fun all(): List<ReviewEntity>
    @Query("SELECT * FROM reviews WHERE status = 'DELETE'") suspend fun pendingDeletes(): List<ReviewEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(item: ReviewEntity)
    @Query("DELETE FROM reviews WHERE uri = :uri") suspend fun remove(uri: String)
    @Query("DELETE FROM reviews") suspend fun clear()
}

@Database(entities = [ReviewEntity::class], version = 1, exportSchema = false)
abstract class ReviewDatabase : RoomDatabase() {
    abstract fun reviewDao(): ReviewDao
    companion object {
        @Volatile private var INSTANCE: ReviewDatabase? = null
        fun get(context: Context): ReviewDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, ReviewDatabase::class.java, "swipeclean.db").build().also { INSTANCE = it }
        }
    }
}

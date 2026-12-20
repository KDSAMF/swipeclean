package dev.hwkds.swipeclean.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "reviews")
data class ReviewEntity(
    @PrimaryKey val uri: String,
    val status: String,
    val reviewedAt: Long,
    val size: Long = 0L
)

@Dao
interface ReviewDao {
    @Query("SELECT * FROM reviews") suspend fun all(): List<ReviewEntity>
    @Query("SELECT * FROM reviews WHERE status = 'DELETE'") suspend fun pendingDeletes(): List<ReviewEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(item: ReviewEntity)
    @Query("DELETE FROM reviews WHERE uri = :uri") suspend fun remove(uri: String)
    @Query("DELETE FROM reviews") suspend fun clear()
}

@Database(entities = [ReviewEntity::class], version = 2, exportSchema = false)
abstract class ReviewDatabase : RoomDatabase() {
    abstract fun reviewDao(): ReviewDao
    companion object {
        @Volatile private var INSTANCE: ReviewDatabase? = null
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reviews ADD COLUMN size INTEGER NOT NULL DEFAULT 0")
            }
        }
        fun get(context: Context): ReviewDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, ReviewDatabase::class.java, "swipeclean.db")
                .addMigrations(MIGRATION_1_2)
                .build().also { INSTANCE = it }
        }
    }
}

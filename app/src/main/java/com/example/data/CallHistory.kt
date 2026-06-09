package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "call_attempts")
data class CallAttempt(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val phoneNumber: String,
    val timestamp: Long,
    val durationSeconds: Int,
    val statusText: String, // "پاسخ داده شد" or "بی‌پاسخ" or "در حال تماس..."
    val isAnswered: Boolean
)

@Dao
interface CallAttemptDao {
    @Query("SELECT * FROM call_attempts ORDER BY timestamp DESC")
    fun getAllAttempts(): Flow<List<CallAttempt>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttempt(attempt: CallAttempt): Long

    @Query("DELETE FROM call_attempts")
    suspend fun clearHistory()

    @Query("DELETE FROM call_attempts WHERE id = :id")
    suspend fun deleteAttempt(id: Int)
}

@Database(entities = [CallAttempt::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun callAttemptDao(): CallAttemptDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "autodialer_db"
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}

class CallHistoryRepository(private val dao: CallAttemptDao) {
    val allAttempts: Flow<List<CallAttempt>> = dao.getAllAttempts()

    suspend fun insert(attempt: CallAttempt): Long {
        return dao.insertAttempt(attempt)
    }

    suspend fun clearHistory() {
        dao.clearHistory()
    }

    suspend fun delete(id: Int) {
        dao.deleteAttempt(id)
    }
}

package com.subtitlemaker.app.data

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
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "jobs")
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val displayName: String,
    val sourceUri: String,
    val videoPath: String?,
    val durationMs: Long,
    val stage: String,
    val progress: Float,
    val errorKind: String?,
    val errorMessage: String?,
    val language: String?,
    val chunkCount: Int,
    val chunksDone: Int,
    /** 청크별 감지 언어를 쉼표로 이은 문자열. */
    val chunkLanguages: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val createdAt: Long,
)

@Entity(tableName = "segments", primaryKeys = ["jobId", "idx"])
data class SegmentEntity(
    val jobId: Long,
    val idx: Int,
    val startMs: Long,
    val endMs: Long,
    val source: String,
    val korean: String?,
)

/** 작업마다 자막 줄 수(세그먼트 표를 묶어 센 결과). */
data class SegmentCountRow(val jobId: Long, val lines: Int, val untranslated: Int)

@Dao
interface JobDao {
    @Insert suspend fun insert(job: JobEntity): Long

    @Query("SELECT * FROM jobs WHERE id = :id") suspend fun get(id: Long): JobEntity?

    @Query("SELECT * FROM jobs WHERE id = :id") fun observe(id: Long): Flow<JobEntity?>

    @Query("SELECT * FROM jobs ORDER BY createdAt DESC, id DESC") fun observeAll(): Flow<List<JobEntity>>

    @Update suspend fun update(job: JobEntity)

    @Query("DELETE FROM jobs WHERE id = :id") suspend fun deleteJob(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSegments(segments: List<SegmentEntity>)

    @Query("SELECT * FROM segments WHERE jobId = :jobId ORDER BY idx") suspend fun segments(jobId: Long): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE jobId = :jobId ORDER BY idx") fun observeSegments(jobId: Long): Flow<List<SegmentEntity>>

    @Query(
        "SELECT jobId, COUNT(*) AS lines, " +
            "SUM(CASE WHEN korean IS NULL OR TRIM(korean) = '' THEN 1 ELSE 0 END) AS untranslated " +
            "FROM segments GROUP BY jobId",
    )
    fun observeSegmentCounts(): Flow<List<SegmentCountRow>>

    @Query("UPDATE segments SET korean = :korean WHERE jobId = :jobId AND idx = :idx")
    suspend fun setKorean(jobId: Long, idx: Int, korean: String)

    @Query("DELETE FROM segments WHERE jobId = :jobId") suspend fun deleteSegments(jobId: Long)
}

@Database(entities = [JobEntity::class, SegmentEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun jobDao(): JobDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "subtitles.db")
                .build()
                .also { instance = it }
        }
    }
}

package com.photorenamer.app.history

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "renames")
data class RenameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val batchId: Long,
    val uri: String,
    val oldName: String,
    val newName: String,
    val renamedAt: Long,
    val state: String,
)

@Dao
interface RenameDao {
    @Insert suspend fun insert(entity: RenameEntity): Long

    @Query("SELECT * FROM renames ORDER BY id DESC") fun observeAll(): Flow<List<RenameEntity>>

    @Query("UPDATE renames SET state = :state WHERE id = :id") suspend fun setState(id: Long, state: String)

    @Query("DELETE FROM renames") suspend fun clear()
}

@Database(entities = [RenameEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun renameDao(): RenameDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "history.db")
                .build()
                .also { instance = it }
        }
    }
}

/** 기록을 폰 안의 DB에 둔다. */
class RoomHistoryStore(db: AppDatabase) : HistoryStore {
    private val dao = db.renameDao()

    override fun observeAll(): Flow<List<RenameRecord>> = dao.observeAll().map { list -> list.map { it.toRecord() } }

    override suspend fun add(record: RenameRecord): Long = dao.insert(
        RenameEntity(
            batchId = record.batchId, uri = record.uri, oldName = record.oldName, newName = record.newName,
            renamedAt = record.renamedAt, state = record.state.name,
        ),
    )

    override suspend fun setState(id: Long, state: RecordState) = dao.setState(id, state.name)

    override suspend fun clear() = dao.clear()
}

private fun RenameEntity.toRecord() = RenameRecord(
    id = id, batchId = batchId, uri = uri, oldName = oldName, newName = newName, renamedAt = renamedAt,
    // 알 수 없는 값은 "되돌릴 수 있음"으로 읽지 않는다. 되돌리기를 시도해도 이름이 다르면 건드리지 않는다.
    state = RecordState.entries.firstOrNull { it.name == state } ?: RecordState.MISSING,
)

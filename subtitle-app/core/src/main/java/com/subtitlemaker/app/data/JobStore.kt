package com.subtitlemaker.app.data

import com.subtitlemaker.app.model.Segment
import kotlinx.coroutines.flow.Flow

interface JobStore {
    suspend fun create(displayName: String, sourceUri: String): Long
    suspend fun get(id: Long): Job?
    fun observe(id: Long): Flow<Job?>
    fun observeAll(): Flow<List<Job>>

    /** 읽고-바꾸고-쓰기를 한 트랜잭션으로 한다. 작업이 없으면 아무것도 하지 않는다. */
    suspend fun update(id: Long, f: (Job) -> Job)

    /** 청크 하나의 세그먼트 추가와 chunksDone·chunkLanguages 갱신을 한 트랜잭션으로 한다. */
    suspend fun appendChunk(id: Long, pieces: List<Segment>, chunksDone: Int, chunkLanguage: String?)
    suspend fun segments(id: Long): List<Segment>
    fun observeSegments(id: Long): Flow<List<Segment>>

    /** 작업마다 자막 줄 수와 번역이 빈 줄 수. 세그먼트가 하나도 없는 작업은 빠진다. */
    fun observeSegmentCounts(): Flow<Map<Long, SegmentCount>>
    suspend fun setKorean(id: Long, byIndex: Map<Int, String>)
    suspend fun replaceSegments(id: Long, segments: List<Segment>)
    suspend fun delete(id: Long)
}

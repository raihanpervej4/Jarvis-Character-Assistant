package com.jarvis.assistant.data.memory

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryDao {

    @Query("SELECT * FROM memories ORDER BY timestamp DESC")
    fun getAllMemoriesFlow(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY timestamp DESC")
    suspend fun getAllMemories(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE (expiresAt = 0 OR expiresAt > :nowMs) ORDER BY importanceScore DESC, timestamp DESC")
    suspend fun getActiveMemories(nowMs: Long = System.currentTimeMillis()): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE LOWER(projectName) = LOWER(:projectName) AND (expiresAt = 0 OR expiresAt > :nowMs) ORDER BY importanceScore DESC, timestamp DESC")
    suspend fun getMemoriesByProject(projectName: String, nowMs: Long = System.currentTimeMillis()): List<MemoryEntity>

    @Query("DELETE FROM memories WHERE expiresAt > 0 AND expiresAt <= :nowMs")
    suspend fun deleteExpiredMemories(nowMs: Long = System.currentTimeMillis()): Int

    @Query("UPDATE memories SET lastAccessedAt = :nowMs, accessCount = accessCount + 1 WHERE id = :id")
    suspend fun recordMemoryAccess(id: Long, nowMs: Long = System.currentTimeMillis())

    @Query("SELECT * FROM memories WHERE category = :category ORDER BY timestamp DESC")
    fun getMemoriesByCategoryFlow(category: String): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE rawText LIKE '%' || :query || '%' OR `key` LIKE '%' || :query || '%' OR `value` LIKE '%' || :query || '%' ORDER BY timestamp DESC")
    fun searchMemoriesFlow(query: String): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE rawText LIKE '%' || :query || '%' OR `key` LIKE '%' || :query || '%' OR `value` LIKE '%' || :query || '%' ORDER BY timestamp DESC")
    suspend fun searchMemories(query: String): List<MemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Update
    suspend fun updateMemory(memory: MemoryEntity)

    @Delete
    suspend fun deleteMemory(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM memories WHERE rawText LIKE '%' || :keyword || '%' OR `key` LIKE '%' || :keyword || '%' OR `value` LIKE '%' || :keyword || '%'")
    suspend fun deleteMemoriesByKeyword(keyword: String): Int

    @Query("DELETE FROM memories")
    suspend fun clearAllMemories()
}

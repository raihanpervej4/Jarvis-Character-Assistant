package com.jarvis.assistant.data.memory

import com.jarvis.assistant.nexus.memory.MemorySimilarityAndDeduplicator
import kotlinx.coroutines.flow.Flow

class MemoryRepository(private val memoryDao: MemoryDao) {

    fun getAllMemoriesFlow(): Flow<List<MemoryEntity>> = memoryDao.getAllMemoriesFlow()

    suspend fun getAllMemories(): List<MemoryEntity> = memoryDao.getAllMemories()

    suspend fun getActiveMemories(nowMs: Long = System.currentTimeMillis()): List<MemoryEntity> =
        memoryDao.getActiveMemories(nowMs)

    suspend fun getMemoriesByProject(
        projectName: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<MemoryEntity> = memoryDao.getMemoriesByProject(projectName, nowMs)

    fun getMemoriesByCategoryFlow(category: String): Flow<List<MemoryEntity>> {
        return if (category == "All") {
            memoryDao.getAllMemoriesFlow()
        } else {
            memoryDao.getMemoriesByCategoryFlow(category)
        }
    }

    fun searchMemoriesFlow(query: String): Flow<List<MemoryEntity>> = memoryDao.searchMemoriesFlow(query)

    suspend fun searchMemories(query: String): List<MemoryEntity> = memoryDao.searchMemories(query)

    suspend fun saveMemory(
        rawText: String,
        category: String = MemoryEntity.CATEGORY_NOTES,
        key: String = "",
        value: String = "",
        projectName: String = "",
        retentionPolicy: String = MemoryEntity.RETENTION_PERMANENT,
        importanceScore: Int = 5,
        isSensitive: Boolean = false,
        expiresAt: Long = MemoryEntity.computeExpiresAt(retentionPolicy)
    ): Long {
        val cleanRaw = rawText.trim()
        val calculatedKey = key.ifBlank { cleanRaw.take(40).trim() }
        val calculatedValue = value.ifBlank { cleanRaw }
        val now = System.currentTimeMillis()
        val boundedImportance = importanceScore.coerceIn(1, 10)

        // Duplicate & near-duplicate detection before inserting into Room
        val existingList = memoryDao.getActiveMemories(now)
        val duplicate = MemorySimilarityAndDeduplicator.findBestDuplicate(
            candidateRawText = cleanRaw,
            candidateKey = calculatedKey,
            candidateProject = projectName,
            existingMemories = existingList
        )
        if (duplicate != null) {
            val updated = duplicate.copy(
                category = category.ifBlank { duplicate.category },
                value = if (calculatedValue.length >= duplicate.value.length) calculatedValue else duplicate.value,
                rawText = if (cleanRaw.length >= duplicate.rawText.length) cleanRaw else duplicate.rawText,
                timestamp = now,
                projectName = projectName.ifBlank { duplicate.projectName },
                retentionPolicy = retentionPolicy,
                expiresAt = if (expiresAt > 0L) expiresAt else duplicate.expiresAt,
                importanceScore = maxOf(duplicate.importanceScore, boundedImportance),
                isSensitive = duplicate.isSensitive || isSensitive
            )
            memoryDao.updateMemory(updated)
            return duplicate.id
        }

        val entity = MemoryEntity(
            category = category,
            key = calculatedKey,
            value = calculatedValue,
            rawText = cleanRaw,
            timestamp = now,
            projectName = projectName.trim(),
            retentionPolicy = retentionPolicy,
            expiresAt = expiresAt,
            importanceScore = boundedImportance,
            isSensitive = isSensitive
        )
        return memoryDao.insertMemory(entity)
    }

    suspend fun pruneExpiredMemories(nowMs: Long = System.currentTimeMillis()): Int =
        memoryDao.deleteExpiredMemories(nowMs)

    suspend fun recordAccess(id: Long, nowMs: Long = System.currentTimeMillis()) {
        memoryDao.recordMemoryAccess(id, nowMs)
    }

    suspend fun updateMemory(memory: MemoryEntity) {
        memoryDao.updateMemory(memory)
    }

    suspend fun deleteMemoryById(id: Long) {
        memoryDao.deleteMemoryById(id)
    }

    suspend fun deleteMemoriesByKeyword(keyword: String): Int {
        return memoryDao.deleteMemoriesByKeyword(keyword)
    }

    suspend fun clearAll() {
        memoryDao.clearAllMemories()
    }
}

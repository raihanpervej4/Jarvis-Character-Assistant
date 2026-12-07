package com.jarvis.assistant.data.memory

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val category: String,
    val key: String,
    val value: String,
    val rawText: String,
    val timestamp: Long = System.currentTimeMillis(),
    val projectName: String = "",
    val retentionPolicy: String = RETENTION_PERMANENT,
    val expiresAt: Long = 0L,
    val importanceScore: Int = 5,
    val isSensitive: Boolean = false,
    val lastAccessedAt: Long = 0L,
    val accessCount: Int = 0
) {
    companion object {
        const val CATEGORY_PERSONAL = "Personal"
        const val CATEGORY_PREFERENCES = "Preferences"
        const val CATEGORY_CONTACTS = "Contacts"
        const val CATEGORY_ROUTINES = "Routines"
        const val CATEGORY_PROJECT = "Project"
        const val CATEGORY_SECURE = "Secure"
        const val CATEGORY_NOTES = "Notes"

        const val RETENTION_PERMANENT = "PERMANENT"
        const val RETENTION_SESSION_ONLY = "SESSION_ONLY"
        const val RETENTION_EXPIRABLE_7D = "EXPIRABLE_7D"
        const val RETENTION_EXPIRABLE_30D = "EXPIRABLE_30D"
        const val RETENTION_PROJECT = "PROJECT"

        const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
        const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L

        val ALL_CATEGORIES = listOf(
            CATEGORY_PERSONAL,
            CATEGORY_PREFERENCES,
            CATEGORY_CONTACTS,
            CATEGORY_ROUTINES,
            CATEGORY_PROJECT,
            CATEGORY_SECURE,
            CATEGORY_NOTES
        )

        fun computeExpiresAt(retentionPolicy: String, nowMs: Long = System.currentTimeMillis()): Long {
            return when (retentionPolicy) {
                RETENTION_EXPIRABLE_7D -> nowMs + SEVEN_DAYS_MS
                RETENTION_EXPIRABLE_30D -> nowMs + THIRTY_DAYS_MS
                else -> 0L
            }
        }
    }

    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAt > 0L && nowMs >= expiresAt

    val formattedDate: String
        get() {
            val sdf = SimpleDateFormat("MMM dd, yyyy • HH:mm", Locale.getDefault())
            return sdf.format(Date(timestamp))
        }
}

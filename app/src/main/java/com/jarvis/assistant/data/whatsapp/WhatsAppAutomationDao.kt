package com.jarvis.assistant.data.whatsapp

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WhatsAppAutomationDao {

    // ---- Messages ----
    @Insert
    suspend fun insertMessage(message: WhatsAppMessageEntity): Long

    @Query("SELECT * FROM whatsapp_messages WHERE conversationKey = :conversationKey ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessagesForConversation(conversationKey: String, limit: Int = 20): List<WhatsAppMessageEntity>

    @Query("SELECT * FROM whatsapp_messages WHERE conversationKey = :conversationKey AND direction = :direction ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessagesByDirection(
        conversationKey: String,
        direction: String,
        limit: Int = 10
    ): List<WhatsAppMessageEntity>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM whatsapp_messages WHERE conversationKey = :conversationKey AND messageHash = :messageHash AND timestamp >= :sinceTimestamp)"
    )
    suspend fun hasRecentMessageHash(conversationKey: String, messageHash: String, sinceTimestamp: Long): Boolean

    @Query(
        "SELECT COUNT(*) FROM whatsapp_messages WHERE conversationKey = :conversationKey AND direction = 'OUTGOING' AND replyStatus = 'SENT' AND timestamp >= :sinceTimestamp"
    )
    suspend fun countOutgoingRepliesSince(conversationKey: String, sinceTimestamp: Long): Int

    @Query("DELETE FROM whatsapp_messages WHERE conversationKey = :conversationKey")
    suspend fun deleteMessagesForConversation(conversationKey: String)

    @Query("DELETE FROM whatsapp_messages WHERE timestamp < :olderThan")
    suspend fun deleteOldMessages(olderThan: Long)

    @Query("DELETE FROM whatsapp_messages")
    suspend fun clearAllMessages()

    // ---- Sender Profiles ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSenderProfile(profile: SenderProfileEntity)

    @Query("SELECT * FROM whatsapp_sender_profiles WHERE conversationKey = :conversationKey LIMIT 1")
    suspend fun getSenderProfile(conversationKey: String): SenderProfileEntity?

    @Query("SELECT * FROM whatsapp_sender_profiles ORDER BY lastMessageTimestamp DESC")
    fun observeSenderProfiles(): Flow<List<SenderProfileEntity>>

    @Query("SELECT * FROM whatsapp_sender_profiles ORDER BY lastMessageTimestamp DESC")
    suspend fun getAllSenderProfiles(): List<SenderProfileEntity>

    @Query("DELETE FROM whatsapp_sender_profiles WHERE conversationKey = :conversationKey")
    suspend fun deleteSenderProfile(conversationKey: String)

    @Query("DELETE FROM whatsapp_sender_profiles")
    suspend fun clearAllSenderProfiles()

    // ---- Contact Rules ----
    @Insert
    suspend fun insertRule(rule: ContactRuleEntity): Long

    @Update
    suspend fun updateRule(rule: ContactRuleEntity)

    @Query("SELECT * FROM whatsapp_contact_rules ORDER BY priority DESC, id DESC")
    fun observeAllRules(): Flow<List<ContactRuleEntity>>

    @Query("SELECT * FROM whatsapp_contact_rules WHERE enabled = 1 ORDER BY priority DESC, id DESC")
    suspend fun getEnabledRules(): List<ContactRuleEntity>

    @Query("SELECT COUNT(*) FROM whatsapp_contact_rules")
    suspend fun countRules(): Int

    @Query("DELETE FROM whatsapp_contact_rules WHERE id = :id")
    suspend fun deleteRuleById(id: Long)

    @Query("UPDATE whatsapp_contact_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setRuleEnabled(id: Long, enabled: Boolean)

    // ---- Activity Logs ----
    @Insert
    suspend fun insertLog(log: AutomationLogEntity): Long

    @Query("SELECT * FROM whatsapp_activity_logs ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 80): Flow<List<AutomationLogEntity>>

    @Query("DELETE FROM whatsapp_activity_logs WHERE timestamp < :olderThan")
    suspend fun deleteOldLogs(olderThan: Long)

    @Query("DELETE FROM whatsapp_activity_logs")
    suspend fun clearAllLogs()
}

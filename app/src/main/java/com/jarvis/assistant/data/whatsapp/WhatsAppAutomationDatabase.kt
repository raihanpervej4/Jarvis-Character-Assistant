package com.jarvis.assistant.data.whatsapp

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        WhatsAppMessageEntity::class,
        SenderProfileEntity::class,
        ContactRuleEntity::class,
        AutomationLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class WhatsAppAutomationDatabase : RoomDatabase() {

    abstract fun automationDao(): WhatsAppAutomationDao

    companion object {
        private const val DATABASE_NAME = "jarvis_whatsapp_automation.db"

        @Volatile
        private var instance: WhatsAppAutomationDatabase? = null

        fun getInstance(context: Context): WhatsAppAutomationDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    WhatsAppAutomationDatabase::class.java,
                    DATABASE_NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}

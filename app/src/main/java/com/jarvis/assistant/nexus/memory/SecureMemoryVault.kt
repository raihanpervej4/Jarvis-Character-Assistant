package com.jarvis.assistant.nexus.memory

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject

/**
 * Encrypted local vault for sensitive personal memories (passwords, tokens, PINs, IDs, financial details, private notes).
 * Uses Android Keystore AES256_GCM EncryptedSharedPreferences in production and supports an in-memory delegate for tests.
 */
class SecureMemoryVault private constructor(
    private val backingStore: KeyValueDelegate
) {
    interface KeyValueDelegate {
        fun putString(key: String, value: String)
        fun getString(key: String): String?
        fun remove(key: String)
        fun keys(): Set<String>
        fun clear()
    }

    class EncryptedPrefsDelegate(context: Context) : KeyValueDelegate {
        private val prefs: SharedPreferences? = try {
            val masterKey = MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context.applicationContext,
                VAULT_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.e(TAG, "EncryptedSharedPreferences vault initialization failed: ${e.message}", e)
            null
        }

        override fun putString(key: String, value: String) {
            prefs?.edit()?.putString(key, value)?.apply()
        }

        override fun getString(key: String): String? = prefs?.getString(key, null)

        override fun remove(key: String) {
            prefs?.edit()?.remove(key)?.apply()
        }

        override fun keys(): Set<String> = prefs?.all?.keys?.toSet() ?: emptySet()

        override fun clear() {
            prefs?.edit()?.clear()?.apply()
        }

        companion object {
            private const val TAG = "SecureMemoryVault"
            private const val VAULT_FILE_NAME = "jarvis_nexus_secure_memory_vault"
        }
    }

    class InMemoryVaultDelegate : KeyValueDelegate {
        private val map = LinkedHashMap<String, String>()

        @Synchronized
        override fun putString(key: String, value: String) {
            map[key] = value
        }

        @Synchronized
        override fun getString(key: String): String? = map[key]

        @Synchronized
        override fun remove(key: String) {
            map.remove(key)
        }

        @Synchronized
        override fun keys(): Set<String> = map.keys.toSet()

        @Synchronized
        override fun clear() {
            map.clear()
        }
    }

    fun storeSecret(
        vaultId: String,
        label: String,
        secretValue: String,
        projectName: String = "",
        expiresAt: Long = 0L
    ): String {
        val cleanId = vaultId.ifBlank { "sec_${System.currentTimeMillis()}" }
        val payload = JSONObject().apply {
            put("label", label.take(80))
            put("value", secretValue)
            put("projectName", projectName)
            put("expiresAt", expiresAt)
            put("updatedAt", System.currentTimeMillis())
        }
        backingStore.putString(cleanId, payload.toString())
        return cleanId
    }

    fun readSecret(vaultId: String, nowMs: Long = System.currentTimeMillis()): SecureMemoryRecord? {
        val raw = backingStore.getString(vaultId) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val expiresAt = obj.optLong("expiresAt", 0L)
            if (expiresAt > 0L && nowMs >= expiresAt) {
                backingStore.remove(vaultId)
                return null
            }
            SecureMemoryRecord(
                vaultId = vaultId,
                label = obj.optString("label", ""),
                secretValue = obj.optString("value", ""),
                projectName = obj.optString("projectName", ""),
                expiresAt = expiresAt,
                updatedAt = obj.optLong("updatedAt", 0L)
            )
        }.getOrNull()
    }

    fun listLabels(nowMs: Long = System.currentTimeMillis()): List<SecureMemoryRecord> {
        return backingStore.keys().mapNotNull { readSecret(it, nowMs) }
            .sortedByDescending { it.updatedAt }
    }

    fun deleteSecret(vaultId: String) {
        backingStore.remove(vaultId)
    }

    fun pruneExpired(nowMs: Long = System.currentTimeMillis()): Int {
        var removed = 0
        for (k in backingStore.keys()) {
            val raw = backingStore.getString(k) ?: continue
            val expiresAt = runCatching { JSONObject(raw).optLong("expiresAt", 0L) }.getOrDefault(0L)
            if (expiresAt > 0L && nowMs >= expiresAt) {
                backingStore.remove(k)
                removed++
            }
        }
        return removed
    }

    fun clearAll() {
        backingStore.clear()
    }

    companion object {
        fun forContext(context: Context): SecureMemoryVault =
            SecureMemoryVault(EncryptedPrefsDelegate(context))

        fun forUnitTests(): SecureMemoryVault =
            SecureMemoryVault(InMemoryVaultDelegate())
    }
}

data class SecureMemoryRecord(
    val vaultId: String,
    val label: String,
    val secretValue: String,
    val projectName: String,
    val expiresAt: Long,
    val updatedAt: Long
)

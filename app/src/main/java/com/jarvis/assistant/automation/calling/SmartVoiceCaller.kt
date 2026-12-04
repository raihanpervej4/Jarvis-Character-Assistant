package com.jarvis.assistant.automation.calling

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.automation.contacts.ContactResolutionResult
import com.jarvis.assistant.automation.contacts.ContactResolver
import com.jarvis.assistant.util.ActivityLauncherHelper
import java.util.Locale

data class SavedCallContact(
    val name: String,
    val phoneNumber: String
)

sealed class CallPrepareOutcome {
    data class ReadyForConfirmation(val contact: SavedCallContact, val promptMessage: String) : CallPrepareOutcome()
    data class BlockedEmergency(val reason: String) : CallPrepareOutcome()
    data class UnknownContact(val query: String, val message: String) : CallPrepareOutcome()
    data class MultipleMatches(val query: String, val candidates: List<SavedCallContact>, val message: String) : CallPrepareOutcome()
}

data class CallExecutionOutcome(
    val initiated: Boolean,
    val usedDirectCall: Boolean,
    val message: String,
    val contact: SavedCallContact? = null
)

/**
 * Smart Voice Calling manager supporting saved & device contacts, emergency number blocking,
 * explicit contact+number display and confirmation ("Boss, kya main call laga doon?"),
 * and Android ACTION_CALL / ACTION_DIAL with CALL_PHONE permission handling.
 */
class SmartVoiceCaller(
    private val context: Context,
    private val contactResolver: ContactResolver
) {

    @Volatile
    private var pendingCall: SavedCallContact? = null

    fun hasPendingCall(): Boolean = pendingCall != null

    fun getPendingCall(): SavedCallContact? = pendingCall

    fun cancelPendingCall(): String {
        val had = pendingCall
        pendingCall = null
        return if (had != null) {
            "Theek hai Boss, ${had.name} (${had.phoneNumber}) ki call cancel kar di hai."
        } else {
            "Theek hai Boss, call cancel kar di."
        }
    }

    fun prepareCall(rawContactOrNumber: String): CallPrepareOutcome {
        val query = cleanSpokenTarget(rawContactOrNumber)
        if (query.isBlank()) {
            return CallPrepareOutcome.UnknownContact(
                rawContactOrNumber,
                "Boss, aap kisko call karna chahte hain? Kripya contact ka naam bataiye."
            )
        }

        if (isEmergencyQueryOrNumber(query)) {
            pendingCall = null
            return CallPrepareOutcome.BlockedEmergency(
                "Safety guard: JARVIS never calls emergency numbers ($query) automatically. Please dial emergency services manually if needed."
            )
        }

        // 1. Check Saved Contacts directory first
        val builtInMatches = findInBuiltInContacts(query)
        if (builtInMatches.size == 1) {
            val chosen = builtInMatches.first()
            return stageContactForConfirmation(chosen)
        } else if (builtInMatches.size > 1) {
            val names = builtInMatches.joinToString(", ") { "${it.name} (${it.phoneNumber})" }
            return CallPrepareOutcome.MultipleMatches(
                query,
                builtInMatches,
                "Boss, ek se zyada contacts mile: $names. Aap kisko call karna chahte hain?"
            )
        }

        // 2. Check raw phone number
        val digits = query.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 3 && query.all { it.isDigit() || it == '+' || it == '-' || it == ' ' }) {
            if (isEmergencyQueryOrNumber(digits)) {
                pendingCall = null
                return CallPrepareOutcome.BlockedEmergency(
                    "Safety guard: Emergency number '$digits' calling is blocked."
                )
            }
            if (digits.length >= 7 || digits == "198") {
                return stageContactForConfirmation(SavedCallContact(digits, digits))
            }
        }

        // 3. Fallback to Android device ContactsContract
        return when (val deviceRes = contactResolver.resolveContact(query)) {
            is ContactResolutionResult.SingleMatch -> {
                val c = SavedCallContact(deviceRes.contact.name, deviceRes.contact.phoneNumber)
                stageContactForConfirmation(c)
            }
            is ContactResolutionResult.MultipleMatches -> {
                val list = deviceRes.candidates.take(3).map { SavedCallContact(it.name, it.phoneNumber) }
                val names = list.joinToString(", ") { "${it.name} (${it.phoneNumber})" }
                CallPrepareOutcome.MultipleMatches(
                    query,
                    list,
                    "Boss, phone contacts mein multiple matches mile: $names. Kisko call lagaun?"
                )
            }
            else -> {
                pendingCall = null
                CallPrepareOutcome.UnknownContact(
                    query,
                    "Boss, '$query' saved contacts mein nahi mila. Kripya sahi naam ya number bataiye."
                )
            }
        }
    }

    private fun stageContactForConfirmation(contact: SavedCallContact): CallPrepareOutcome {
        if (isEmergencyQueryOrNumber(contact.phoneNumber)) {
            pendingCall = null
            return CallPrepareOutcome.BlockedEmergency(
                "Safety guard: Emergency number (${contact.phoneNumber}) cannot be called automatically."
            )
        }
        pendingCall = contact
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestCallPhonePermissionIfActivityVisible()
        }
        val msg = "Contact: ${contact.name} | Number: ${contact.phoneNumber}\nBoss, kya main call laga doon?"
        return CallPrepareOutcome.ReadyForConfirmation(contact, msg)
    }

    fun confirmAndExecutePendingCall(): CallExecutionOutcome {
        val target = pendingCall
            ?: return CallExecutionOutcome(
                initiated = false,
                usedDirectCall = false,
                message = "Boss, abhi koi pending call confirm karne ke liye nahi hai."
            )
        pendingCall = null
        return executeCall(target)
    }

    fun executeCall(contact: SavedCallContact): CallExecutionOutcome {
        if (isEmergencyQueryOrNumber(contact.phoneNumber)) {
            return CallExecutionOutcome(
                initiated = false,
                usedDirectCall = false,
                message = "Safety guard: Emergency number (${contact.phoneNumber}) calling blocked.",
                contact = contact
            )
        }

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCallPermission) {
            requestCallPhonePermissionIfActivityVisible()
        }

        return try {
            val cleanNumber = contact.phoneNumber.trim()
            val telUri = Uri.fromParts("tel", cleanNumber, null)

            var placedDirect = false
            if (hasCallPermission) {
                val callIntent = Intent(Intent.ACTION_CALL, telUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val launched = ActivityLauncherHelper.startActivitySafely(context, callIntent)
                if (!launched) {
                    val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    tm?.placeCall(telUri, Bundle())
                }
                placedDirect = true
            } else {
                val dialIntent = Intent(Intent.ACTION_DIAL, telUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ActivityLauncherHelper.startActivitySafely(context, dialIntent)
                // If user hasn't granted CALL_PHONE yet, ask Accessibility (if enabled) to tap Call
                // automatically inside the Dialer instead of leaving the number un-dialed.
                JarvisAccessibilityService.instance?.armDialerAutoCallTap()
            }

            val msg = if (placedDirect) {
                "Boss, ${contact.name} (${contact.phoneNumber}) ko call laga rahi hoon."
            } else {
                "Boss, CALL_PHONE permission abhi grant nahi hui hai—dialer khol diya hai. Ek baar Call permission Allow kar dijiye toh har baar direct call lagegi."
            }
            CallExecutionOutcome(
                initiated = true,
                usedDirectCall = placedDirect,
                message = msg,
                contact = contact
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initiate call to ${contact.phoneNumber}", e)
            CallExecutionOutcome(
                initiated = false,
                usedDirectCall = false,
                message = "Boss, ${contact.name} ko call nahi lag payi: ${e.message ?: "Dialer unavailable"}",
                contact = contact
            )
        }
    }

    private fun requestCallPhonePermissionIfActivityVisible() {
        try {
            val activity = JarvisApp.instance.currentResumedActivity ?: return
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.CALL_PHONE),
                REQ_CALL_PHONE_PERMISSION
            )
        } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "SmartVoiceCaller"
        private const val REQ_CALL_PHONE_PERMISSION = 904

        val SAVED_CONTACTS: List<SavedCallContact> = listOf(
            SavedCallContact("Rakib", "+919907944935"),
            SavedCallContact("Rejuan", "9647817270"),
            SavedCallContact("Baba", "9332412539"),
            SavedCallContact("Dada", "6297819519"),
            SavedCallContact("Jio Customer Care", "198"),
            SavedCallContact("Pishi", "+919593696053"),
            SavedCallContact("Train Di", "+917029836540"),
            SavedCallContact("Hasina Didi", "+917601958576")
        )

        private val EMERGENCY_NUMBERS = setOf(
            "100", "101", "102", "103", "104", "108",
            "112", "139", "181", "1091", "1098",
            "911", "999", "000"
        )

        private val EMERGENCY_KEYWORDS = setOf(
            "police", "ambulance", "fire brigade", "fire service", "emergency"
        )

        fun cleanSpokenTarget(raw: String): String {
            var q = raw.trim()
                .replace(Regex("(?i)^(hey jarvis|ok jarvis|jarvis)[,\\s]*"), "")
                .replace(Regex("[.,!?]+$"), "")
                .trim()
            val prefixes = listOf("call ", "phone ", "dial ", "call to ", "phone to ")
            val suffixes = listOf(
                " ko call lagao", " ko call karo", " ko phone karo", " ko phone lagao",
                " ke call koro", " ko call", " ko phone", " ko"
            )
            var changed = true
            while (changed) {
                changed = false
                for (p in prefixes) {
                    if (q.lowercase(Locale.ROOT).startsWith(p)) {
                        q = q.substring(p.length).trim()
                        changed = true
                    }
                }
                for (s in suffixes) {
                    if (q.lowercase(Locale.ROOT).endsWith(s)) {
                        q = q.substring(0, q.length - s.length).trim()
                        changed = true
                    }
                }
            }
            return q
        }

        fun isEmergencyQueryOrNumber(input: String): Boolean {
            val lower = input.trim().lowercase(Locale.ROOT)
            if (EMERGENCY_KEYWORDS.any { lower.contains(it) }) return true
            val digitsOnly = lower.replace(Regex("[^0-9]"), "")
            if (digitsOnly in EMERGENCY_NUMBERS) return true
            return false
        }

        fun findInBuiltInContacts(query: String): List<SavedCallContact> {
            val q = query.trim().lowercase(Locale.ROOT)
            if (q.isBlank()) return emptyList()

            val exact = SAVED_CONTACTS.filter { it.name.equals(q, ignoreCase = true) }
            if (exact.isNotEmpty()) return exact

            val partial = SAVED_CONTACTS.filter {
                it.name.lowercase(Locale.ROOT).contains(q) || q.contains(it.name.lowercase(Locale.ROOT))
            }
            if (partial.isNotEmpty()) return partial

            // Phonetic/ASR aliases (e.g. "Trendy" / "Traindi" -> "Train Di", "PC" -> "Pishi", "Rakib bhai")
            return when {
                q.contains("rakib") -> SAVED_CONTACTS.filter { it.name == "Rakib" }
                q.contains("rejuan") || q.contains("rijuan") -> SAVED_CONTACTS.filter { it.name == "Rejuan" }
                q.contains("baba") -> SAVED_CONTACTS.filter { it.name == "Baba" }
                q.contains("dada") -> SAVED_CONTACTS.filter { it.name == "Dada" }
                q.contains("jio") || q == "198" -> SAVED_CONTACTS.filter { it.name == "Jio Customer Care" }
                q.contains("pishi") || q.contains("pisi") -> SAVED_CONTACTS.filter { it.name == "Pishi" }
                q.contains("train") || q.contains("tren") -> SAVED_CONTACTS.filter { it.name == "Train Di" }
                q.contains("hasina") -> SAVED_CONTACTS.filter { it.name == "Hasina Didi" }
                else -> emptyList()
            }
        }
    }
}

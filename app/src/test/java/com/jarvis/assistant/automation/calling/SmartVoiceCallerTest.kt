package com.jarvis.assistant.automation.calling

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartVoiceCallerTest {

    @Test
    fun resolvesAllEightSavedContactsBySpokenName() {
        val expected = mapOf(
            "Rakib" to "+919907944935",
            "Rejuan" to "9647817270",
            "Baba" to "9332412539",
            "Dada" to "6297819519",
            "Jio Customer Care" to "198",
            "Pishi" to "+919593696053",
            "Train Di" to "+917029836540",
            "Hasina Didi" to "+917601958576"
        )
        for ((name, number) in expected) {
            val found = SmartVoiceCaller.findInBuiltInContacts(name)
            assertEquals("Expected single match for $name", 1, found.size)
            assertEquals(number, found.first().phoneNumber)
        }
    }

    @Test
    fun parsesHindiBengaliEnglishCallingCommandsCleanly() {
        val commands = listOf(
            "Jarvis, Rakib ko call lagao." to "rakib",
            "Jarvis, Baba ko phone karo." to "baba",
            "Jarvis, Pishi ko call karo." to "pishi",
            "Jarvis, Dada ko call lagao." to "dada"
        )
        for ((speech, expectedTarget) in commands) {
            val parsed = CommandParser.parse(speech)
            assertTrue("Expected PhoneCall for $speech", parsed.command is JarvisCommand.PhoneCall)
            assertEquals(expectedTarget, (parsed.command as JarvisCommand.PhoneCall).contactOrNumber)
        }
    }

    @Test
    fun blocksEmergencyNumbersWhileAllowingJio198() {
        assertTrue(SmartVoiceCaller.isEmergencyQueryOrNumber("100"))
        assertTrue(SmartVoiceCaller.isEmergencyQueryOrNumber("112"))
        assertTrue(SmartVoiceCaller.isEmergencyQueryOrNumber("911"))
        assertTrue(SmartVoiceCaller.isEmergencyQueryOrNumber("police"))
        assertFalse(SmartVoiceCaller.isEmergencyQueryOrNumber("198"))
        assertFalse(SmartVoiceCaller.isEmergencyQueryOrNumber("+919907944935"))
    }
}

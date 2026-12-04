package com.jarvis.assistant.automation.command

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LockUnlockParserTest {

    @Test
    fun parsesLockCommandsInEnglishHindiAndBengali() {
        val phrases = listOf(
            "lock my phone",
            "phone lock karo",
            "screen lock kore dao",
            "ফোন লক করে দাও",
            "फोन लॉक करो"
        )
        for (phrase in phrases) {
            val res = CommandParser.parse(phrase)
            assertTrue("Expected LockPhone for '$phrase' but got ${res.command}", res.command is JarvisCommand.LockPhone)
        }
    }

    @Test
    fun parsesUnlockCommandsInEnglishHindiAndBengali() {
        val phrases = listOf(
            "unlock my phone",
            "phone unlock karo",
            "lock kholo",
            "phone ta khule dao",
            "ফোন আনলক করো"
        )
        for (phrase in phrases) {
            val res = CommandParser.parse(phrase)
            assertTrue("Expected UnlockPhone for '$phrase' but got ${res.command}", res.command is JarvisCommand.UnlockPhone)
        }
    }

    @Test
    fun doesNotHijackRegularAppOpening() {
        val spotifyRes = CommandParser.parse("open spotify")
        assertEquals(JarvisCommand.OpenApp("spotify"), spotifyRes.command)
        val igRes = CommandParser.parse("open instagram")
        assertEquals(JarvisCommand.InstagramAction("open_instagram"), igRes.command)
        val tgRes = CommandParser.parse("Telegram kholo")
        assertEquals(JarvisCommand.OpenApp("telegram"), tgRes.command)
    }
}

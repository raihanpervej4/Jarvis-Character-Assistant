package com.jarvis.assistant.ui.design

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.data.model.GeminiConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiDesignAndWeb3dTest {

    @Test
    fun defaultSpokenLanguageIsHindi() {
        assertEquals("Hindi", GeminiConstants.DEFAULT_LANGUAGE)
    }

    @Test
    fun voiceCommandsParseDance3dWebsiteLanguageAndStrangerGuard() {
        val danceStart = CommandParser.parse("dance karo")
        assertTrue(danceStart.command is JarvisCommand.CharacterDance)
        assertTrue((danceStart.command as JarvisCommand.CharacterDance).start)

        val danceStop = CommandParser.parse("dance band karo")
        assertTrue(danceStop.command is JarvisCommand.CharacterDance)
        assertFalse((danceStop.command as JarvisCommand.CharacterDance).start)

        val web3d = CommandParser.parse("create 3d website for space explorer")
        assertTrue(web3d.command is JarvisCommand.Create3dWebsite)
        assertEquals("space explorer", (web3d.command as JarvisCommand.Create3dWebsite).topic)

        val langSwitch = CommandParser.parse("bangla me bolo")
        assertTrue(langSwitch.command is JarvisCommand.ChangeLanguage)
        assertEquals("Bengali", (langSwitch.command as JarvisCommand.ChangeLanguage).language)

        val strangerGuard = CommandParser.parse("amar chara keu kotha bolle warning diye lock kore dibe")
        assertTrue(strangerGuard.command is JarvisCommand.ConfigureStrangerGuard)
        assertTrue((strangerGuard.command as JarvisCommand.ConfigureStrangerGuard).enabled)
    }
}

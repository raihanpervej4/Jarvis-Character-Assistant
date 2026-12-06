package com.jarvis.assistant.connectors

import com.jarvis.assistant.ai.AiConnectorConstants
import com.jarvis.assistant.ai.OpenAiCompatibleClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectorsSystemTest {

    @Test
    fun exactTenOfficialServiceConnectorsAreRegistered() {
        val ids = ServiceConnectorId.values().map { it.name }
        assertEquals(
            listOf(
                "WHATSAPP",
                "INSTAGRAM",
                "TELEGRAM",
                "YOUTUBE",
                "GITHUB",
                "TERMUX",
                "SPOTIFY",
                "GMAIL",
                "FACEBOOK",
                "PINTEREST"
            ),
            ids
        )
    }

    @Test
    fun freeModelAndCustomBaseUrlValidationWorksCleanly() {
        assertEquals(
            "https://freemodel.in/v1",
            OpenAiCompatibleClient.normalizeAndValidateBaseUrl(AiConnectorConstants.FREEMODEL_BASE_URL)
        )
        assertNotNull(OpenAiCompatibleClient.normalizeAndValidateBaseUrl("https://api.openai.com/v1/"))
        assertNull(OpenAiCompatibleClient.normalizeAndValidateBaseUrl(""))
        assertNull(OpenAiCompatibleClient.normalizeAndValidateBaseUrl("ftp://invalid.example.com"))
    }
}

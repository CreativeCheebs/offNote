package com.offnote.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Settings "Test" button: the generated clip and the plain-language results. */
class TranscriberTest {
    @Test
    fun silentWav_isOneSecondOf16kMono16Bit() {
        val wav = Transcriber.silentWav()
        val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 32_000, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("fmt ", String(wav, 12, 4))
        assertEquals(1, b.getShort(20).toInt()) // PCM
        assertEquals(1, b.getShort(22).toInt()) // mono
        assertEquals(16_000, b.getInt(24))
        assertEquals(16, b.getShort(34).toInt())
        assertEquals("data", String(wav, 36, 4))
        assertEquals(32_000, b.getInt(40))
        assertEquals(36 + 32_000, b.getInt(4))
        assertTrue(wav.drop(44).all { it == 0.toByte() })
    }

    @Test
    fun testMessage_mapsStatusesToPlainLanguage() {
        assertEquals("Works. Voice notes will be written down.", Transcriber.testMessage(200, "{\"text\":\"\"}"))
        assertEquals("The key was not accepted.", Transcriber.testMessage(401, ""))
        assertEquals("The key was not accepted.", Transcriber.testMessage(403, ""))
        assertEquals("The model name was not found.", Transcriber.testMessage(404, ""))
        assertEquals("The model name was not found.", Transcriber.testMessage(400, "The model `x` does not exist"))
        assertEquals("The service said: HTTP 500.", Transcriber.testMessage(500, "boom"))
    }

    @Test
    fun testConnection_refusesPlainHttp() {
        assertEquals("The address must start with https://.", Transcriber.testConnection("http://x.example/v1", "k", "m"))
    }
}

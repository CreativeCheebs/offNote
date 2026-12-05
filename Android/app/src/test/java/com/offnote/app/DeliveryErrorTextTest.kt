package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryErrorTextTest {
    @Test
    fun cleartextBecomesPlainAdvice() {
        val text = DeliveryWorker.plainError(
            java.net.UnknownServiceException("CLEARTEXT communication to example.test not permitted by network security policy"),
        )
        // Android's own wording differs by version; both forms must map.
        val modern = DeliveryWorker.plainError(RuntimeException("Cleartext HTTP traffic to example.test not permitted"))
        assertTrue(modern.contains("https://"))
        assertTrue(text.contains("https://"))
    }

    @Test
    fun otherMessagesPassThrough() {
        assertEquals("HTTP 500", DeliveryWorker.plainError(RuntimeException("HTTP 500")))
    }

    @Test
    fun unknownHostIsPlain() {
        assertTrue(DeliveryWorker.plainError(java.net.UnknownHostException("x")).contains("could not find"))
    }
}

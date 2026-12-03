package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Sidecar failures store only the HTTP status and a known error code; the
 * response body (which could echo a note or a header) is never kept.
 */
class SidecarErrorTest {
    @Test
    fun knownCodesAreKept() {
        assertEquals("sidecar returned HTTP 502 (upstream_failed)", AffineSidecarClient.errorMessage(502, """{"error":"upstream_failed"}"""))
        assertEquals("sidecar returned HTTP 400 (invalid_request)", AffineSidecarClient.errorMessage(400, """{ "error" : "invalid_request" }"""))
        assertEquals("sidecar returned HTTP 401 (unauthorized)", AffineSidecarClient.errorMessage(401, """{"error":"unauthorized"}"""))
    }

    @Test
    fun bodiesAndUnknownCodesAreDropped() {
        val leaky = """{"error":"note 'buy milk' failed","message":"Bearer secret-token"}"""
        val msg = AffineSidecarClient.errorMessage(500, leaky)
        assertEquals("sidecar returned HTTP 500", msg)
        assertFalse(msg.contains("milk"))
        assertFalse(msg.contains("secret"))
        assertEquals("sidecar returned HTTP 500", AffineSidecarClient.errorMessage(500, """{"error":"some_new_code"}"""))
        assertEquals("sidecar returned HTTP 404", AffineSidecarClient.errorMessage(404, "<html>Not found: my note</html>"))
        assertEquals("sidecar returned HTTP 503", AffineSidecarClient.errorMessage(503, null))
    }

    @Test
    fun payloadCarriesStableClientId() {
        val id = AffineSidecarClient.clientIdFor(1_700_000_000_123L, 42L)
        assertEquals("android-1700000000123-42", id)
        val a = AffineSidecarClient.buildPayload("main", "- 10:00:00 hi", "2026-11-29", id)
        val b = AffineSidecarClient.buildPayload("main", "- 10:00:00 hi", "2026-11-29", AffineSidecarClient.clientIdFor(1_700_000_000_123L, 42L))
        assertEquals(a, b)
        assertEquals("android-1700000000123-42", org.json.JSONObject(a).getString("client_id"))
    }

    @Test
    fun payloadOmitsClientIdWhenNullAndCapsLength() {
        assertFalse(org.json.JSONObject(AffineSidecarClient.buildPayload("c", "t", null, null)).has("client_id"))
        val long = AffineSidecarClient.buildPayload("c", "t", null, "x".repeat(300))
        assertEquals(128, org.json.JSONObject(long).getString("client_id").length)
    }
}

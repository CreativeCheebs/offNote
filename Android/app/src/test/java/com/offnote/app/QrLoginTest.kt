package com.offnote.app

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QR phone login envelope: `OFFNOTE1:` + base64(config.yaml). The desktop Qt
 * client builds this text into its QR code; decoding here must accept what the
 * desktop shows and reject anything else, without ever echoing the payload.
 */
class QrLoginTest {

    private fun wrap(yaml: String): String =
        QrLogin.PREFIX + Base64.getEncoder().encodeToString(yaml.toByteArray(Charsets.UTF_8))

    @Test
    fun decode_roundTrip() {
        val yaml = "connections:\n  - name: personal\n    type: markdown\n    path: \"notes\"\n\n" +
            "routing:\n  tags: {}\n  default: \"personal\"\n"
        val decoded = QrLogin.decode(wrap(yaml))
        assertTrue(decoded is QrLogin.Decode.Ok)
        assertEquals(yaml, (decoded as QrLogin.Decode.Ok).yaml)
    }

    @Test
    fun decode_v2PairingEnvelope() {
        val yaml = "connections: []\nrouting:\n  tags: {}\n  default: \"\"\n"
        val json = org.json.JSONObject()
            .put("url", "http://192.168.1.20:8091")
            .put("code", "abcdef123456")
            .put("yaml", yaml)
            .toString()
        val decoded = QrLogin.decode(QrLogin.PREFIX_V2 + Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8)))
        assertTrue(decoded is QrLogin.Decode.Ok)
        val ok = decoded as QrLogin.Decode.Ok
        assertEquals("http://192.168.1.20:8091", ok.pairUrl)
        assertEquals("abcdef123456", ok.pairCode)
        assertTrue(ok.yaml.contains("connections:"))
        // v1 payloads carry no pairing.
        val v1 = QrLogin.decode(wrap(yaml)) as QrLogin.Decode.Ok
        assertEquals(null, v1.pairUrl)
        assertEquals(null, v1.pairCode)
    }

    @Test
    fun decode_v2RejectsMissingFields() {
        fun v2(s: String) = QrLogin.decode(QrLogin.PREFIX_V2 + Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8)))
        assertTrue(v2("""{"url":"","code":"x","yaml":"y"}""") is QrLogin.Decode.Error)
        assertTrue(v2("""{"url":"http://h","code":"","yaml":"y"}""") is QrLogin.Decode.Error)
        assertTrue(v2("not json{{") is QrLogin.Decode.Error)
    }

    @Test
    fun decode_rejectsNonOffnoteCodes() {
        assertTrue(QrLogin.decode("https://example.com") is QrLogin.Decode.Error)
        assertTrue(QrLogin.decode("OFFNOTE2:abcd") is QrLogin.Decode.Error)
        assertTrue(QrLogin.decode("") is QrLogin.Decode.Error)
    }

    @Test
    fun decode_rejectsDamagedEncoding() {
        assertTrue(QrLogin.decode("OFFNOTE1:%%%") is QrLogin.Decode.Error)
        assertTrue(QrLogin.decode("OFFNOTE1:") is QrLogin.Decode.Error)
    }

    @Test
    fun decode_rejectsOversizedPayload() {
        val big = QrLogin.PREFIX + "A".repeat(QrLogin.MAX_PAYLOAD_CHARS)
        assertTrue(QrLogin.decode(big) is QrLogin.Decode.Error)
    }

    @Test
    fun decode_errorMessagesNeverEchoPayload() {
        val secret = "s3cret-sidecar-token"
        val bad = listOf(
            QrLogin.decode("OFFNOTE1:%%%"),
            QrLogin.decode("plain text holding $secret"),
            QrLogin.decode(QrLogin.PREFIX + "A".repeat(QrLogin.MAX_PAYLOAD_CHARS)),
        )
        for (result in bad) {
            assertTrue(result is QrLogin.Decode.Error)
            assertTrue(!(result as QrLogin.Decode.Error).message.contains(secret))
        }
    }

    @Test
    fun goldenVector_matchesDesktopContract() {
        // Built from the exact YAML below with base64 (no wrapping); this pins
        // the envelope the Qt client shows so a desktop change breaks loudly.
        val yaml = "shortcuts:\n  toggle_note: \"Alt+Space\"\n  save_note: \"Alt+Enter\"\n\n" +
            "connections: []\n\nrouting:\n  tags: {}\n  default: \"\"\n"
        val text = "OFFNOTE1:c2hvcnRjdXRzOgogIHRvZ2dsZV9ub3RlOiAiQWx0K1NwYWNlIgogIHNhdmVfbm90ZTog" +
            "IkFsdCtFbnRlciIKCmNvbm5lY3Rpb25zOiBbXQoKcm91dGluZzoKICB0YWdzOiB7fQogIGRl" +
            "ZmF1bHQ6ICIiCg=="
        val decoded = QrLogin.decode(text)
        assertTrue(decoded is QrLogin.Decode.Ok)
        assertEquals(yaml, (decoded as QrLogin.Decode.Ok).yaml)
        // And the unwrapped YAML parses through the real config reader.
        val parsed = ConfigStore.parse(yaml)
        assertTrue(parsed.connections.isEmpty())
        assertEquals("", parsed.routing.default ?: "")
    }

    // ----------------------------------------- small sign-in code (v3)

    @Test
    fun decode_signInLink() {
        val d = QrLogin.decode("offnote://signin?server=https%3A%2F%2Fnotes.example.com%3A8443%2F&code=0a1b2c3d4e5f6a7b8c")
        assertEquals(QrLogin.Decode.SignIn("https://notes.example.com:8443", "0a1b2c3d4e5f6a7b8c"), d)
        val http = QrLogin.decode("offnote://signin?code=abc_DEF-12&server=http%3A%2F%2F192.168.1.20%3A8091")
        assertEquals(QrLogin.Decode.SignIn("http://192.168.1.20:8091", "abc_DEF-12"), http)
        // A sub-path base URL is kept.
        val sub = QrLogin.decode("offnote://signin?server=https%3A%2F%2Fh.example%2Foffnote&code=abcdef")
        assertEquals(QrLogin.Decode.SignIn("https://h.example/offnote", "abcdef"), sub)
    }

    @Test
    fun decode_signInRejectsBadLinks() {
        fun bad(text: String) = assertTrue(text, QrLogin.decode(text) is QrLogin.Decode.Error)
        bad("offnote://signin?server=ftp%3A%2F%2Fh.example&code=abcdef")
        bad("offnote://signin?server=javascript%3Aalert(1)&code=abcdef")
        bad("offnote://signin?server=https%3A%2F%2Fuser%3Apw%40h.example&code=abcdef")
        bad("offnote://signin?server=https%3A%2F%2F&code=abcdef")
        bad("offnote://signin?server=&code=abcdef")
        bad("offnote://signin?server=https%3A%2F%2Fh.example&code=abc")
        bad("offnote://signin?server=https%3A%2F%2Fh.example&code=" + "a".repeat(65))
        bad("offnote://signin?server=https%3A%2F%2Fh.example&code=abc%20def")
        bad("offnote://signin?server=https%3A%2F%2Fh.example")
        bad("offnote://signin?server=https%3A%2F%2Fh.example&code=abcdef&code=ghijkl")
        bad("offnote://signin?server=https%3A%2F%2Fh.example%3Fx%3D1&code=abcdef")
        bad("offnote://signin?server=%E0%A4%A&code=abcdef")
    }

    @Test
    fun decode_signInErrorNeverEchoesCode() {
        val d = QrLogin.decode("offnote://signin?server=ftp%3A%2F%2Fh&code=secret123") as QrLogin.Decode.Error
        assertTrue(!d.message.contains("secret123"))
    }
}

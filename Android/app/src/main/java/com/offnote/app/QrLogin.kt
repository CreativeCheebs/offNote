package com.offnote.app

import java.util.Base64

/**
 * QR phone sign-in. Current codes (web or desktop Settings, "Sign in a
 * phone") are small links: `offnote://signin?server=<pct-encoded>&code=<code>`.
 * They carry only the server address and a single-use pairing code; the
 * settings arrive from the account after sign-in.
 *
 * Older codes are still read: `OFFNOTE1:` followed by base64(config.yaml). Scanning it fills the Settings
 * editor, so the user never has to paste YAML by hand. Decoding only unwraps
 * the envelope here; the YAML itself is validated by [ConfigStore.parse], and
 * nothing is saved until the user presses Save.
 */
object QrLogin {
    const val PREFIX = "OFFNOTE1:"
    const val PREFIX_V2 = "OFFNOTE2:"

    /** Desktop refuses to show codes above its own smaller limit; accept a bit more for forward compatibility. */
    const val MAX_PAYLOAD_CHARS = 8192

    const val SIGNIN_PREFIX = "offnote://signin?"
    private val CODE = Regex("^[A-Za-z0-9_-]{6,64}$")

    sealed interface Decode {
        /** Small sign-in code: redeem [code] at [server] (no trailing slash). */
        data class SignIn(val server: String, val code: String) : Decode
        data class Ok(val yaml: String, val pairUrl: String? = null, val pairCode: String? = null) : Decode
        data class Error(val message: String) : Decode
    }

    fun decode(text: String): Decode {
        if (text.startsWith(SIGNIN_PREFIX, ignoreCase = true)) return decodeSignIn(text)
        if (text.startsWith(PREFIX_V2)) return decodeV2(text.removePrefix(PREFIX_V2))
        if (!text.startsWith(PREFIX)) {
            return Decode.Error("This QR code was not made by Offnote.")
        }
        if (text.length > MAX_PAYLOAD_CHARS) {
            return Decode.Error("This QR code holds too much data.")
        }
        val raw = text.removePrefix(PREFIX)
        val bytes = try {
            Base64.getDecoder().decode(raw)
        } catch (e: IllegalArgumentException) {
            return Decode.Error("This QR code is damaged (bad encoding).")
        }
        if (bytes.isEmpty() || bytes.size > ConfigStore.MAX_CONFIG_BYTES) {
            return Decode.Error("This QR code is empty or too large.")
        }
        // Error messages must never echo the payload: tokens live inside it.
        return Decode.Ok(bytes.toString(Charsets.UTF_8))
    }

    /**
     * v2 envelope: base64 JSON {url, code, yaml}. The code is a single-use
     * pairing code redeemed for a per-device token - never a long-lived
     * credential on its own. (org.json is the real one in unit tests.)
     */
    private fun decodeV2(raw: String): Decode {
        if (raw.length > MAX_PAYLOAD_CHARS) {
            return Decode.Error("This QR code holds too much data.")
        }
        val bytes = try {
            Base64.getDecoder().decode(raw)
        } catch (e: IllegalArgumentException) {
            return Decode.Error("This QR code is damaged (bad encoding).")
        }
        return try {
            val root = org.json.JSONObject(bytes.toString(Charsets.UTF_8))
            val yaml = root.optString("yaml", "")
            val url = root.optString("url", "").trim().trimEnd('/')
            val code = root.optString("code", "")
            if (yaml.isBlank() || url.isBlank() || code.isBlank()) {
                Decode.Error("This QR code is missing its settings.")
            } else {
                Decode.Ok(yaml, url, code)
            }
        } catch (e: Exception) {
            Decode.Error("This QR code is damaged (bad encoding).")
        }
    }

    /**
     * `offnote://signin?server=...&code=...`. The server must be a plain
     * http(s) address with a host and no user name or password in it.
     * Messages never echo the code.
     */
    private fun decodeSignIn(text: String): Decode {
        val bad = Decode.Error("This sign-in code is damaged. Make a new one and scan again.")
        if (text.length > 2048) return bad
        val query = text.substring(SIGNIN_PREFIX.length)
        val params = mutableMapOf<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val key = part.substringBefore('=')
            val value = try {
                java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
            } catch (e: IllegalArgumentException) {
                return bad
            }
            // A repeated key is ambiguous: refuse rather than guess.
            if (params.put(key, value) != null) return bad
        }
        val code = params["code"].orEmpty()
        val server = params["server"].orEmpty().trim().trimEnd('/')
        if (!CODE.matches(code)) return bad
        val uri = try {
            java.net.URI(server)
        } catch (e: java.net.URISyntaxException) {
            return bad
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return bad
        if (uri.rawUserInfo != null || uri.host.isNullOrBlank()) return bad
        if (uri.rawQuery != null || uri.rawFragment != null) return bad
        return Decode.SignIn(server, code)
    }
}

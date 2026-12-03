package com.offnote.app

import java.util.Base64

/**
 * QR phone login: the desktop Settings window shows a QR code whose text is
 * `OFFNOTE1:` followed by base64(config.yaml). Scanning it fills the Settings
 * editor, so the user never has to paste YAML by hand. Decoding only unwraps
 * the envelope here; the YAML itself is validated by [ConfigStore.parse], and
 * nothing is saved until the user presses Save.
 */
object QrLogin {
    const val PREFIX = "OFFNOTE1:"
    const val PREFIX_V2 = "OFFNOTE2:"

    /** Desktop refuses to show codes above its own smaller limit; accept a bit more for forward compatibility. */
    const val MAX_PAYLOAD_CHARS = 8192

    sealed interface Decode {
        data class Ok(val yaml: String, val pairUrl: String? = null, val pairCode: String? = null) : Decode
        data class Error(val message: String) : Decode
    }

    fun decode(text: String): Decode {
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
                Decode.Error("This QR code is missing its login or config.")
            } else {
                Decode.Ok(yaml, url, code)
            }
        } catch (e: Exception) {
            Decode.Error("This QR code is damaged (bad encoding).")
        }
    }
}

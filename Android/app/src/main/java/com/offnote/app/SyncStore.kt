package com.offnote.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Sync account: which server, who, and the per-device token. Encrypted at
 * rest like the config. The pull watermark (newest server timestamp seen)
 * lives here too - it is sync state, not note content.
 */
data class SyncAccount(
    val serverUrl: String = "",
    val username: String = "",
    val token: String = "",
    val watermark: String = "",
    /** Last account-settings revision this phone has (0 = not linked yet). */
    val configRevision: Long = 0,
    /** A local Settings save not yet accepted by the server. */
    val configDirty: Boolean = false,
) {
    val signedIn: Boolean get() = serverUrl.isNotBlank() && token.isNotBlank()
}

object SyncStore {
    private const val PREFS_NAME = "offnote_sync"
    private const val KEY_CONFIG_REVISION = "config_revision"
    private const val KEY_CONFIG_DIRTY = "config_dirty"

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        PREFS_NAME,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun load(context: Context): SyncAccount {
        val p = prefs(context)
        return SyncAccount(
            serverUrl = p.getString("server_url", "").orEmpty().trim().trimEnd('/'),
            username = p.getString("username", "").orEmpty(),
            token = p.getString("token", "").orEmpty(),
            watermark = p.getString("watermark", "").orEmpty(),
            configRevision = p.getLong(KEY_CONFIG_REVISION, 0L),
            configDirty = p.getBoolean(KEY_CONFIG_DIRTY, false),
        )
    }

    @Synchronized
    fun save(context: Context, account: SyncAccount) {
        val p = prefs(context)
        val ownerUrl = p.getString("owner_url", "").orEmpty().ifBlank { p.getString("server_url", "").orEmpty() }.trim().trimEnd('/')
        val ownerName = p.getString("owner_username", "").orEmpty().ifBlank { p.getString("username", "").orEmpty() }
        val url = account.serverUrl.trim().trimEnd('/')
        if (ownerUrl.isNotBlank() && (ownerUrl != url || ownerName != account.username)) {
            throw AccountMismatchException()
        }
        val saved = p.edit()
            .putString("server_url", account.serverUrl.trim().trimEnd('/'))
            .putString("username", account.username)
            .putString("token", account.token)
            .putString("watermark", account.watermark)
            .putString("owner_url", url)
            .putString("owner_username", account.username)
            // A new sign-in starts settings sync from scratch.
            .putLong(KEY_CONFIG_REVISION, 0L)
            .putBoolean(KEY_CONFIG_DIRTY, false)
            .commit()
        check(saved) { "Could not save sync account." }
    }

    @Synchronized
    fun saveWatermarkIfCurrent(context: Context, expected: SyncAccount, watermark: String) {
        val current = load(context)
        if (current.token == expected.token && current.serverUrl == expected.serverUrl && current.username == expected.username && current.signedIn) {
            prefs(context).edit().putString("watermark", watermark).commit()
        }
    }

    /** Stores the settings revision, unless the account changed meanwhile. */
    @Synchronized
    fun updateConfigIfCurrent(context: Context, expected: SyncAccount, revision: Long, dirty: Boolean) {
        val current = load(context)
        if (current.token == expected.token && current.serverUrl == expected.serverUrl && current.username == expected.username && current.signedIn) {
            prefs(context).edit().putLong(KEY_CONFIG_REVISION, revision).putBoolean(KEY_CONFIG_DIRTY, dirty).commit()
        }
    }

    @Synchronized
    fun clear(context: Context) {
        val p = prefs(context)
        // Preserve account ownership even after sign-out, because synced rows
        // and their push flags still belong to that account.
        val url = p.getString("owner_url", "").orEmpty().ifBlank { p.getString("server_url", "").orEmpty() }
        val username = p.getString("owner_username", "").orEmpty().ifBlank { p.getString("username", "").orEmpty() }
        p.edit().putString("owner_url", url).putString("owner_username", username).remove("token")
            .remove(KEY_CONFIG_REVISION).remove(KEY_CONFIG_DIRTY).commit()
    }

    class AccountMismatchException : IllegalStateException("This device's notes are already linked to another sync account.")
}

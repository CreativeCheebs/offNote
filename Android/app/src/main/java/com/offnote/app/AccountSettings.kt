package com.offnote.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.Yaml

/**
 * Shared account settings (docs/ACCOUNT-SYNC-V2.md section 1). Only
 * `connections`, `routing` and `transcription` travel with the account;
 * `shortcuts`, `sync`, `version` and any other key stay on this phone.
 * The YAML is never logged or put in a message.
 */
object AccountSettings {
    val SHARED_KEYS = listOf("connections", "routing", "transcription")

    private fun yaml() = Yaml(DumperOptions().apply { defaultFlowStyle = DumperOptions.FlowStyle.BLOCK })

    private fun mapping(text: String): Map<*, *> {
        if (text.isBlank()) return emptyMap<String, Any?>()
        val loaded = yaml().load<Any?>(text) ?: return emptyMap<String, Any?>()
        return loaded as? Map<*, *> ?: throw IllegalArgumentException("Settings must be a YAML mapping.")
    }

    /** The shared sections of a local config as YAML ("" when it has none). */
    fun shared(localYaml: String): String {
        val root = mapping(localYaml)
        val out = LinkedHashMap<String, Any?>()
        SHARED_KEYS.forEach { if (root.containsKey(it)) out[it] = root[it] }
        return if (out.isEmpty()) "" else yaml().dump(out)
    }

    /**
     * True when this phone has settings worth seeding an empty account
     * with. An empty seed would wipe the next device that signs in.
     */
    fun hasShareable(localYaml: String): Boolean {
        val c = ConfigStore.parse(localYaml)
        val t = c.transcription
        return c.connections.isNotEmpty() || c.routing.tags.isNotEmpty() || c.routing.default != null ||
            t.baseUrl != null || t.apiKey != null || t.model != null ||
            t.defaultMode != "ask" || t.audioQuality != "standard"
    }

    /**
     * The local config with its shared sections replaced by the server's.
     * A shared section the server does not send is removed; every other
     * local key is kept as it was.
     */
    fun adopt(localYaml: String, serverYaml: String): String {
        val local = mapping(localYaml)
        val server = mapping(serverYaml)
        val out = LinkedHashMap<Any?, Any?>()
        local.forEach { (k, v) -> if (k?.toString() !in SHARED_KEYS) out[k] = v }
        SHARED_KEYS.forEach { if (server.containsKey(it)) out[it] = server[it] }
        val text = yaml().dump(out)
        // Refuse anything the app could not load back.
        ConfigStore.checkWritable(text)
        return text
    }

    // ------------------------------------------------------------ device

    sealed interface SaveOutcome {
        object Saved : SaveOutcome
        /** The account changed elsewhere; this phone now uses the account's settings. */
        object Replaced : SaveOutcome
        /** Not sent now; the next sync sends it. */
        object Later : SaveOutcome
        /** The account has no settings yet: ask before sharing this phone's. */
        object NeedsConsent : SaveOutcome
    }

    enum class Link {
        /** This phone now uses the account's settings. */
        ADOPTED,
        /** Nothing changed on this phone. */
        UNCHANGED,
        /** The account is empty and this phone has settings: ask before sharing them. */
        ACCOUNT_EMPTY,
    }

    /** Writes adopted settings and runs the same follow-ups as Settings Save. */
    private suspend fun apply(context: Context, serverYaml: String, backup: Boolean) {
        val merged = adopt(ConfigStore.rawYaml(context), serverYaml)
        if (backup) ConfigStore.backupBeforeAccount(context)
        ConfigStore.saveRawYaml(context, merged)
        NoteDatabase.get(context).noteDao().resetFailedTranscriptions()
        TranscribeWorker.enqueue(context)
    }

    /**
     * Right after sign-in: this phone takes the account's settings (its old
     * config is kept in a backup pref). An empty account is never filled
     * here; the caller asks first and calls [share] on yes.
     */
    suspend fun afterSignIn(context: Context, repo: SyncRepository = SyncRepository()): Link = withContext(Dispatchers.IO) {
        val account = SyncStore.load(context)
        if (!account.signedIn) return@withContext Link.UNCHANGED
        val remote = repo.getAccountConfig(account.serverUrl, account.token)
            ?: return@withContext Link.UNCHANGED
        if (remote.revision == 0L) {
            return@withContext if (hasShareable(ConfigStore.rawYaml(context))) Link.ACCOUNT_EMPTY else Link.UNCHANGED
        }
        apply(context, remote.yaml, backup = true)
        SyncStore.updateConfigIfCurrent(context, account, remote.revision, dirty = false)
        Link.ADOPTED
    }

    /** The person agreed to fill the empty account with this phone's settings. */
    suspend fun share(context: Context, repo: SyncRepository = SyncRepository()): SaveOutcome =
        pushLocal(context, 0L, repo, allowSeed = true)

    /**
     * Settings Save while signed in. [baseRevision] is the revision the
     * editor was loaded with, so a change made elsewhere meanwhile is a
     * conflict, never silently overwritten. At revision 0 nothing is sent
     * without [allowSeed]: an empty account is only filled after asking.
     */
    suspend fun pushLocal(
        context: Context,
        baseRevision: Long,
        repo: SyncRepository = SyncRepository(),
        allowSeed: Boolean = false,
    ): SaveOutcome = withContext(Dispatchers.IO) {
        val account = SyncStore.load(context)
        if (!account.signedIn) return@withContext SaveOutcome.Saved
        try {
            if (baseRevision == 0L && !allowSeed) {
                val remote = repo.getAccountConfig(account.serverUrl, account.token)
                    ?: return@withContext SaveOutcome.Saved
                if (remote.revision == 0L) {
                    return@withContext if (hasShareable(ConfigStore.rawYaml(context))) SaveOutcome.NeedsConsent else SaveOutcome.Saved
                }
                apply(context, remote.yaml, backup = true)
                SyncStore.updateConfigIfCurrent(context, account, remote.revision, dirty = false)
                return@withContext SaveOutcome.Replaced
            }
            // Remembered until the server accepts it, so a save made offline
            // still reaches the account on a later sync pass.
            SyncStore.updateConfigIfCurrent(context, account, baseRevision, dirty = true)
            when (val r = repo.putAccountConfig(account.serverUrl, account.token, baseRevision, shared(ConfigStore.rawYaml(context)))) {
                is SyncRepository.PutResult.Saved -> {
                    SyncStore.updateConfigIfCurrent(context, account, r.revision, dirty = false)
                    SaveOutcome.Saved
                }
                is SyncRepository.PutResult.Conflict -> {
                    apply(context, r.current.yaml, backup = baseRevision == 0L)
                    SyncStore.updateConfigIfCurrent(context, account, r.current.revision, dirty = false)
                    SaveOutcome.Replaced
                }
            }
        } catch (e: SyncRepository.NotSupportedException) {
            SyncStore.updateConfigIfCurrent(context, account, baseRevision, dirty = false)
            SaveOutcome.Saved
        } catch (e: Exception) {
            SaveOutcome.Later
        }
    }

    /**
     * One background sync pass: send a save that could not go out earlier,
     * then take any newer account settings. Never fills an empty account
     * (that needs the person's yes). Returns true when this phone's changed.
     */
    suspend fun syncPass(context: Context, account: SyncAccount, repo: SyncRepository = SyncRepository()): Boolean =
        withContext(Dispatchers.IO) {
            val revision = account.configRevision
            // Dirty is only ever set by a Save at a known revision or after
            // the person chose Share, so this PUT is always consented.
            if (account.configDirty) {
                when (val r = repo.putAccountConfig(account.serverUrl, account.token, revision, shared(ConfigStore.rawYaml(context)))) {
                    is SyncRepository.PutResult.Saved -> {
                        SyncStore.updateConfigIfCurrent(context, account, r.revision, dirty = false)
                        return@withContext false
                    }
                    is SyncRepository.PutResult.Conflict -> {
                        apply(context, r.current.yaml, backup = revision == 0L)
                        SyncStore.updateConfigIfCurrent(context, account, r.current.revision, dirty = false)
                        return@withContext true
                    }
                }
            }
            val remote = repo.getAccountConfig(account.serverUrl, account.token, known = revision)
                ?: return@withContext false
            // Revision 0 is an empty account: nothing to take, and never seeded here.
            if (remote.revision == revision || remote.revision == 0L) return@withContext false
            // First adoption on a phone linked before this version: keep a backup.
            apply(context, remote.yaml, backup = revision == 0L)
            SyncStore.updateConfigIfCurrent(context, account, remote.revision, dirty = false)
            true
        }
}

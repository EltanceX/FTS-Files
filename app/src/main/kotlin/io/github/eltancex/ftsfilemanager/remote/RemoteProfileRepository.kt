package io.github.eltancex.ftsfilemanager.remote

import android.content.Context
import io.github.eltancex.ftsfilemanager.settings.SimpleJsonCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Persists user-configured SMB & SFTP server profiles inside the app's ordinary-UID private
 * directory (`filesDir/fts_remote_profiles.json`), encrypting passwords, private keys, and
 * passphrases at rest via [SecretVault] (`AndroidKeyStore` AES-256-GCM on Android).
 */
class RemoteProfileRepository(
    private val storageDir: File,
    private val vault: SecretVault = AndroidKeyStoreSecretVault(),
) {
    private val lock = Any()
    private val profilesFile = File(storageDir, "fts_remote_profiles.json")

    private val _profiles = MutableStateFlow(loadFromDisk())
    val profiles: StateFlow<List<RemoteProfile>> = _profiles.asStateFlow()

    val current: List<RemoteProfile>
        get() = _profiles.value

    fun findById(id: String): RemoteProfile? =
        _profiles.value.firstOrNull { it.id == id }

    fun upsert(profile: RemoteProfile): RemoteProfile {
        synchronized(lock) {
            val list = _profiles.value.toMutableList()
            val idx = list.indexOfFirst { it.id == profile.id }
            if (idx >= 0) {
                list[idx] = profile
            } else {
                list += profile
            }
            _profiles.value = list
            writeAtomic(encodeProfiles(list))
            return profile
        }
    }

    fun delete(profileId: String): Boolean {
        synchronized(lock) {
            val next = _profiles.value.filterNot { it.id == profileId }
            if (next.size == _profiles.value.size) return false
            _profiles.value = next
            writeAtomic(encodeProfiles(next))
            return true
        }
    }

    fun updateTrustedHostKey(profileId: String, fingerprint: String) {
        synchronized(lock) {
            val existing = _profiles.value.firstOrNull { it.id == profileId } ?: return
            if (existing.trustedHostKeyFingerprint == fingerprint) return
            upsert(existing.copy(trustedHostKeyFingerprint = fingerprint))
        }
    }

    private fun loadFromDisk(): List<RemoteProfile> {
        if (!profilesFile.isFile) return emptyList()
        val raw = runCatching { profilesFile.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return emptyList()
        val root = SimpleJsonCodec.decodeObject(raw) ?: return emptyList()
        val arr = root["profiles"] as? List<*> ?: return emptyList()
        return arr.mapNotNull { item -> decodeProfile(item as? Map<*, *>) }
    }

    private fun encodeProfiles(profiles: List<RemoteProfile>): String {
        val payload = mapOf(
            "version" to 1,
            "profiles" to profiles.map(::encodeProfile),
        )
        return SimpleJsonCodec.encode(payload)
    }

    private fun encodeProfile(p: RemoteProfile): Map<String, Any?> = LinkedHashMap<String, Any?>().apply {
        put("id", p.id)
        put("name", p.name)
        put("protocol", p.protocol.key)
        put("host", p.host)
        put("port", p.port)
        put("shareName", p.shareName)
        put("initialPath", p.initialPath)
        put("authMode", p.authMode.key)
        put("username", p.username)
        put("domain", p.domain)
        put("passwordEnc", vault.encrypt(p.password))
        put("privateKeyEnc", vault.encrypt(p.privateKeyPem))
        put("passphraseEnc", vault.encrypt(p.privateKeyPassphrase))
        put("trustedHostKeyFingerprint", p.trustedHostKeyFingerprint)
        put("ftpsMode", p.ftpsMode.key)
        put("ftpPassiveMode", p.ftpPassiveMode)
    }

    private fun decodeProfile(obj: Map<*, *>?): RemoteProfile? {
        if (obj == null) return null
        val id = (obj["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val host = (obj["host"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val protocol = RemoteProtocol.fromKey(obj["protocol"] as? String)
        val port = (obj["port"] as? Number)?.toInt()?.takeIf { it in 1..65535 } ?: protocol.defaultPort
        val name = (obj["name"] as? String)?.trim().orEmpty()
        val shareName = (obj["shareName"] as? String)?.trim().orEmpty()
        val initialPath = (obj["initialPath"] as? String)?.trim().orEmpty().ifEmpty { "/" }
        val authMode = RemoteAuthMode.fromKey(obj["authMode"] as? String)
        val username = (obj["username"] as? String)?.trim().orEmpty()
        val domain = (obj["domain"] as? String)?.trim().orEmpty()
        val password = vault.decrypt((obj["passwordEnc"] as? String).orEmpty())
        val privateKeyPem = vault.decrypt((obj["privateKeyEnc"] as? String).orEmpty())
        val passphrase = vault.decrypt((obj["passphraseEnc"] as? String).orEmpty())
        val fingerprint = (obj["trustedHostKeyFingerprint"] as? String)?.trim().orEmpty()
        val ftpsMode = FtpsMode.fromKey(obj["ftpsMode"] as? String)
        val ftpPassiveMode = (obj["ftpPassiveMode"] as? Boolean) ?: true
        return RemoteProfile(
            id = id,
            name = name,
            protocol = protocol,
            host = host,
            port = port,
            shareName = shareName,
            initialPath = initialPath,
            authMode = authMode,
            username = username,
            domain = domain,
            password = password,
            privateKeyPem = privateKeyPem,
            privateKeyPassphrase = passphrase,
            trustedHostKeyFingerprint = fingerprint,
            ftpsMode = ftpsMode,
            ftpPassiveMode = ftpPassiveMode,
        )
    }

    private fun writeAtomic(content: String) {
        runCatching {
            storageDir.mkdirs()
            val tmp = File(storageDir, "${profilesFile.name}.tmp")
            tmp.writeText(content, StandardCharsets.UTF_8)
            if (profilesFile.exists() && !tmp.renameTo(profilesFile)) {
                profilesFile.writeText(content, StandardCharsets.UTF_8)
                tmp.delete()
            } else if (!profilesFile.exists() && !tmp.renameTo(profilesFile)) {
                profilesFile.writeText(content, StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        @Volatile
        private var sharedInstance: RemoteProfileRepository? = null

        fun getShared(context: Context): RemoteProfileRepository {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: RemoteProfileRepository(context.applicationContext.filesDir).also {
                    sharedInstance = it
                }
            }
        }
    }
}

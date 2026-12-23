package dev.pfongkye.ideas.profile

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

sealed interface ProfileLoad {
    /** No profile saved yet. */
    data object Empty : ProfileLoad

    data class Loaded(val profile: Profile) : ProfileLoad

    /** The file exists but cannot be read. It is left untouched on disk. [reason] never holds profile values. */
    data class Unreadable(val reason: Reason) : ProfileLoad

    enum class Reason { DECRYPT_FAILED, MALFORMED, NEWER_VERSION }
}

@Serializable
private data class Envelope(val version: Int = 1, val profile: Profile = Profile.EMPTY)

/**
 * The encrypted profile, one file `profile.enc` in [dir] (`noBackupFilesDir/profile`). It is outside Room and not
 * in the backup allow-list, so it is never exported or restored. The plain text is versioned JSON; a newer app
 * reads older versions, and a file from a newer app is reported, never overwritten silently.
 *
 * Before each write the previous file is copied to `profile.enc.bak`. Nothing here logs or exposes values.
 */
class ProfileStore(private val dir: File, private val crypto: ProfileCrypto) {
    private val file get() = File(dir, FILE_NAME)
    private val backup get() = File(dir, BACKUP_NAME)

    @Synchronized
    fun load(): ProfileLoad = read(file)

    /** Reads the `.bak` copy kept before the last write. Use it when [load] reports [ProfileLoad.Unreadable]. */
    @Synchronized
    fun loadBackup(): ProfileLoad = read(backup)

    /** True when the `.bak` copy exists and can be read. */
    @Synchronized
    fun hasReadableBackup(): Boolean = read(backup) is ProfileLoad.Loaded

    /** Puts the readable `.bak` copy in place of the current file. The unreadable file is kept as `.unreadable`. False when there is nothing to restore. */
    @Synchronized
    fun restoreBackup(): Boolean {
        if (read(backup) !is ProfileLoad.Loaded) return false
        if (file.exists()) file.copyTo(File(dir, "$FILE_NAME.unreadable"), overwrite = true)
        backup.copyTo(file, overwrite = true)
        return true
    }

    /** Replaces the profile. Writes a temporary file first, so a crash leaves the previous file intact. */
    @Synchronized
    fun save(profile: Profile) {
        dir.mkdirs()
        val plain = JSON.encodeToString(Envelope.serializer(), Envelope(CURRENT_VERSION, profile)).toByteArray(Charsets.UTF_8)
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeBytes(crypto.encrypt(plain))
        // Only a copy that can be read replaces the previous safety copy: an unreadable file must not erase the good one.
        if (file.exists() && read(file) is ProfileLoad.Loaded) file.copyTo(backup, overwrite = true)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    /** Deletes the profile and its copies. */
    @Synchronized
    fun deleteAll() {
        file.delete()
        backup.delete()
        File(dir, "$FILE_NAME.unreadable").delete()
        File(dir, "$FILE_NAME.tmp").delete()
    }

    fun exists(): Boolean = file.exists()

    private fun read(source: File): ProfileLoad {
        if (!source.exists()) return ProfileLoad.Empty
        val plain = try {
            crypto.decrypt(source.readBytes())
        } catch (_: Exception) {
            return ProfileLoad.Unreadable(ProfileLoad.Reason.DECRYPT_FAILED)
        }
        val envelope = try {
            JSON.decodeFromString(Envelope.serializer(), String(plain, Charsets.UTF_8))
        } catch (_: Exception) {
            return ProfileLoad.Unreadable(ProfileLoad.Reason.MALFORMED)
        }
        if (envelope.version > CURRENT_VERSION) return ProfileLoad.Unreadable(ProfileLoad.Reason.NEWER_VERSION)
        return ProfileLoad.Loaded(envelope.profile)
    }

    companion object {
        /** Folder name under noBackupFilesDir. A sibling of `pdf`, so the backup never copies it. */
        const val FOLDER = "profile"
        const val FILE_NAME = "profile.enc"
        const val BACKUP_NAME = "profile.enc.bak"
        const val CURRENT_VERSION = 1

        private val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }
    }
}

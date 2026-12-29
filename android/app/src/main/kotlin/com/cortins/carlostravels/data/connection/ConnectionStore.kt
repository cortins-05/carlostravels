package com.cortins.carlostravels.data.connection

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.cortins.carlostravels.data.sync.Problem
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Kind { LOCAL, DRIVE, SERVER }

/** A wizard left halfway, so that it opens where it was. Codes and tokens are never here. */
data class WizardProgress(val kind: Kind, val step: Int, val address: String = "", val haveProject: Boolean = false)

/** Everything about the connection that is not secret. Each phone's own; never synchronised. */
class ConnectionStore(context: Context) {
    private val prefs = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

    var kind: Kind
        get() = prefs.getString(KIND, null)?.let { name -> Kind.entries.firstOrNull { it.name == name } } ?: Kind.LOCAL
        private set(value) = prefs.edit(commit = true) { putString(KIND, value.name) }

    val server: String? get() = prefs.getString(SERVER, null)

    /** The family the connection was made for. */
    val familyId: String? get() = prefs.getString(FAMILY, null)

    var account: String?
        get() = prefs.getString(ACCOUNT, null)
        set(value) = prefs.edit { putString(ACCOUNT, value) }

    /** The iOS client of a family's Google project; it goes in the invitations. */
    fun iosClientId(familyId: String): String? = prefs.getString("$IOS_CLIENT:$familyId", null)

    fun setIosClientId(familyId: String, value: String) = prefs.edit { putString("$IOS_CLIENT:$familyId", value) }

    /** Switches in one write, so that a process death leaves either the old or the new. */
    fun use(kind: Kind, familyId: String?, server: String? = null) = prefs.edit(commit = true) {
        putString(KIND, kind.name).putString(FAMILY, familyId).putString(SERVER, server)
        remove(LAST_SYNC).remove(PROBLEM).remove(USED).remove(QUOTA).remove(UPDATE)
    }

    var wifiOnly: Boolean
        get() = prefs.getBoolean(WIFI_ONLY, true)
        set(value) = prefs.edit { putBoolean(WIFI_ONLY, value) }

    var lastSync: Long?
        get() = prefs.getLong(LAST_SYNC, 0).takeIf { it > 0 }
        set(value) = prefs.edit { if (value == null) remove(LAST_SYNC) else putLong(LAST_SYNC, value) }

    var problem: Problem?
        get() = prefs.getString(PROBLEM, null)?.let { name -> Problem.entries.firstOrNull { it.name == name } }
        set(value) = prefs.edit { putString(PROBLEM, value?.name) }

    var needsUpdate: Boolean
        get() = prefs.getBoolean(UPDATE, false)
        set(value) = prefs.edit { putBoolean(UPDATE, value) }

    var used: Long?
        get() = prefs.getLong(USED, -1).takeIf { it >= 0 }
        set(value) = prefs.edit { if (value == null) remove(USED) else putLong(USED, value) }

    var quota: Long?
        get() = prefs.getLong(QUOTA, -1).takeIf { it >= 0 }
        set(value) = prefs.edit { if (value == null) remove(QUOTA) else putLong(QUOTA, value) }

    var wizard: WizardProgress?
        get() {
            val kind = Kind.entries.firstOrNull { it.name == prefs.getString(WIZARD, null) } ?: return null
            return WizardProgress(
                kind, prefs.getInt(WIZARD_STEP, 0), prefs.getString(WIZARD_ADDRESS, "").orEmpty(),
                prefs.getBoolean(WIZARD_PROJECT, false),
            )
        }
        set(value) = prefs.edit {
            putString(WIZARD, value?.kind?.name)
            putInt(WIZARD_STEP, value?.step ?: 0)
            putString(WIZARD_ADDRESS, value?.address)
            putBoolean(WIZARD_PROJECT, value?.haveProject == true)
        }

    private companion object {
        const val IOS_CLIENT = "iosClient"
        const val KIND = "kind"
        const val SERVER = "server"
        const val FAMILY = "familyId"
        const val ACCOUNT = "account"
        const val WIFI_ONLY = "originalsOnWifiOnly"
        const val LAST_SYNC = "lastSync"
        const val PROBLEM = "problem"
        const val UPDATE = "needsUpdate"
        const val USED = "used"
        const val QUOTA = "quota"
        const val WIZARD = "wizard"
        const val WIZARD_STEP = "wizardStep"
        const val WIZARD_ADDRESS = "wizardAddress"
        const val WIZARD_PROJECT = "wizardHaveProject"
    }
}

interface SecretStore {
    fun read(name: String): String?

    fun write(name: String, value: String?)
}

/**
 * Secrets encrypted with an AES key that never leaves Android Keystore. The file is excluded
 * from backups like everything else in the app.
 */
class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keystore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    /** Null also when the key is gone or the value was damaged: the phone pairs again. */
    override fun read(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun write(name: String, value: String?) {
        if (value == null) {
            prefs.edit(commit = true) { remove(name) }
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(value.toByteArray())
        prefs.edit(commit = true) { putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)) }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "carlos-connection"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

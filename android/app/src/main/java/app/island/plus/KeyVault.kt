package app.island.plus

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only save() creates a Keystore entry. An unreadable credential never enables network use. */
class KeyVault(context: Context, provider: AiProvider = AiProvider.BAILIAN) {
    private val name = provider.name.lowercase()
    private val alias = "app.island.plus.$name.v1"
    private val file = File(context.noBackupFilesDir, "$name-v1.bin")
    private val pending = File(context.noBackupFilesDir, "$name-v1.tmp")

    fun load(): String? = synchronized(lock) {
        try {
            if (!file.isFile || file.length() <= IV_BYTES + TAG_BITS / 8) return@synchronized null
            val key = store().getKey(alias, null) as? SecretKey ?: return@synchronized null
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            val plaintext = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
            try {
                plaintext.toString(Charsets.UTF_8).takeIf { it.isNotBlank() }
            } finally {
                plaintext.fill(0)
            }
        } catch (_: Exception) {
            // A missing key, invalid authentication tag or unavailable Keystore requires re-entry.
            null
        }
    }

    fun save(key: String) = synchronized(lock) {
        require(key.isNotBlank()) { "请输入有效的密钥" }
        try {
            val secret = store().getKey(alias, null) as? SecretKey ?: generateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            // Android Keystore supplies a fresh random IV for every encryption.
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            val iv = cipher.iv
            check(iv.size == IV_BYTES)
            val plaintext = key.toByteArray(Charsets.UTF_8)
            val ciphertext = try {
                cipher.doFinal(plaintext)
            } finally {
                plaintext.fill(0)
            }
            pending.outputStream().use {
                it.write(iv)
                it.write(ciphertext)
                it.fd.sync()
            }
            Os.rename(pending.path, file.path)
        } catch (_: Exception) {
            throw IllegalStateException("本机加密保存失败，请重新设置密钥")
        } finally {
            pending.delete()
        }
    }

    fun clear() = synchronized(lock) {
        try {
            try {
                val store = store()
                if (store.containsAlias(alias)) store.deleteEntry(alias)
            } finally {
                val removed = !file.exists() || file.delete()
                val discarded = !pending.exists() || pending.delete()
                check(removed && discarded)
            }
        } catch (_: Exception) {
            throw IllegalStateException("未能完全清除本机密钥，请重试")
        }
    }

    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        val lock = Any()
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

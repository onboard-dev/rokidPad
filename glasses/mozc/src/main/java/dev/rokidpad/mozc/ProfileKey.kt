package dev.rokidpad.mozc

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The key Mozc encrypts its learned history with. This build of Mozc asks for one and saves
 * nothing without it. It is kept in a file sealed with a key of the Android Keystore.
 */
internal object ProfileKey {
    private const val ALIAS = "mozc_profile"
    private const val SIZE = 32 // what Mozc demands
    private const val IV = 12

    fun get(context: Context, profile: File): ByteArray {
        val file = File(context.filesDir, "mozc_profile_key")
        if (file.isFile) runCatching { return open(file.readBytes()) }
        // None yet, or the Keystore lost its key: what was learned under the old one is unreadable.
        profile.listFiles()?.forEach { it.delete() }
        val key = ByteArray(SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, sealingKey()) }
        file.writeBytes(cipher.iv + cipher.doFinal(key))
        return key
    }

    private fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.DECRYPT_MODE, sealingKey(), GCMParameterSpec(128, sealed, 0, IV))
        return cipher.doFinal(sealed, IV, sealed.size - IV).also { check(it.size == SIZE) }
    }

    private fun sealingKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, purposes).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private const val MODE = "AES/GCM/NoPadding"
}

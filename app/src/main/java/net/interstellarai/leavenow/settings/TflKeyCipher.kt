package net.interstellarai.leavenow.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The phone could not encrypt or decrypt the TfL key. */
class TflKeyCipherException(cause: Exception) : Exception(cause)

/** Encrypts the TfL key for storage, as the IV followed by the ciphertext and its tag. */
class TflKeyCipher(private val secretKey: () -> SecretKey) {
    fun encrypt(key: TflKey): ByteArray = orCipherException {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.iv + cipher.doFinal(key.value.encodeToByteArray())
    }

    fun decrypt(stored: ByteArray): TflKey = orCipherException {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES))
        TflKey(cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES).decodeToString())
    }

    private inline fun <T> orCipherException(block: () -> T): T = try {
        block()
    } catch (e: GeneralSecurityException) {
        throw TflKeyCipherException(e)
    } catch (e: ProviderException) { // Unchecked, and how Android Keystore reports most of its own failures.
        throw TflKeyCipherException(e)
    } catch (e: IOException) {
        throw TflKeyCipherException(e)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

val keystoreTflKeyCipher = TflKeyCipher(::keystoreSecretKey)

private const val KEYSTORE = "AndroidKeyStore"
private const val ALIAS = "tfl_key"

/** Synchronized because creating the key twice would replace the first, and lose what it encrypted. */
@Synchronized
private fun keystoreSecretKey(): SecretKey {
    val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keystore.getKey(ALIAS, null) as SecretKey?)?.let { return it }
    val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
        init(
            KeyGenParameterSpec.Builder(ALIAS, purposes)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }
}

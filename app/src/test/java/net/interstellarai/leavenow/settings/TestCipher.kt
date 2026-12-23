package net.interstellarai.leavenow.settings

import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Stands in for a key in Android Keystore, which exists only on a device. */
fun testSecretKey(): SecretKey = KeyGenerator.getInstance("AES").run {
    init(256)
    generateKey()
}

fun testCipher(): TflKeyCipher {
    val secretKey = testSecretKey()
    return TflKeyCipher { secretKey }
}

package net.interstellarai.leavenow.stops

import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.io.File

/** Stands in for SQLCipher, whose native library loads only on Android. */
object CopyWithoutEncrypting : DatabaseEncryption {
    override fun copyEncrypted(plain: File, encrypted: File, key: ByteArray) {
        plain.copyTo(encrypted)
    }

    override fun openHelperFactory(key: ByteArray) = FrameworkSQLiteOpenHelperFactory()
}

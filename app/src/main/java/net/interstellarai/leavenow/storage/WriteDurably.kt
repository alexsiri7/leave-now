package net.interstellarai.leavenow.storage

import android.util.AtomicFile
import androidx.core.util.tryWrite
import java.io.IOException

/**
 * Replaces the content, and returns only once it would survive a power cut.
 *
 * @throws IOException also for a failed sync or rename, which [AtomicFile] itself only logs.
 */
fun AtomicFile.writeDurably(content: ByteArray) {
    tryWrite {
        it.write(content)
        it.fd.sync()
    }
    if (!readFully().contentEquals(content)) throw IOException("${baseFile.name} was not written")
}

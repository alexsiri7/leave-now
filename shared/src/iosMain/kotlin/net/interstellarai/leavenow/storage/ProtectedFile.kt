package net.interstellarai.leavenow.storage

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToURL

private const val DIRECTORY = "private"

/**
 * A file of the app that the iPhone encrypts, with a key that is there from the first time the phone is unlocked after
 * a restart. It stays out of backups.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class ProtectedFile(private val name: String) : SmallFile {
    private val files get() = NSFileManager.defaultManager

    private val NSURL.directory get() = URLByAppendingPathComponent(DIRECTORY, isDirectory = true)
    private val NSURL.file get() = directory?.URLByAppendingPathComponent(name)

    private fun location(): NSURL {
        val support = orStorageException { error ->
            files.URLForDirectory(NSApplicationSupportDirectory, NSUserDomainMask, null, create = true, error)
        }
        val directory = support.directory ?: throw StorageException(Exception("No place for $name"))
        orStorageException { error ->
            files.createDirectoryAtURL(directory, withIntermediateDirectories = true, attributes = null, error).takeIf { it }
        }
        // Of all that is in it. Before anything is written, so that a write either succeeds or changes nothing.
        orStorageException { error -> directory.setResourceValue(true, NSURLIsExcludedFromBackupKey, error).takeIf { it } }
        return support.file ?: throw StorageException(Exception("No place for $name"))
    }

    /** Without making the directory, which can fail. */
    override fun exists(): Boolean {
        val support = files.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL
        return support?.file.exists
    }

    private val NSURL?.exists get() = this?.path?.let(files::fileExistsAtPath) == true

    override fun read(): String? {
        // Throws when it cannot be reached, so that this is not taken for nothing stored.
        val location = location()
        if (!location.exists) return null
        val data = orStorageException { error -> NSData.dataWithContentsOfURL(location, 0u, error) }
        return NSString.create(data, NSUTF8StringEncoding)?.toString()
            ?: throw StorageException(Exception("$name is no text"))
    }

    override fun write(text: String) {
        val location = location()
        val data = NSString.create(string = text).dataUsingEncoding(NSUTF8StringEncoding)
            ?: throw StorageException(Exception("$name cannot be written as text"))
        val options = NSDataWritingAtomic or NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
        orStorageException { error -> data.writeToURL(location, options, error).takeIf { it } }
    }

    override fun delete() {
        val location = location()
        if (location.exists) orStorageException { error -> files.removeItemAtURL(location, error).takeIf { it } }
    }

    /** [ask] returns null when it fails. */
    private fun <T : Any> orStorageException(
        ask: (CPointer<ObjCObjectVar<NSError?>>) -> T?,
    ): T = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        // Without its description, which could hold what is stored.
        ask(error.ptr) ?: throw StorageException(Exception("$name: ${error.value?.domain} ${error.value?.code}"))
    }
}

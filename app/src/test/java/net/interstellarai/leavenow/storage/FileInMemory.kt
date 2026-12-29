package net.interstellarai.leavenow.storage

class FileInMemory(var content: String? = null) : SmallFile {
    var isBroken = false

    override fun exists() = content != null

    override fun read(): String? = orBroken { content }

    override fun write(text: String) = orBroken { content = text }

    override fun delete() = orBroken { content = null }

    private fun <T> orBroken(use: () -> T): T = if (isBroken) throw StorageException(Exception("test")) else use()
}

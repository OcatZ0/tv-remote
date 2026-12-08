package io.github.muntashirakon.adb

// Lives in libadb's package because sendPacket is package-private.
// AdbStream.write waits for the TV's OKAY after every packet, so each key or touchpad move costs a full Wi-Fi
// round trip. adbd queues packets that arrive early, so send without waiting, as dadb did.
private val connectionField = AdbStream::class.java.getDeclaredField("mAdbConnection").apply { isAccessible = true }
private val localIdField = AdbStream::class.java.getDeclaredField("mLocalId").apply { isAccessible = true }
private val remoteIdField = AdbStream::class.java.getDeclaredField("mRemoteId").apply { isAccessible = true }

fun AdbStream.writeNoWait(data: ByteArray) {
    if (isClosed) throw java.io.IOException("Stream closed")
    val connection = connectionField.get(this) as AdbConnection
    val local = localIdField.getInt(this)
    val remote = remoteIdField.getInt(this)
    val max = connection.maxData
    var offset = 0
    while (offset < data.size) {
        val n = minOf(max, data.size - offset)
        connection.sendPacket(AdbProtocol.generateWrite(local, remote, data, offset, n))
        offset += n
    }
}

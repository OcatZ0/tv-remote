package id.imperium.tvremote

import dadb.AdbKeyPair
import dadb.AdbStream
import dadb.Dadb
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val SERVER_PATH = "/data/local/tmp/tvremote-server.jar"
private const val SOCKET = "localabstract:tvremote"
private const val SERVER_VERSION = 7 // must match Server.VERSION; a different hello means an outdated server to replace
private const val TEXT = 2
private const val BRIGHTNESS = 3
private const val GET_BRIGHTNESS = 4
private const val MOUSE = 5
private const val AUTH_TIMEOUT_SECONDS = 45L
// The Hisilicon picture API (projector lamp brightness) only links when loaded from the boot classpath.
private const val HITV_ENV = "[ -f /system/framework/HitvShare.jar ] && export BOOTCLASSPATH=\$BOOTCLASSPATH:/system/framework/HitvShare.jar;"

// One ADB connection and one socket to the on-device server, kept open for the app's lifetime,
// so a key press is a 9-byte write instead of a new adb shell + JVM spawn (~0.5-1.5 s on the projector).
class RemoteClient(private val filesDir: File, private val serverJar: () -> ByteArray) {
    private val writer = Executors.newSingleThreadExecutor()
    // One entry per message in flight; the server acks in order, so the head always matches the next ack byte.
    private class Pending(val sentAt: Long, val onReply: ((Int) -> Unit)?)
    private val pending = ConcurrentLinkedQueue<Pending>()
    @Volatile private var dadb: Dadb? = null
    @Volatile private var stream: AdbStream? = null

    var onLatency: (Long) -> Unit = {}
    var onDisconnect: (Throwable) -> Unit = {}

    val isConnected get() = stream != null

    /** Blocking: run off the main thread. The first run after a projector reboot takes ~5 s to start the server. */
    fun connect(host: String, port: Int) {
        close()
        val d = Dadb.create(host, port, keyPair())
        dadb = d
        awaitAuth(d)
        val s = openControl(d) ?: run {
            startServer(d)
            waitForServer(d)
        }
        stream = s
        pending.clear()
        Thread({ readAcks(s) }, "tvremote-acks").start()
    }

    fun key(action: Int, keyCode: Int, repeat: Int = 0) = send { it.writeByte(action).writeInt(keyCode).writeInt(repeat) }

    fun text(value: String) {
        val bytes = value.toByteArray()
        if (bytes.isNotEmpty()) send { it.writeByte(TEXT).writeInt(bytes.size).write(bytes) }
    }

    /** Moves the projector's mouse pointer; moves beyond one report's signed byte are split. */
    fun mouse(buttons: Int, dx: Int, dy: Int, wheel: Int = 0) {
        var x = dx
        var y = dy
        var w = wheel.coerceIn(-127, 127)
        do {
            val sx = x.coerceIn(-127, 127)
            val sy = y.coerceIn(-127, 127)
            val sw = w
            send { it.writeByte(MOUSE).writeByte(buttons).writeByte(sx).writeByte(sy).writeByte(sw) }
            x -= sx
            y -= sy
            w = 0
        } while (x != 0 || y != 0)
    }

    fun setBrightness(value: Int) = send { it.writeByte(BRIGHTNESS).writeInt(value) }

    fun readBrightness(onValue: (Int?) -> Unit) = send(onReply = { onValue(it.takeIf { v -> v in 0..100 }) }) { it.writeByte(GET_BRIGHTNESS) }

    /** One JVM run on the projector for all given components; each output line is "component, tab, label, tab, base64 png". */
    fun appInfo(components: List<String>): String =
        shell("CLASSPATH=$SERVER_PATH app_process / Server icons " + components.joinToString(" ") { "'$it'" })

    /** Blocking: for actions where ~0.3-1 s is fine (launch app, power, stats). Reuses the open ADB connection. */
    fun shell(command: String): String = (dadb ?: throw IOException("Belum terhubung")).shell(command).allOutput

    fun pull(remote: String, local: File) = (dadb ?: throw IOException("Belum terhubung")).pull(local, remote)

    fun push(local: File, remote: String) = (dadb ?: throw IOException("Belum terhubung")).push(local, remote)

    fun close() {
        runCatching { stream?.close() }
        runCatching { dadb?.close() }
        stream = null
        dadb = null
    }

    private fun send(onReply: ((Int) -> Unit)? = null, write: (okio.BufferedSink) -> Unit) = writer.execute {
        val s = stream ?: return@execute
        try {
            pending.add(Pending(System.nanoTime(), onReply))
            write(s.sink)
            s.sink.flush()
        } catch (e: IOException) {
            drop(e)
        }
    }

    private fun readAcks(s: AdbStream) {
        try {
            while (true) {
                val reply = s.source.readByte().toInt() and 0xFF
                val p = pending.poll() ?: continue
                onLatency((System.nanoTime() - p.sentAt) / 1_000_000)
                p.onReply?.invoke(reply)
            }
        } catch (e: Exception) {
            if (stream === s) drop(e)
        }
    }

    private fun drop(e: Throwable) {
        close()
        onDisconnect(e)
    }

    // dadb waits forever while the TV's "Allow USB debugging?" prompt is open or was declined, so give up and say why.
    private fun awaitAuth(d: Dadb) {
        val ex = Executors.newSingleThreadExecutor()
        val probe = ex.submit<String> { d.shell("echo").allOutput }
        ex.shutdown()
        try {
            probe.get(AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            close()
            throw IOException("izin ADB belum disetujui di TV. Pilih Allow di TV, lalu hubungkan lagi")
        } catch (e: java.util.concurrent.ExecutionException) {
            close()
            throw e.cause ?: e
        }
    }

    private fun keyPair(): AdbKeyPair {
        val priv = File(filesDir, "adbkey")
        val pub = File(filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        return AdbKeyPair.read(priv, pub)
    }

    // Waits for the hello byte: EOF means no server, a timeout or wrong version means a stale server to replace.
    private fun openControl(d: Dadb): AdbStream? {
        val s = try { d.open(SOCKET) } catch (e: Exception) { return null }
        val hello = Executors.newSingleThreadExecutor().let { ex ->
            ex.submit<Int> { s.source.readByte().toInt() }.also { ex.shutdown() }
        }
        return try {
            check(hello.get(2, TimeUnit.SECONDS) == SERVER_VERSION)
            s
        } catch (e: Exception) {
            runCatching { s.close() }
            null
        }
    }

    private fun startServer(d: Dadb) {
        val local = File(filesDir, "tvremote-server.jar").apply { writeBytes(serverJar()) }
        d.push(local, SERVER_PATH)
        // adbd runs shell with umask 0, so pushed and redirected files would be writable by every app; the jar later runs as shell.
        d.shell("chmod 644 $SERVER_PATH")
        // A stale server still holds the socket name, so kill it first.
        // Separate shell call, and [s] in the pattern, so pkill never matches the shell that runs it.
        d.shell("pkill -f 'app_proces[s] / Server'")
        d.shell("umask 022; $HITV_ENV CLASSPATH=$SERVER_PATH nohup app_process / Server > /data/local/tmp/tvremote.log 2>&1 &")
    }

    private fun waitForServer(d: Dadb): AdbStream {
        repeat(40) {
            openControl(d)?.let { return it }
            Thread.sleep(500)
        }
        throw IOException("Server tidak menyala di proyektor dalam 20 detik")
    }
}

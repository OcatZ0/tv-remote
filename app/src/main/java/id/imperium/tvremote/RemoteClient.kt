package id.imperium.tvremote

import android.content.res.Resources
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import android.util.Base64
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.writeNoWait
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Date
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
class RemoteClient(private val res: Resources, private val filesDir: File, private val serverJar: () -> ByteArray) {
    private val writer = Executors.newSingleThreadExecutor()
    // One entry per message in flight; the server acks in order, so the head always matches the next ack byte.
    private class Pending(val sentAt: Long, val onReply: ((Int) -> Unit)?)
    private val pending = ConcurrentLinkedQueue<Pending>()
    @Volatile private var adb: Adb? = null
    @Volatile private var stream: AdbStream? = null
    private val packet = java.io.ByteArrayOutputStream()
    private val packetData = DataOutputStream(packet)
    private val moveLock = Any()
    private var moveX = 0
    private var moveY = 0
    private var moveQueued = false
    private val identity by lazy { loadIdentity() }

    var onLatency: (Long) -> Unit = {}
    var onDisconnect: (Throwable) -> Unit = {}

    val isConnected get() = stream != null

    /** Blocking: run off the main thread. The first run after a projector reboot takes ~5 s to start the server. */
    fun connect(host: String, port: Int) {
        close()
        val d = Adb(identity.first, identity.second)
        adb = d
        // The TV holds the connection open while its "Allow USB debugging?" prompt is unanswered or declined.
        val ok = try {
            d.connect(host, port)
        } catch (e: InterruptedException) {
            false
        } catch (e: Exception) {
            close()
            throw e
        }
        if (!ok) {
            close()
            throw IOException(res.getString(R.string.adb_not_authorized))
        }
        val s = openControl(d) ?: run {
            startServer(d)
            waitForServer(d)
        }
        stream = s
        pending.clear()
        Thread({ readAcks(s) }, "tvremote-acks").start()
    }

    /** Blocking. Android 11+ wireless debugging: trusts this phone once, using the code the TV shows. */
    fun pair(host: String, port: Int, code: String) {
        // Pairing needs Conscrypt's exportKeyingMaterial, which the platform hides from apps.
        if (android.os.Build.VERSION.SDK_INT >= 28) org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Lcom/android/org/conscrypt/")
        Adb(identity.first, identity.second).use { if (!it.pair(host, port, code)) throw IOException(res.getString(R.string.pairing_failed)) }
    }

    fun key(action: Int, keyCode: Int, repeat: Int = 0) = send { it.writeByte(action); it.writeInt(keyCode); it.writeInt(repeat) }

    fun text(value: String) {
        val bytes = value.toByteArray()
        if (bytes.isNotEmpty()) send { it.writeByte(TEXT); it.writeInt(bytes.size); it.write(bytes) }
    }

    /** Moves the projector's mouse pointer. Moves made while one is still queued merge into it, so a slow link never builds a backlog. */
    fun mouse(buttons: Int, dx: Int, dy: Int, wheel: Int = 0) {
        val queuedAt = System.nanoTime()
        if (buttons != 0 || wheel != 0 || (dx == 0 && dy == 0)) {
            writer.execute { mouseReport(queuedAt, buttons, dx, dy, wheel) }
            return
        }
        synchronized(moveLock) {
            moveX += dx
            moveY += dy
            if (moveQueued) return
            moveQueued = true
        }
        writer.execute {
            val (x, y) = synchronized(moveLock) { moveQueued = false; (moveX to moveY).also { moveX = 0; moveY = 0 } }
            mouseReport(queuedAt, 0, x, y, 0)
        }
    }

    // Writer thread only; moves beyond one report's signed byte are split.
    private fun mouseReport(queuedAt: Long, buttons: Int, dx: Int, dy: Int, wheel: Int) {
        var x = dx
        var y = dy
        var w = wheel.coerceIn(-127, 127)
        do {
            val sx = x.coerceIn(-127, 127)
            val sy = y.coerceIn(-127, 127)
            val sw = w
            sendNow(queuedAt, null) { it.writeByte(MOUSE); it.writeByte(buttons); it.writeByte(sx); it.writeByte(sy); it.writeByte(sw) }
            x -= sx
            y -= sy
            w = 0
        } while (x != 0 || y != 0)
    }

    fun setBrightness(value: Int) = send { it.writeByte(BRIGHTNESS); it.writeInt(value) }

    fun readBrightness(onValue: (Int?) -> Unit) = send(onReply = { onValue(it.takeIf { v -> v in 0..100 }) }) { it.writeByte(GET_BRIGHTNESS) }

    /** One JVM run on the projector for all given components; each output line is "component, tab, label, tab, base64 png". */
    fun appInfo(components: List<String>): String =
        shell("CLASSPATH=$SERVER_PATH app_process / Server icons " + components.joinToString(" ") { "'$it'" })

    /** Blocking: for actions where ~0.3-1 s is fine (launch app, power, stats). Reuses the open ADB connection. */
    fun shell(command: String): String = shell(connected(), command)

    // raw (no PTY) shell output is not mangled, so binary files pass through cat unchanged.
    fun pull(remote: String, local: File) = local.writeBytes(exec(connected(), "cat $remote"))

    fun push(local: File, remote: String) = push(connected(), local.readBytes(), remote)

    fun close() {
        runCatching { stream?.close() }
        runCatching { adb?.close() }
        stream = null
        adb = null
    }

    private fun connected() = adb ?: throw IOException(res.getString(R.string.status_not_connected))

    private fun shell(d: Adb, command: String) = String(exec(d, command))

    // Shell protocol v2 without a PTY: a plain shell: gets a PTY whose hangup kills the server started in the background.
    // Packets are id (1 stdout, 2 stderr, 3 exit code), 4-byte little-endian length, data. Stop at the exit packet:
    // libadb can miss the TV closing a stream that still has unread data, and its next read then blocks forever.
    private fun exec(d: Adb, command: String): ByteArray = d.openStream("shell,v2,raw:$command").use { s ->
        val input = DataInputStream(bytes(s))
        val out = java.io.ByteArrayOutputStream()
        try {
            while (true) {
                val id = input.readUnsignedByte()
                val data = ByteArray(Integer.reverseBytes(input.readInt())).also { input.readFully(it) }
                if (id == 3) break
                if (id == 1 || id == 2) out.write(data)
            }
        } catch (e: IOException) {
            if (!s.isClosed) throw e
        }
        out.toByteArray()
    }

    private fun push(d: Adb, bytes: ByteArray, remote: String) {
        d.openStream("exec:cat > $remote").use { s -> s.openOutputStream().apply { write(bytes); flush() } }
        // Closing the stream only starts cat's EOF, so wait until the whole file is on disk before it is used.
        repeat(30) {
            if (shell(d, "stat -c %s $remote").trim() == bytes.size.toString()) return
            Thread.sleep(100)
        }
        throw IOException(res.getString(R.string.push_failed))
    }

    private fun send(onReply: ((Int) -> Unit)? = null, write: (DataOutputStream) -> Unit) {
        val queuedAt = System.nanoTime()
        writer.execute { sendNow(queuedAt, onReply, write) }
    }

    // Writer thread only. Latency counts from queueing, so a backlog shows up in the badge.
    private fun sendNow(queuedAt: Long, onReply: ((Int) -> Unit)?, write: (DataOutputStream) -> Unit) {
        val s = stream ?: return
        try {
            packet.reset()
            write(packetData)
            pending.add(Pending(queuedAt, onReply))
            s.writeNoWait(packet.toByteArray())
        } catch (e: IOException) {
            drop(e)
        }
    }

    private fun readAcks(s: AdbStream) {
        try {
            val input = DataInputStream(bytes(s))
            while (true) {
                val reply = input.readUnsignedByte()
                val p = pending.poll() ?: continue
                onLatency((System.nanoTime() - p.sentAt) / 1_000_000)
                p.onReply?.invoke(reply)
            }
        } catch (e: Exception) {
            if (stream === s) drop(e)
        }
    }

    // libadb's read() returns the byte sign-extended, so 0xFF reads as -1 (EOF); BufferedInputStream masks it.
    private fun bytes(s: AdbStream) = java.io.BufferedInputStream(s.openInputStream())

    private fun drop(e: Throwable) {
        close()
        onDisconnect(e)
    }

    // Reuses the RSA key the app already had, so TVs that allowed this phone before do not ask again.
    private fun loadIdentity(): Pair<PrivateKey, Certificate> {
        val keyFile = File(filesDir, "adbkey")
        if (!keyFile.exists()) {
            val pkcs8 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private.encoded
            keyFile.writeText("-----BEGIN PRIVATE KEY-----\n" + Base64.encodeToString(pkcs8, Base64.DEFAULT) + "-----END PRIVATE KEY-----\n")
        }
        val der = Base64.decode(keyFile.readText().replace(Regex("-----[A-Z ]+-----|\\s"), ""), Base64.DEFAULT)
        val factory = KeyFactory.getInstance("RSA")
        val private = factory.generatePrivate(PKCS8EncodedKeySpec(der)) as RSAPrivateCrtKey
        val public = factory.generatePublic(RSAPublicKeySpec(private.modulus, private.publicExponent))
        // adbd only uses the certificate to carry the public key over TLS, so a fresh self-signed one per run is enough.
        val name = X500Name("CN=tvremote")
        val info = X509CertInfo().apply {
            set("version", CertificateVersion(2))
            set("serialNumber", CertificateSerialNumber(1))
            set("algorithmID", CertificateAlgorithmId(AlgorithmId.get("SHA256withRSA")))
            set("subject", CertificateSubjectName(name))
            set("issuer", CertificateIssuerName(name))
            set("key", CertificateX509Key(public))
            set("validity", CertificateValidity(Date(0), Date(4102444800000)))
        }
        return private to X509CertImpl(info).apply { sign(private, "SHA256withRSA") }
    }

    // Waits for the hello byte: EOF means no server, a timeout or wrong version means a stale server to replace.
    private fun openControl(d: Adb): AdbStream? {
        val s = try { d.openStream(SOCKET) } catch (e: Exception) { return null }
        val hello = Executors.newSingleThreadExecutor().let { ex ->
            ex.submit<Int> { s.openInputStream().read() }.also { ex.shutdown() }
        }
        return try {
            check(hello.get(2, TimeUnit.SECONDS) == SERVER_VERSION)
            s
        } catch (e: Exception) {
            runCatching { s.close() }
            null
        }
    }

    private fun startServer(d: Adb) {
        push(d, serverJar(), SERVER_PATH)
        // adbd runs shell with umask 0, so pushed and redirected files would be writable by every app; the jar later runs as shell.
        shell(d, "chmod 644 $SERVER_PATH")
        // A stale server still holds the socket name, so kill it first.
        // Separate shell call, and [s] in the pattern, so pkill never matches the shell that runs it.
        shell(d, "pkill -f 'app_proces[s] / Server'")
        shell(d, "umask 022; $HITV_ENV CLASSPATH=$SERVER_PATH nohup app_process / Server > /data/local/tmp/tvremote.log 2>&1 &")
    }

    private fun waitForServer(d: Adb): AdbStream {
        repeat(40) {
            openControl(d)?.let { return it }
            Thread.sleep(500)
        }
        throw IOException(res.getString(R.string.server_timeout))
    }
}

private class Adb(private val key: PrivateKey, private val cert: Certificate) : AbsAdbConnectionManager() {
    init {
        setTimeout(AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    override fun getPrivateKey() = key
    override fun getCertificate() = cert
    override fun getDeviceName() = "tvremote"

    // libadb picks stream ids with an unsynchronized ++, so parallel shells could share an id.
    @Synchronized
    override fun openStream(destination: String): AdbStream = super.openStream(destination)
}

package com.termux.app.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.shared.termux.TermuxConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val SSH_CONNECT_TIMEOUT_MS = 10_000
private const val SSH_READ_TIMEOUT_MS = 15_000

/** Live SSH sessions shared by SSH Manager (telemetry + tunnels). */
object SshSessions {
    val sessions = ConcurrentHashMap<String, Session>()
    val connectedAt = ConcurrentHashMap<String, Long>()
    val tunnels = ConcurrentHashMap<String, Int>() // tunnelId -> localPort
}

/**
 * SSH Manager (Stitch design, Kaii 2026-12-18). Same host profiles as
 * SFTP (SftpStore). Telemetry comes from real commands over the SSH
 * connection; status is only claimed after a real check; tunnels are
 * real JSch local forwards; keys are the real files in ~/.ssh.
 */
class SshManagerActivity : AppCompatActivity() {

    private data class Tunnel(
        val id: String, val profileId: String, val localPort: Int,
        val destHost: String, val destPort: Int
    )

    private data class SshKeyInfo(
        val name: String, val type: String, val fingerprint: String,
        val publicKey: String
    )

    private val mExecutor = Executors.newCachedThreadPool()
    private val mTimeoutExecutor = Executors.newSingleThreadScheduledExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private val mTelemetryLock = Any()
    @Volatile private var mTelemetryGen = 0
    @Volatile private var mTelemetryThread: Thread? = null

    private var mProfiles by mutableStateOf<List<SftpStore.Profile>>(emptyList())
    private var mSearch by mutableStateOf("")
    private var mFilter by mutableStateOf("Semua")
    private var mStatus by mutableStateOf<Map<String, String>>(emptyMap())
    private var mDetail by mutableStateOf<SftpStore.Profile?>(null)
    private var mShowAdd by mutableStateOf(false)
    private var mEditProfile by mutableStateOf<SftpStore.Profile?>(null)
    private var mTunnels by mutableStateOf<List<Tunnel>>(emptyList())
    private var mShowAddTunnel by mutableStateOf(false)
    private var mKeys by mutableStateOf<List<SshKeyInfo>>(emptyList())
    private var mTelemetry by mutableStateOf<Map<String, String>>(emptyMap())
    private var mMoreOpen by mutableStateOf(false)
    private var mDeleteKey by mutableStateOf<SshKeyInfo?>(null)
    @Volatile private var mAlive = true

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reload()
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onStart() {
        super.onStart()
        startTelemetry()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onStop() {
        stopTelemetry()
        super.onStop()
    }

    override fun onDestroy() {
        mAlive = false
        stopTelemetry()
        mExecutor.shutdownNow()
        mTimeoutExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun executeIo(block: () -> Unit) {
        if (!mAlive) return
        try {
            mExecutor.execute {
                if (mAlive) block()
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun postUi(action: () -> Unit) {
        if (!mAlive) return
        mMain.post {
            if (mAlive && !isFinishing && !isDestroyed) action()
        }
    }

    private fun reload() {
        mProfiles = SftpStore.list(this)
        mTunnels = loadTunnels()
        mKeys = loadKeys()
    }

    // ---- Tunnels -----------------------------------------------------------

    private fun loadTunnels(): List<Tunnel> {
        val prefs = getSharedPreferences("kaimux_ssh_tunnels", MODE_PRIVATE)
        val out = ArrayList<Tunnel>()
        runCatching {
            val arr = JSONArray(prefs.getString("tunnels", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Tunnel(o.optString("id"), o.optString("profileId"),
                    o.optInt("localPort"), o.optString("destHost"), o.optInt("destPort")))
            }
        }
        return out
    }

    private fun saveTunnels(list: List<Tunnel>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("profileId", it.profileId)
                .put("localPort", it.localPort).put("destHost", it.destHost)
                .put("destPort", it.destPort))
        }
        getSharedPreferences("kaimux_ssh_tunnels", MODE_PRIVATE)
            .edit().putString("tunnels", arr.toString()).apply()
        mTunnels = list
    }

    // ---- Keys ---------------------------------------------------------------

    private fun sshDir(): File =
        File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".ssh").apply { mkdirs() }

    private fun loadKeys(): List<SshKeyInfo> {
        val dir = sshDir()
        val out = ArrayList<SshKeyInfo>()
        dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".pub") }
            ?.sortedBy { it.name }?.forEach { priv ->
                val pub = File(dir, priv.name + ".pub")
                if (!pub.isFile) return@forEach
                val pubText = runCatching { pub.readText().trim() }.getOrNull()
                    ?: return@forEach
                val parts = pubText.split(Regex("\\s+"))
                if (parts.size < 2) return@forEach
                val type = when (parts[0]) {
                    "ssh-ed25519" -> "Ed25519"
                    "ssh-rsa" -> "RSA"
                    "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384",
                    "ecdsa-sha2-nistp521" -> "ECDSA"
                    else -> parts[0]
                }
                val fingerprint = runCatching {
                    val blob = Base64.decode(parts[1], Base64.DEFAULT)
                    val digest = MessageDigest.getInstance("SHA-256").digest(blob)
                    "SHA256:" + Base64.encodeToString(
                        digest, Base64.NO_WRAP or Base64.NO_PADDING)
                }.getOrDefault("SHA256:?")
                out.add(SshKeyInfo(priv.name, type, fingerprint, pubText))
            }
        return out
    }

    private fun primaryKeyName(): String =
        getSharedPreferences("kaimux_ssh_tunnels", MODE_PRIVATE)
            .getString("primaryKey", "") ?: ""

    private fun generateKey() {
        executeIo {
            val result = runCatching {
                val dir = sshDir()
                var name = "id_ed25519"
                var n = 1
                while (File(dir, name).exists()) { n++; name = "id_ed25519_$n" }
                val bcGen = org.bouncycastle.crypto.generators
                    .Ed25519KeyPairGenerator()
                bcGen.init(org.bouncycastle.crypto.params
                    .Ed25519KeyGenerationParameters(java.security.SecureRandom()))
                val bcPair = bcGen.generateKeyPair()
                val privBytes = (bcPair.private as org.bouncycastle.crypto.params
                    .Ed25519PrivateKeyParameters).encoded
                val pubBytes = (bcPair.public as org.bouncycastle.crypto.params
                    .Ed25519PublicKeyParameters).encoded
                // Private: PKCS8 PEM (accepted by OpenSSH and JSch).
                val pkcs8Prefix = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30,
                    0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20)
                val pemBody = Base64.encodeToString(pkcs8Prefix + privBytes, Base64.NO_WRAP)
                    .chunked(64).joinToString("\n")
                val priv = File(dir, name)
                priv.writeText("-----BEGIN PRIVATE KEY-----\n" + pemBody +
                    "\n-----END PRIVATE KEY-----\n")
                priv.setReadable(false, false)
                priv.setReadable(true, true)
                // Public: OpenSSH blob = string "ssh-ed25519" + string raw32.
                val raw = pubBytes
                fun sshString(bytes: ByteArray): ByteArray {
                    val out = java.io.ByteArrayOutputStream()
                    out.write(java.nio.ByteBuffer.allocate(4)
                        .putInt(bytes.size).array())
                    out.write(bytes)
                    return out.toByteArray()
                }
                val blob = sshString("ssh-ed25519".toByteArray()) + sshString(raw)
                val pubLine = "ssh-ed25519 " +
                    Base64.encodeToString(blob, Base64.NO_WRAP) + " kaimux"
                File(dir, "$name.pub").writeText(pubLine + "\n")
                name
            }
            postUi {
                if (result.isSuccess) {
                    Toast.makeText(this, "Kunci ${result.getOrNull()} dibuat",
                        Toast.LENGTH_SHORT).show()
                    reload()
                } else {
                    Toast.makeText(this,
                        "Gagal membuat kunci: ${result.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---- SSH session / telemetry ---------------------------------------------

    private fun ensureSession(profile: SftpStore.Profile): Session {
        SshSessions.sessions[profile.id]?.let {
            if (it.isConnected) return it
        }
        val jsch = JSch()
        if (profile.hasKey()) jsch.addIdentity(profile.keyPath)
        // Reuse SFTP fingerprint store: accept only known fingerprint here;
        // first trust happens in SFTP prompt or terminal ssh.
        val known = SftpStore.knownFingerprint(this, profile)
        val session = jsch.getSession(profile.username, profile.host, profile.port)
        if (profile.hasPassword()) {
            session.setPassword(SftpStore.decryptPassword(profile.passwordEnc))
        }
        session.setConfig("StrictHostKeyChecking", if (known.isEmpty()) "no" else "yes")
        if (known.isNotEmpty()) {
            jsch.hostKeyRepository = object : com.jcraft.jsch.HostKeyRepository {
                override fun check(host: String?, key: ByteArray?): Int {
                    val fp = runCatching {
                        com.jcraft.jsch.HostKey(host, key).getFingerPrint(JSch())
                    }.getOrNull()
                    return if (fp == known) com.jcraft.jsch.HostKeyRepository.OK
                    else com.jcraft.jsch.HostKeyRepository.CHANGED
                }
                override fun add(hostkey: com.jcraft.jsch.HostKey?,
                                 ui: com.jcraft.jsch.UserInfo?) {}
                override fun remove(host: String?, type: String?) {}
                override fun remove(host: String?, type: String?, key: ByteArray?) {}
                override fun getHostKey(): Array<com.jcraft.jsch.HostKey> = emptyArray()
                override fun getHostKey(host: String?, type: String?):
                    Array<com.jcraft.jsch.HostKey> = emptyArray()
                override fun getKnownHostsRepositoryID(): String = "kaimux-ssh"
            }
        }
        var keep = false
        try {
            session.timeout = 15000
            session.connect(15000)
            if (known.isEmpty()) {
                runCatching {
                    SftpStore.rememberFingerprint(this, profile,
                        session.hostKey.getFingerPrint(jsch))
                }
            }
            SshSessions.sessions[profile.id] = session
            SshSessions.connectedAt[profile.id] = System.currentTimeMillis()
            keep = true
            return session
        } finally {
            if (!keep) runCatching { session.disconnect() }
        }
    }

    private fun execRemote(session: Session, command: String): String {
        val channel = session.openChannel("exec") as ChannelExec
        val timedOut = AtomicBoolean(false)
        var timeoutTask: ScheduledFuture<*>? = null
        try {
            channel.setCommand(command)
            channel.connect(SSH_CONNECT_TIMEOUT_MS)
            timeoutTask = try {
                mTimeoutExecutor.schedule({
                    timedOut.set(true)
                    runCatching { channel.disconnect() }
                }, SSH_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            } catch (_: RejectedExecutionException) {
                null
            }
            val input = channel.inputStream
            val out = try {
                input.readBytes().toString(Charsets.UTF_8)
            } catch (e: Exception) {
                if (timedOut.get()) throw IOException("Timeout membaca output SSH", e)
                throw e
            }
            if (timedOut.get()) throw IOException("Timeout membaca output SSH")
            return out.trim()
        } finally {
            timeoutTask?.cancel(false)
            runCatching { channel.disconnect() }
        }
    }

    private fun startTelemetry() {
        if (!mAlive) return
        val gen: Int
        synchronized(mTelemetryLock) {
            mTelemetryThread?.interrupt()
            mTelemetryThread = null
            mTelemetryGen++
            gen = mTelemetryGen
        }
        try {
            mExecutor.execute {
                val thread = Thread.currentThread()
                Thread.interrupted()
                synchronized(mTelemetryLock) {
                    if (!mAlive || gen != mTelemetryGen) return@execute
                    mTelemetryThread = thread
                }
                try {
                    while (mAlive && gen == mTelemetryGen) {
                        val active = SshSessions.sessions.entries
                            .firstOrNull { it.value.isConnected }
                        if (active != null) {
                            runCatching {
                                val session = active.value
                                val started = System.currentTimeMillis()
                                val raw = execRemote(session,
                                    "cat /proc/loadavg; free -m | awk 'NR==2{print \$2, \$3}'; " +
                                    "df -P / | awk 'NR==2{print \$5}'; uptime -p 2>/dev/null || uptime; " +
                                    "head -1 /proc/stat")
                                val latency = System.currentTimeMillis() - started
                                val lines = raw.lines()
                                val map = HashMap<String, String>()
                                map["profileId"] = active.key
                                map["latency"] = "$latency ms"
                                if (lines.isNotEmpty()) {
                                    map["load"] = lines[0].split(" ").take(3).joinToString(" ")
                                }
                                if (lines.size > 1) {
                                    val mem = lines[1].split(" ")
                                    if (mem.size >= 2) {
                                        val total = mem[0].toLongOrNull() ?: 0
                                        val used = mem[1].toLongOrNull() ?: 0
                                        if (total > 0) map["ram"] = "${used * 100 / total}%"
                                    }
                                }
                                if (lines.size > 2) map["disk"] = lines[2]
                                if (lines.size > 3) map["uptime"] = lines[3]
                                if (lines.size > 4) {
                                    val cpu = lines[4].split(Regex("\\s+"))
                                        .drop(1).mapNotNull { it.toLongOrNull() }
                                    if (cpu.size >= 5) {
                                        val idle = cpu[3]
                                        val total = cpu.sum()
                                        if (total > 0) {
                                            map["cpu"] = "${(total - idle) * 100 / total}%"
                                        }
                                    }
                                }
                                val since = SshSessions.connectedAt[active.key]
                                    ?: System.currentTimeMillis()
                                val secs = (System.currentTimeMillis() - since) / 1000
                                map["sessionUptime"] =
                                    String.format(java.util.Locale.US, "%d:%02d:%02d",
                                        secs / 3600, (secs % 3600) / 60, secs % 60)
                                if (mAlive && gen == mTelemetryGen) {
                                    postUi {
                                        if (gen == mTelemetryGen) mTelemetry = map
                                    }
                                }
                            }
                        }
                        if (!mAlive || gen != mTelemetryGen) break
                        try {
                            Thread.sleep(5000)
                        } catch (_: InterruptedException) {
                            Thread.interrupted()
                            break
                        }
                    }
                } finally {
                    synchronized(mTelemetryLock) {
                        if (mTelemetryThread === thread) mTelemetryThread = null
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun stopTelemetry() {
        synchronized(mTelemetryLock) {
            mTelemetryGen++
            mTelemetryThread?.interrupt()
            mTelemetryThread = null
        }
    }

    private fun checkStatuses() {
        val profiles = mProfiles
        val base = mStatus
        executeIo {
            val map = HashMap(base)
            profiles.forEach { profile ->
                map[profile.id] = if (SshSessions.sessions[profile.id]?.isConnected == true) {
                    "Terhubung"
                } else {
                    val reachable = runCatching {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(profile.host, profile.port), 2000)
                            true
                        }
                    }.getOrDefault(false)
                    if (reachable) "Siaga" else "Offline"
                }
            }
            postUi { mStatus = map }
        }
    }

    private fun toggleTunnel(tunnel: Tunnel, enable: Boolean) {
        val profile = mProfiles.firstOrNull { it.id == tunnel.profileId } ?: run {
            Toast.makeText(this, "Host tunnel tidak ditemukan", Toast.LENGTH_SHORT).show()
            return
        }
        executeIo {
            val result = runCatching {
                val session = ensureSession(profile)
                if (enable) {
                    session.setPortForwardingL(tunnel.localPort,
                        tunnel.destHost, tunnel.destPort)
                    SshSessions.tunnels[tunnel.id] = tunnel.localPort
                } else {
                    session.delPortForwardingL(tunnel.localPort)
                    SshSessions.tunnels.remove(tunnel.id)
                }
            }
            postUi {
                if (result.isSuccess) {
                    Toast.makeText(this,
                        if (enable) "Tunnel 127.0.0.1:${tunnel.localPort} → " +
                            "${tunnel.destHost}:${tunnel.destPort} aktif"
                        else "Tunnel ditutup",
                        Toast.LENGTH_SHORT).show()
                    reload()
                } else {
                    Toast.makeText(this,
                        "Tunnel gagal: ${result.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun keyTypeOf(profile: SftpStore.Profile): String {
        if (!profile.hasKey()) return "password"
        val pub = File(profile.keyPath + ".pub")
        val head = runCatching {
            if (pub.isFile) pub.readText().trim().split(Regex("\\s+")).firstOrNull()
            else File(profile.keyPath).readText().lineSequence().firstOrNull()
        }.getOrNull() ?: ""
        return when {
            head.contains("ed25519", true) -> "Ed25519"
            head.contains("rsa", true) -> "RSA"
            head.contains("ecdsa", true) -> "ECDSA"
            else -> "key"
        }
    }

    @Composable
    private fun Screen() {
        MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    Modifier.fillMaxSize()
                        .blurFocusBackground(mMoreOpen || mDetail != null)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val activeCount = SshSessions.sessions.values.count { it.isConnected }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${mProfiles.size} HOST TERSIMPAN · $activeCount AKTIF",
                                color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                            Text("SSH", color = textMain, fontSize = 32.sp, lineHeight = 36.sp,
                                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(role = Role.Button) {
                                    mEditProfile = null
                                    mShowAdd = true
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_plus),
                                contentDescription = null, tint = Color(0xFF141313),
                                modifier = Modifier.size(16.dp))
                            Text("Host", color = Color(0xFF141313), fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp))
                        }
                    }

                    // Search
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                            .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_search),
                            contentDescription = null, tint = textDim,
                            modifier = Modifier.size(16.dp))
                        BasicTextField(
                            value = mSearch, onValueChange = { mSearch = it },
                            singleLine = true,
                            textStyle = TextStyle(color = textMain, fontSize = 14.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.weight(1f).padding(start = 8.dp),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (mSearch.isEmpty()) Text("Cari host, user, atau IP…",
                                        color = textDim, fontSize = 14.sp)
                                    inner()
                                }
                            }
                        )
                    }

                    // Filters
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Semua", "Terhubung", "Ed25519").forEach { filter ->
                            val active = mFilter == filter
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .then(if (active) Modifier.background(Color.White)
                                        else Modifier.glassSurface(
                                            RoundedCornerShape(999.dp), cornerRadius = 999.dp))
                                    .clickable(role = Role.Button) { mFilter = filter }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(filter,
                                    color = if (active) Color(0xFF141313) else textDim,
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                    maxLines = 1, softWrap = false)
                            }
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                .clickable(role = Role.Button) { checkStatuses() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("Cek status", color = textMain, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono, maxLines = 1, softWrap = false)
                        }
                    }

                    // Active session strip (real session only)
                    val activeProfile = mProfiles.firstOrNull {
                        SshSessions.sessions[it.id]?.isConnected == true
                    }
                    if (activeProfile != null) {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape)
                                    .background(Color.White))
                                Text("Sesi Aktif", color = textMain, fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 8.dp))
                                Text(mTelemetry["sessionUptime"] ?: "",
                                    color = textDim, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono,
                                    modifier = Modifier.padding(start = 8.dp))
                            }
                            Text(
                                "${activeProfile.name} · ${mTelemetry["latency"] ?: "…"}\n" +
                                    "${activeProfile.username}@${activeProfile.host}:${activeProfile.port}",
                                color = textDim, fontSize = 13.sp,
                                fontFamily = Kaimux2026.Mono)
                            val stats = listOf(
                                "CPU" to mTelemetry["cpu"],
                                "RAM" to mTelemetry["ram"],
                                "DISK" to mTelemetry["disk"],
                                "LOAD" to mTelemetry["load"]
                            ).filter { it.second != null }
                            if (stats.isNotEmpty()) {
                                Row(Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    stats.forEach { (label, value) ->
                                        Column(Modifier.weight(1f)) {
                                            Text(label, color = textDim, fontSize = 11.sp,
                                                fontFamily = Kaimux2026.Mono)
                                            Text(value ?: "-", color = textMain,
                                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            } else {
                                Text("Telemetri belum terbaca dari server.",
                                    color = textDim, fontSize = 12.sp)
                            }
                            mTelemetry["uptime"]?.let {
                                Text(it, color = textDim, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionPill(R.drawable.ic_kaimux_terminal, "Terminal") {
                                    openTerminal(activeProfile)
                                }
                                ActionPill(R.drawable.ic_kaimux_folder_open, "SFTP") {
                                    openSftp(activeProfile)
                                }
                            }
                        }
                    }

                    // Host list
                    Text("DAFTAR HOST", color = textDim, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono)
                    val shown = mProfiles.filter { profile ->
                        val matchesSearch = mSearch.isBlank() ||
                            profile.name.contains(mSearch, true) ||
                            profile.host.contains(mSearch, true) ||
                            profile.username.contains(mSearch, true)
                        val matchesFilter = when (mFilter) {
                            "Terhubung" ->
                                SshSessions.sessions[profile.id]?.isConnected == true
                            "Ed25519" -> keyTypeOf(profile) == "Ed25519"
                            else -> true
                        }
                        matchesSearch && matchesFilter
                    }
                    if (shown.isEmpty()) {
                        Text(
                            if (mProfiles.isEmpty())
                                "Belum ada host. Ketuk + Host untuk menambah."
                            else "Tidak ada host yang cocok.",
                            color = textDim, fontSize = 14.sp)
                    } else {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            shown.forEach { profile ->
                                val status = when {
                                    SshSessions.sessions[profile.id]?.isConnected == true ->
                                        "Terhubung"
                                    else -> mStatus[profile.id] ?: "Siaga"
                                }
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) { mDetail = profile }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(painterResource(R.drawable.ic_kaimux_dns),
                                        contentDescription = null, tint = Color.White,
                                        modifier = Modifier.size(20.dp))
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(profile.name.ifEmpty { profile.host },
                                            color = textMain, fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${profile.username}@${profile.host}:${profile.port}" +
                                                " · ${keyTypeOf(profile)}",
                                            color = textDim, fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                                    }
                                    Text(status, color = textDim, fontSize = 12.sp,
                                        fontFamily = Kaimux2026.Mono)
                                }
                            }
                        }
                    }

                    // Port forwarding
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("PORT FORWARDING", color = textDim, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                        Text("+ Tunnel", color = Color.White, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(role = Role.Button) {
                                mShowAddTunnel = true
                            }.padding(6.dp))
                    }
                    if (mTunnels.isEmpty()) {
                        Text("Belum ada tunnel tersimpan.", color = textDim, fontSize = 14.sp)
                    } else {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            mTunnels.forEach { tunnel ->
                                val hostName = mProfiles
                                    .firstOrNull { it.id == tunnel.profileId }?.name ?: "?"
                                val on = SshSessions.tunnels.containsKey(tunnel.id)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("127.0.0.1:${tunnel.localPort} → " +
                                            "${tunnel.destHost}:${tunnel.destPort}",
                                            color = textMain, fontSize = 14.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                                        Text("via $hostName", color = textDim, fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono)
                                    }
                                    DesignSwitch(on) { toggleTunnel(tunnel, it) }
                                    Text("Hapus", color = Kaimux2026.Danger, fontSize = 12.sp,
                                        modifier = Modifier
                                            .clickable(role = Role.Button) {
                                                if (on) toggleTunnel(tunnel, false)
                                                saveTunnels(mTunnels.filter {
                                                    it.id != tunnel.id })
                                            }
                                            .padding(start = 12.dp))
                                }
                            }
                        }
                    }

                    // Keys
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("KUNCI SSH", color = textDim, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                        Text("+ Buat Ed25519", color = Color.White, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(role = Role.Button) {
                                generateKey()
                            }.padding(6.dp))
                    }
                    if (mKeys.isEmpty()) {
                        Text("Belum ada kunci di ~/.ssh.", color = textDim, fontSize = 14.sp)
                    } else {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            mKeys.forEach { key ->
                                val isPrimary = primaryKeyName() == key.name ||
                                    (primaryKeyName().isEmpty() && key == mKeys.first())
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(painterResource(R.drawable.ic_kaimux_vpn_key),
                                        contentDescription = null, tint = Color.White,
                                        modifier = Modifier.size(20.dp))
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text("${key.name} · ${key.type}" +
                                            if (isPrimary) " · Utama" else " · Cadangan",
                                            color = textMain, fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium, maxLines = 1)
                                        Text(maskFingerprint(key.fingerprint),
                                            color = textDim, fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                                    }
                                    Text("Salin", color = Color.White, fontSize = 12.sp,
                                        modifier = Modifier
                                            .clickable(role = Role.Button) {
                                                val clipboard = getSystemService(
                                                    Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(ClipData
                                                    .newPlainText("public key", key.publicKey))
                                                Toast.makeText(this@SshManagerActivity,
                                                    "Public key disalin",
                                                    Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(6.dp))
                                    if (!isPrimary) {
                                        Text("Utama", color = textDim, fontSize = 12.sp,
                                            modifier = Modifier
                                                .clickable(role = Role.Button) {
                                                    getSharedPreferences(
                                                        "kaimux_ssh_tunnels", MODE_PRIVATE)
                                                        .edit()
                                                        .putString("primaryKey", key.name)
                                                        .apply()
                                                    reload()
                                                }
                                                .padding(6.dp))
                                    }
                                    Text("Hapus", color = Kaimux2026.Danger, fontSize = 12.sp,
                                        modifier = Modifier
                                            .clickable(role = Role.Button) { mDeleteKey = key }
                                            .padding(6.dp))
                                }
                            }
                        }
                    }
                }
                BottomNav()
                if (mMoreOpen) MoreSheet()
            }

            if (mShowAdd) HostEditor(mEditProfile)
            mDetail?.let { HostDetail(it) }
            if (mShowAddTunnel) TunnelEditor()
            mDeleteKey?.let { key ->
                AlertDialog(
                    onDismissRequest = { mDeleteKey = null },
                    containerColor = Kaimux2026.Surface,
                    title = { Text("Hapus kunci ${key.name}?", color = textMain) },
                    text = {
                        Text("Private dan public key dihapus permanen dari ~/.ssh.",
                            color = textDim)
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            File(sshDir(), key.name).delete()
                            File(sshDir(), key.name + ".pub").delete()
                            mDeleteKey = null
                            reload()
                        }) { Text("Hapus", color = Kaimux2026.Danger) }
                    },
                    dismissButton = {
                        TextButton(onClick = { mDeleteKey = null }) {
                            Text("Batal", color = textDim)
                        }
                    }
                )
            }
        }
    }

    private fun maskFingerprint(fingerprint: String): String {
        val body = fingerprint.removePrefix("SHA256:")
        return if (body.length > 12) {
            "SHA256:" + body.take(6) + "…" + body.takeLast(4)
        } else fingerprint
    }

    private fun openTerminal(profile: SftpStore.Profile) {
        startActivity(Intent(this, TermuxActivity::class.java)
            .putExtra(TermuxActivity.EXTRA_QUICK_COMMAND,
                "ssh -p ${profile.port} ${profile.username}@${profile.host}"))
    }

    private fun openSftp(profile: SftpStore.Profile) {
        startActivity(Intent(this, SftpActivity::class.java)
            .putExtra(SftpActivity.EXTRA_PROFILE_ID, profile.id))
    }

    @Composable
    private fun ActionPill(icon: Int, label: String, onClick: () -> Unit) {
        Row(
            Modifier.clip(RoundedCornerShape(999.dp))
                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                .clickable(role = Role.Button) { onClick() }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.White,
                modifier = Modifier.size(14.dp))
            Text(label, color = textMain, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                modifier = Modifier.padding(start = 6.dp))
        }
    }

    @Composable
    private fun DesignSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
        Box(
            Modifier.width(48.dp).height(28.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (on) Color.White else Color.Transparent)
                .border(1.dp, if (on) Color.White else Color(0xFF353434),
                    RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) { onChange(!on) }
                .padding(3.dp),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(Modifier.size(20.dp).clip(CircleShape)
                .background(if (on) Color(0xFF141313) else Color(0xFF8E9192)))
        }
    }

    @Composable
    private fun HostEditor(existing: SftpStore.Profile?) {
        var alias by remember { mutableStateOf(existing?.name ?: "") }
        var target by remember {
            mutableStateOf(existing?.let { "${it.username}@${it.host}:${it.port}" } ?: "")
        }
        var password by remember { mutableStateOf("") }
        var useKey by remember { mutableStateOf(existing?.hasKey() == true) }
        AlertDialog(
            onDismissRequest = { mShowAdd = false },
            containerColor = Kaimux2026.Surface,
            title = {
                Text(if (existing == null) "Tambah Host SSH" else "Edit Host",
                    color = textMain)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(alias, { alias = it }, label = { Text("Alias") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(target, { target = it },
                        label = { Text("user@host:port") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auth key file", color = textMain, fontSize = 14.sp,
                            modifier = Modifier.weight(1f))
                        DesignSwitch(useKey) { useKey = it }
                    }
                    if (!useKey) {
                        OutlinedTextField(password, { password = it },
                            label = { Text("Password") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth())
                    } else {
                        Text("Key dari ~/.ssh utama dipakai saat hubungkan dari SFTP; " +
                            "di terminal ssh memakai ~/.ssh otomatis.",
                            color = textDim, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = parseTarget(target)
                    if (parsed == null) {
                        Toast.makeText(this@SshManagerActivity,
                            "Format harus user@host atau user@host:port",
                            Toast.LENGTH_LONG).show()
                        return@TextButton
                    }
                    val (user, host, port) = parsed
                    val profile = SftpStore.Profile().apply {
                        id = existing?.id ?: UUID.randomUUID().toString()
                        name = alias.trim().ifEmpty { host }
                        this.host = host
                        this.port = port
                        username = user
                        keyPath = if (useKey) {
                            existing?.keyPath?.takeIf { it.isNotEmpty() }
                                ?: File(sshDir(), primaryKeyName()
                                    .ifEmpty { mKeys.firstOrNull()?.name ?: "" })
                                    .absolutePath
                        } else ""
                        passwordEnc = when {
                            useKey -> ""
                            password.isNotEmpty() -> SftpStore.encryptPassword(password)
                            else -> existing?.passwordEnc ?: ""
                        }
                    }
                    SftpStore.save(this@SshManagerActivity, profile)
                    mShowAdd = false
                    reload()
                }) { Text("Simpan", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { mShowAdd = false }) {
                    Text("Batal", color = textDim)
                }
            }
        )
    }

    private fun parseTarget(target: String): Triple<String, String, Int>? {
        val clean = target.trim()
        val at = clean.lastIndexOf('@')
        if (at <= 0) return null
        val user = clean.substring(0, at)
        var rest = clean.substring(at + 1)
        var port = 22
        val colon = rest.lastIndexOf(':')
        if (colon > 0) {
            port = rest.substring(colon + 1).toIntOrNull() ?: return null
            rest = rest.substring(0, colon)
        }
        if (user.isBlank() || rest.isBlank() || port !in 1..65535) return null
        return Triple(user, rest, port)
    }

    @Composable
    private fun HostDetail(profile: SftpStore.Profile) {
        AlertDialog(
            onDismissRequest = { mDetail = null },
            containerColor = Kaimux2026.Surface,
            title = { Text(profile.name.ifEmpty { profile.host }, color = textMain) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ssh -p ${profile.port} ${profile.username}@${profile.host}",
                        color = textDim, fontSize = 13.sp, fontFamily = Kaimux2026.Mono)
                    DetailAction("Hubungkan (Terminal)") {
                        mDetail = null
                        openTerminal(profile)
                    }
                    DetailAction("Hubungkan telemetri") {
                        mDetail = null
                        executeIo {
                            val result = runCatching { ensureSession(profile) }
                            postUi {
                                if (result.isSuccess) {
                                    Toast.makeText(this@SshManagerActivity,
                                        "Terhubung ke ${profile.host}",
                                        Toast.LENGTH_SHORT).show()
                                    reload()
                                } else {
                                    Toast.makeText(this@SshManagerActivity,
                                        "Gagal: ${result.exceptionOrNull()?.message}",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    DetailAction("Buka SFTP") {
                        mDetail = null
                        openSftp(profile)
                    }
                    DetailAction("Edit host") {
                        mDetail = null
                        mEditProfile = profile
                        mShowAdd = true
                    }
                    Text("Hapus host", color = Kaimux2026.Danger, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) {
                                SftpStore.delete(this@SshManagerActivity, profile.id)
                                mDetail = null
                                reload()
                            }
                            .padding(vertical = 12.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = { mDetail = null }) {
                    Text("Tutup", color = textDim)
                }
            }
        )
    }

    @Composable
    private fun DetailAction(label: String, onClick: () -> Unit) {
        Text(label, color = textMain, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { onClick() }
                .padding(vertical = 12.dp))
    }

    @Composable
    private fun TunnelEditor() {
        var localPort by remember { mutableStateOf("") }
        var dest by remember { mutableStateOf("") }
        var profileId by remember { mutableStateOf(mProfiles.firstOrNull()?.id ?: "") }
        AlertDialog(
            onDismissRequest = { mShowAddTunnel = false },
            containerColor = Kaimux2026.Surface,
            title = { Text("Tambah Tunnel", color = textMain) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    mProfiles.forEach { profile ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { profileId = profile.id }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape)
                                .background(if (profileId == profile.id) Color.White
                                    else Color(0xFF353434)))
                            Text(profile.name.ifEmpty { profile.host }, color = textMain,
                                fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    OutlinedTextField(localPort,
                        { localPort = it.filter { c -> c.isDigit() } },
                        label = { Text("Port lokal") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(dest, { dest = it },
                        label = { Text("Tujuan host:port") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val local = localPort.toIntOrNull()
                    val colon = dest.lastIndexOf(':')
                    val destPort = if (colon > 0)
                        dest.substring(colon + 1).toIntOrNull() else null
                    val destHost = if (colon > 0) dest.substring(0, colon) else ""
                    if (local == null || local !in 1..65535 || destPort == null ||
                        destHost.isBlank() || profileId.isEmpty()) {
                        Toast.makeText(this@SshManagerActivity,
                            "Isi port lokal, tujuan host:port, dan pilih host SSH",
                            Toast.LENGTH_LONG).show()
                        return@TextButton
                    }
                    saveTunnels(mTunnels + Tunnel(UUID.randomUUID().toString(),
                        profileId, local, destHost, destPort))
                    mShowAddTunnel = false
                }) { Text("Simpan", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { mShowAddTunnel = false }) {
                    Text("Batal", color = textDim)
                }
            }
        )
    }

    @Composable
    private fun BottomNav() {
        Box(Modifier.fillMaxSize().padding(bottom = 16.dp),
            contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier.width(240.dp)
                    .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val items = listOf(
                    Triple(R.drawable.ic_kaimux_terminal, "Terminal", false),
                    Triple(R.drawable.ic_kaimux_home, "Home", false),
                    Triple(R.drawable.ic_kaimux_apps, "Lainnya", true)
                )
                items.forEachIndexed { i, (icon, label, active) ->
                    Box(
                        Modifier.weight(1f).height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) Color.White else Color.Transparent)
                            .clickable(role = Role.Button) {
                                when (i) {
                                    0 -> BlurFocus.exitThen(this@SshManagerActivity) {
                                        startActivity(Intent(this@SshManagerActivity,
                                            TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@SshManagerActivity) {
                                        startActivity(Intent(this@SshManagerActivity,
                                            KaimuxHomeActivity::class.java))
                                    }
                                    else -> mMoreOpen = !mMoreOpen
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(icon), contentDescription = label,
                            tint = if (active) Color(0xFF141313) else textDim,
                            modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun MoreSheet() {
        Box(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("MENU LAINNYA", color = textDim, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape)
                        .background(Color(0xFF201F1F))
                        .clickable { mMoreOpen = false }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup menu lainnya", tint = textDim,
                            modifier = Modifier.size(16.dp))
                    }
                }
                val tiles = listOf(
                    Triple(R.drawable.ic_kaimux_folder, "File", false),
                    Triple(R.drawable.ic_kaimux_music_note, "Musik", false),
                    Triple(R.drawable.ic_kaimux_github, "GitHub", false),
                    Triple(R.drawable.ic_kaimux_smart_toy,
                        AgentSettings.agentName(this@SshManagerActivity), false),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", false),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", true),
                    Triple(R.drawable.ic_kaimux_key, "Brankas", false),
                    Triple(R.drawable.ic_kaimux_article, "Log", false),
                    Triple(R.drawable.ic_settings, "Setelan", false)
                )
                tiles.chunked(3).forEach { rowTiles ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowTiles.forEach { (icon, label, active) ->
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (active) Color.White else Color(0xBF201F1F))
                                    .border(1.dp, Color(0xFF353434), RoundedCornerShape(20.dp))
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        when (label) {
                                            "File" -> startActivity(Intent(
                                                this@SshManagerActivity,
                                                FileBrowserActivity::class.java))
                                            "Musik" -> startActivity(Intent(
                                                this@SshManagerActivity, MusicActivity::class.java))
                                            "GitHub" -> startActivity(Intent(
                                                this@SshManagerActivity,
                                                if (GitHubAuth.isConnected(this@SshManagerActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            "SFTP" -> startActivity(Intent(
                                                this@SshManagerActivity, SftpActivity::class.java))
                                            "SSH" -> {}
                                            "Brankas" -> startActivity(Intent(this@SshManagerActivity, VaultActivity::class.java))
                                            "Log" -> startActivity(Intent(this@SshManagerActivity, LogActivity::class.java))
                                            "Setelan" -> startActivity(Intent(
                                                this@SshManagerActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                            else -> startActivity(Intent(
                                                this@SshManagerActivity, AiActivity::class.java))
                                        }
                                    }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(painterResource(icon), contentDescription = label,
                                    tint = if (active) Color(0xFF141313) else Color.White,
                                    modifier = Modifier.size(18.dp))
                                Text(label,
                                    color = if (active) Color(0xFF141313) else textMain,
                                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono,
                                    maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

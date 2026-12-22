package com.termux.app.home

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.DisposableEffect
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
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpProgressMonitor
import com.jcraft.jsch.UserInfo
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.shared.termux.TermuxConstants
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * SFTP (Stitch design, Kaii 2026-12-18): real SSH/SFTP via JSch.
 * Host profiles are the user's own; passwords are KeyStore-encrypted,
 * host keys are verified against a remembered fingerprint and the user
 * is prompted on first sight or change. Transfer banner shows real
 * bytes/speed and can cancel.
 */
class SftpActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PROFILE_ID = "profile_id"
        private const val HOST_KEY_TIMEOUT_SECONDS = 45L
    }

    private data class RemoteItem(
        val name: String, val isDir: Boolean, val size: Long,
        val permissions: String, val mtime: Long
    )

    private val mExecutor = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())

    private var mProfiles by mutableStateOf<List<SftpStore.Profile>>(emptyList())
    private var mActiveId by mutableStateOf<String?>(null)
    private var mStatus by mutableStateOf("BELUM TERHUBUNG")
    private var mPath by mutableStateOf(".")
    private var mItems by mutableStateOf<List<RemoteItem>>(emptyList())
    private var mSearch by mutableStateOf("")
    private var mError by mutableStateOf<String?>(null)
    private var mEditProfile by mutableStateOf<SftpStore.Profile?>(null)
    private var mShowEditor by mutableStateOf(false)
    private var mActionItem by mutableStateOf<RemoteItem?>(null)
    private var mMoreOpen by mutableStateOf(false)
    private var mHostKeyPrompt by mutableStateOf<String?>(null)
    @Volatile private var mHostKeyAnswer: Boolean? = null
    @Volatile private var mHostKeyLatch: CountDownLatch? = null
    @Volatile private var mAlive = true
    private var mTransferName by mutableStateOf<String?>(null)
    private var mTransferPct by mutableStateOf(0)
    private var mTransferSpeed by mutableStateOf("")
    @Volatile private var mTransferCancel = false

    @Volatile private var mSession: Session? = null
    @Volatile private var mChannel: ChannelSftp? = null

    private val mUploadPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> if (uri != null) upload(uri) }

    private val mKeyPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            executeIo {
                val copied = runCatching {
                    val dir = File(filesDir, "sftp-keys").apply { mkdirs() }
                    val target = File(dir, "key-" + UUID.randomUUID())
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { input.copyTo(it) }
                    }
                    target.setReadable(false, false)
                    target.setReadable(true, true)
                    target.absolutePath
                }.getOrNull()
                postUi {
                    if (copied != null) {
                        mEditProfile = (mEditProfile ?: SftpStore.Profile())
                            .apply { keyPath = copied }
                        Toast.makeText(this, "Key file tersimpan privat",
                            Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Gagal membaca key file",
                            Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mProfiles = SftpStore.list(this)
        setContent { Screen() }
        intent.getStringExtra(EXTRA_PROFILE_ID)?.let { id ->
            mProfiles.firstOrNull { it.id == id }?.let { connect(it) }
        }
        BlurFocus.enter(this)
    }

    override fun onDestroy() {
        mAlive = false
        mTransferCancel = true
        resolveHostKey(false)
        disconnect()
        mExecutor.shutdownNow()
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

    private fun resolveHostKey(answer: Boolean) {
        mHostKeyAnswer = answer
        mHostKeyPrompt = null
        mHostKeyLatch?.countDown()
        mHostKeyLatch = null
    }

    private fun activeProfile(): SftpStore.Profile? =
        mProfiles.firstOrNull { it.id == mActiveId }

    private fun disconnect() {
        runCatching { mChannel?.disconnect() }
        runCatching { mSession?.disconnect() }
        mChannel = null
        mSession = null
    }

    private fun connect(profile: SftpStore.Profile) {
        mActiveId = profile.id
        mStatus = "MENGHUBUNG"
        mError = null
        executeIo {
            disconnect()
            var session: Session? = null
            var channel: ChannelSftp? = null
            var keep = false
            try {
                if (!mAlive) return@executeIo
                runCatching { java.security.Security.addProvider(org.bouncycastle.jce.provider.BouncyCastleProvider()) }
                val jsch = JSch()
                if (profile.hasKey()) jsch.addIdentity(profile.keyPath)
                jsch.hostKeyRepository = FingerprintRepository(profile)
                val s = jsch.getSession(profile.username, profile.host, profile.port)
                session = s
                if (profile.hasPassword()) {
                    s.setPassword(SftpStore.decryptPassword(profile.passwordEnc))
                }
                s.userInfo = PromptUserInfo(profile)
                s.setConfig("StrictHostKeyChecking", "ask")
                s.timeout = 15000
                s.connect(15000)
                if (!mAlive) return@executeIo
                val c = s.openChannel("sftp") as ChannelSftp
                channel = c
                c.connect(15000)
                if (!mAlive) return@executeIo
                mSession = s
                mChannel = c
                keep = true
                val home = c.home
                postUi {
                    mPath = home
                    mStatus = "SSH · TERHUBUNG · :${profile.port}"
                }
                listRemote(home)
            } catch (e: Exception) {
                disconnect()
                postUi {
                    mStatus = "GAGAL"
                    mError = "Gagal terhubung ke ${profile.host}:${profile.port} — " +
                        (e.message ?: e.javaClass.simpleName)
                }
            } finally {
                if (!keep) {
                    runCatching { channel?.disconnect() }
                    runCatching { session?.disconnect() }
                }
            }
        }
    }

    private inner class FingerprintRepository(
        private val profile: SftpStore.Profile
    ) : HostKeyRepository {
        override fun check(host: String?, key: ByteArray?): Int {
            val fingerprint = runCatching {
                HostKey(host, key).getFingerPrint(JSch())
            }.getOrNull() ?: return HostKeyRepository.NOT_INCLUDED
            val known = SftpStore.knownFingerprint(this@SftpActivity, profile)
            return when {
                known.isEmpty() -> HostKeyRepository.NOT_INCLUDED
                known == fingerprint -> HostKeyRepository.OK
                else -> HostKeyRepository.CHANGED
            }
        }
        override fun add(hostkey: HostKey?, ui: UserInfo?) {
            if (hostkey != null) {
                runCatching {
                    SftpStore.rememberFingerprint(
                        this@SftpActivity, profile, hostkey.getFingerPrint(JSch()))
                }
            }
        }
        override fun remove(host: String?, type: String?) {}
        override fun remove(host: String?, type: String?, key: ByteArray?) {}
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        override fun getKnownHostsRepositoryID(): String = "kaimux-sftp"
    }

    private inner class PromptUserInfo(
        private val profile: SftpStore.Profile
    ) : UserInfo {
        override fun getPassphrase(): String? = null
        override fun getPassword(): String? =
            if (profile.hasPassword()) SftpStore.decryptPassword(profile.passwordEnc) else null
        override fun promptPassword(message: String?): Boolean = profile.hasPassword()
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean {
            // First sight or changed host key: warn and let the user decide.
            if (!mAlive) return false
            val latch = CountDownLatch(1)
            mHostKeyAnswer = null
            mHostKeyLatch = latch
            if (!mAlive) {
                mHostKeyAnswer = false
                latch.countDown()
                return false
            }
            mMain.post {
                if (!mAlive) {
                    resolveHostKey(false)
                    return@post
                }
                mHostKeyPrompt = message ?: "Host key tidak dikenal"
            }
            val completed = try {
                latch.await(HOST_KEY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (!completed) {
                mMain.post {
                    if (mHostKeyLatch === latch) {
                        mHostKeyAnswer = false
                        mHostKeyPrompt = null
                        mHostKeyLatch = null
                    }
                }
                return false
            }
            val answer = mHostKeyAnswer == true
            mMain.post {
                if (mHostKeyLatch === latch) {
                    mHostKeyPrompt = null
                    mHostKeyLatch = null
                }
            }
            return answer
        }
        override fun showMessage(message: String?) {
            postUi {
                Toast.makeText(this@SftpActivity, message ?: "",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun listRemote(path: String) {
        val channel = mChannel ?: return
        executeIo {
            try {
                @Suppress("UNCHECKED_CAST")
                val entries = channel.ls(path) as java.util.Vector<ChannelSftp.LsEntry>
                val items = entries
                    .filter { it.filename != "." && it.filename != ".." }
                    .map {
                        RemoteItem(
                            name = it.filename,
                            isDir = it.attrs.isDir,
                            size = it.attrs.size,
                            permissions = it.attrs.permissionsString ?: "",
                            mtime = it.attrs.mTime.toLong()
                        )
                    }
                    .sortedWith(compareByDescending<RemoteItem> { it.isDir }
                        .thenBy { it.name.lowercase() })
                postUi {
                    mPath = path
                    mItems = items
                    mError = null
                }
            } catch (e: Exception) {
                postUi { mError = "Gagal membaca $path — ${e.message}" }
            }
        }
    }

    private fun joinPath(dir: String, name: String): String =
        if (dir.endsWith("/")) dir + name else "$dir/$name"

    private fun parentPath(path: String): String {
        val clean = path.trimEnd('/')
        val idx = clean.lastIndexOf('/')
        return if (idx <= 0) "/" else clean.substring(0, idx)
    }

    private fun progressMonitor(name: String): SftpProgressMonitor =
        object : SftpProgressMonitor {
            private var total = 0L
            private var done = 0L
            private var started = System.currentTimeMillis()
            override fun init(op: Int, src: String?, dest: String?, max: Long) {
                total = max
                done = 0
                started = System.currentTimeMillis()
                mTransferCancel = false
                postUi {
                    mTransferName = name
                    mTransferPct = 0
                    mTransferSpeed = ""
                }
            }
            override fun count(count: Long): Boolean {
                done += count
                val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1)
                val speed = done * 1000 / elapsed
                postUi {
                    mTransferPct = if (total > 0) (done * 100 / total).toInt() else 0
                    mTransferSpeed = formatBytes(speed) + "/s"
                }
                return !mTransferCancel
            }
            override fun end() {
                postUi { mTransferName = null }
            }
        }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576f)
        bytes >= 1024 -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024f)
        else -> "$bytes B"
    }

    private fun download(item: RemoteItem) {
        val channel = mChannel ?: return
        val remote = joinPath(mPath, item.name)
        executeIo {
            try {
                val dir = File(TermuxConstants.TERMUX_HOME_DIR_PATH, "Downloads")
                    .apply { mkdirs() }
                val target = File(dir, item.name)
                FileOutputStream(target).use { out ->
                    channel.get(remote, out, progressMonitor(item.name))
                }
                postUi {
                    mTransferName = null
                    Toast.makeText(this, "Terunduh ke ~/Downloads/${item.name}",
                        Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                postUi {
                    mTransferName = null
                    Toast.makeText(this,
                        if (mTransferCancel) "Unduhan dibatalkan"
                        else "Gagal mengunduh: ${e.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun upload(uri: Uri) {
        val channel = mChannel ?: run {
            Toast.makeText(this, "Belum terhubung", Toast.LENGTH_SHORT).show()
            return
        }
        val name = queryDisplayName(uri) ?: "upload.bin"
        val remote = joinPath(mPath, name)
        executeIo {
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    channel.put(input, remote, progressMonitor(name))
                } ?: throw Exception("file lokal tidak bisa dibaca")
                postUi {
                    mTransferName = null
                    Toast.makeText(this, "Terunggah: $name", Toast.LENGTH_SHORT).show()
                }
                listRemote(mPath)
            } catch (e: Exception) {
                postUi {
                    mTransferName = null
                    Toast.makeText(this,
                        if (mTransferCancel) "Unggahan dibatalkan"
                        else "Gagal mengunggah: ${e.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) return cursor.getString(idx)
        }
        return uri.lastPathSegment
    }

    private fun rename(item: RemoteItem, newName: String) {
        val channel = mChannel ?: return
        executeIo {
            runCatching {
                channel.rename(joinPath(mPath, item.name), joinPath(mPath, newName))
            }.onSuccess { listRemote(mPath) }
                .onFailure {
                    postUi {
                        Toast.makeText(this, "Gagal rename: ${it.message}",
                            Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    private fun delete(item: RemoteItem) {
        val channel = mChannel ?: return
        executeIo {
            runCatching {
                if (item.isDir) channel.rmdir(joinPath(mPath, item.name))
                else channel.rm(joinPath(mPath, item.name))
            }.onSuccess { listRemote(mPath) }
                .onFailure {
                    postUi {
                        Toast.makeText(this, "Gagal hapus: ${it.message}",
                            Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Screen() {
        DisposableEffect(Unit) {
            onDispose { resolveHostKey(false) }
        }
        MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    Modifier.fillMaxSize()
                        .blurFocusBackground(mMoreOpen || mActionItem != null)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header: switch Lokal/SFTP + status
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(mStatus, color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono, maxLines = 1)
                            Text("SFTP", color = textMain, fontSize = 32.sp, lineHeight = 36.sp,
                                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                .padding(4.dp)
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) {
                                        startActivity(Intent(this@SftpActivity,
                                            FileBrowserActivity::class.java))
                                    }
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Text("Lokal", color = textDim, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Text("SFTP", color = Color(0xFF141313), fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }

                    // Host pills from saved profiles
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        mProfiles.forEach { profile ->
                            val active = profile.id == mActiveId
                            Row(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .then(
                                        if (active) Modifier.background(Color.White)
                                        else Modifier.glassSurface(
                                            RoundedCornerShape(999.dp), cornerRadius = 999.dp))
                                    .combinedClickable(
                                        role = Role.Button,
                                        onClick = { connect(profile) },
                                        onLongClick = {
                                            mEditProfile = profile
                                            mShowEditor = true
                                        }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(painterResource(R.drawable.ic_kaimux_dns),
                                    contentDescription = null,
                                    tint = if (active) Color(0xFF141313) else textDim,
                                    modifier = Modifier.size(14.dp))
                                Text(profile.name.ifEmpty { profile.host },
                                    color = if (active) Color(0xFF141313) else textMain,
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                    modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        Box(
                            Modifier.size(32.dp).clip(CircleShape)
                                .glassSurface(CircleShape, cornerRadius = 999.dp)
                                .clickable(role = Role.Button) {
                                    mEditProfile = SftpStore.Profile()
                                        .apply { id = UUID.randomUUID().toString() }
                                    mShowEditor = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_plus),
                                contentDescription = "Tambah host", tint = textMain,
                                modifier = Modifier.size(16.dp))
                        }
                    }

                    if (mProfiles.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_dns),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(28.dp))
                            Text("Belum ada host SFTP", color = textMain, fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text("Tambah host servermu untuk menjelajah file lewat SFTP.",
                                color = textDim, fontSize = 14.sp)
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .clickable(role = Role.Button) {
                                        mEditProfile = SftpStore.Profile()
                                            .apply { id = UUID.randomUUID().toString() }
                                        mShowEditor = true
                                    }
                                    .padding(horizontal = 20.dp, vertical = 10.dp)
                            ) {
                                Text("Tambah Host", color = Color(0xFF141313),
                                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    mError?.let { error ->
                        Text(error, color = Kaimux2026.Danger, fontSize = 13.sp,
                            fontFamily = Kaimux2026.Mono)
                    }

                    if (mStatus.startsWith("SSH")) {
                        // Breadcrumb
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                .clickable(role = Role.Button) {
                                    if (mPath != "/") listRemote(parentPath(mPath))
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_dns),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(14.dp))
                            Text(
                                "${activeProfile()?.host ?: ""} · $mPath",
                                color = textMain, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 8.dp))
                            Text("${mItems.size} item", color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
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
                                value = mSearch,
                                onValueChange = { mSearch = it },
                                singleLine = true,
                                textStyle = TextStyle(color = textMain, fontSize = 14.sp),
                                cursorBrush = SolidColor(Color.White),
                                modifier = Modifier.weight(1f).padding(start = 8.dp),
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (mSearch.isEmpty()) Text("Cari file di server…",
                                            color = textDim, fontSize = 14.sp)
                                        inner()
                                    }
                                }
                            )
                        }

                        // Actions: Unggah / Unduh / Sinkron(refresh)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionPill(R.drawable.ic_kaimux_upload, "Unggah") {
                                mUploadPicker.launch(arrayOf("*/*"))
                            }
                            ActionPill(R.drawable.ic_kaimux_download, "Unduh") {
                                val first = mItems.firstOrNull { !it.isDir }
                                if (first != null) download(first)
                                else Toast.makeText(this@SftpActivity,
                                    "Tidak ada file untuk diunduh", Toast.LENGTH_SHORT).show()
                            }
                            ActionPill(R.drawable.ic_kaimux_sync, "Sinkron") {
                                listRemote(mPath)
                                Toast.makeText(this@SftpActivity,
                                    "Daftar remote dimuat ulang", Toast.LENGTH_SHORT).show()
                            }
                        }

                        // Transfer banner (real transfer only)
                        mTransferName?.let { name ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(painterResource(R.drawable.ic_kaimux_swap_vert),
                                        contentDescription = null, tint = Color.White,
                                        modifier = Modifier.size(16.dp))
                                    Text(name, color = textMain, fontSize = 14.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(start = 8.dp))
                                    Text("$mTransferSpeed · $mTransferPct%",
                                        color = textDim, fontSize = 12.sp,
                                        fontFamily = Kaimux2026.Mono)
                                }
                                Box(
                                    Modifier.fillMaxWidth().height(6.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xFF353434))
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth(mTransferPct / 100f)
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color.White)
                                    )
                                }
                                Text("Batalkan", color = Kaimux2026.Danger, fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable(role = Role.Button) {
                                        mTransferCancel = true
                                    })
                            }
                        }

                        // Remote list
                        val shown = if (mSearch.isBlank()) mItems
                            else mItems.filter { it.name.contains(mSearch, ignoreCase = true) }
                        if (shown.isEmpty()) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_kaimux_folder),
                                    contentDescription = null, tint = textDim,
                                    modifier = Modifier.size(28.dp))
                                Text(
                                    if (mSearch.isBlank()) "Folder kosong"
                                    else "Tidak ada yang cocok dengan \"$mSearch\"",
                                    color = textDim, fontSize = 14.sp)
                            }
                        } else {
                            Column(
                                Modifier.fillMaxWidth()
                                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                    .padding(vertical = 4.dp)
                            ) {
                                shown.forEach { item ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .combinedClickable(
                                                role = Role.Button,
                                                onClick = {
                                                    if (item.isDir) listRemote(
                                                        joinPath(mPath, item.name))
                                                    else mActionItem = item
                                                },
                                                onLongClick = { mActionItem = item }
                                            )
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            painterResource(
                                                if (item.isDir) R.drawable.ic_kaimux_folder
                                                else if (isSecretName(item.name))
                                                    R.drawable.ic_kaimux_lock
                                                else R.drawable.ic_kaimux_file),
                                            contentDescription = null, tint = Color.White,
                                            modifier = Modifier.size(20.dp))
                                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                            Text(item.name + if (item.isDir) "/" else "",
                                                color = textMain, fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis)
                                            Text(
                                                item.permissions + " · " +
                                                    if (item.isDir) "folder"
                                                    else formatBytes(item.size),
                                                color = textDim, fontSize = 12.sp,
                                                fontFamily = Kaimux2026.Mono, maxLines = 1)
                                        }
                                        if (item.isDir) {
                                            Icon(painterResource(
                                                R.drawable.ic_kaimux_chevron_right),
                                                contentDescription = null, tint = textDim,
                                                modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                BottomNav()
                if (mMoreOpen) MoreSheet()
            }

            if (mShowEditor) HostEditor()
            mActionItem?.let { ActionSheet(it) }
            mHostKeyPrompt?.let { message ->
                AlertDialog(
                    onDismissRequest = {
                        resolveHostKey(false)
                    },
                    containerColor = Kaimux2026.Surface,
                    title = { Text("Verifikasi host key", color = textMain) },
                    text = {
                        Text(message, color = textDim, fontSize = 13.sp,
                            fontFamily = Kaimux2026.Mono)
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            resolveHostKey(true)
                        }) { Text("Percaya & lanjut", color = Color.White) }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            resolveHostKey(false)
                        }) { Text("Tolak", color = Kaimux2026.Danger) }
                    }
                )
            }
        }
    }

    private fun isSecretName(name: String): Boolean {
        val lower = name.lowercase()
        return lower == ".env" || lower.startsWith(".env.") ||
            lower.contains("secret") || lower.endsWith(".pem") || lower.endsWith(".key")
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
    private fun HostEditor() {
        val existing = mEditProfile ?: return
        var name by remember(existing.id) { mutableStateOf(existing.name) }
        var host by remember(existing.id) { mutableStateOf(existing.host) }
        var port by remember(existing.id) { mutableStateOf(existing.port.toString()) }
        var username by remember(existing.id) { mutableStateOf(existing.username) }
        var password by remember(existing.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { mShowEditor = false },
            containerColor = Kaimux2026.Surface,
            title = {
                Text(if (existing.host.isEmpty()) "Tambah Host" else "Edit Host",
                    color = textMain)
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nama") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(host, { host = it }, label = { Text("Hostname / IP") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(port, { port = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(username, { username = it }, label = { Text("Username") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        password, { password = it },
                        label = {
                            Text(if (existing.hasPassword())
                                "Password (kosong = tidak diganti)" else "Password")
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth())
                    Text(
                        if (existing.hasKey()) "Key file: tersimpan privat"
                        else "Pilih key file (opsional)",
                        color = Color.White, fontSize = 14.sp,
                        modifier = Modifier.clickable(role = Role.Button) {
                            mKeyPicker.launch(arrayOf("*/*"))
                        }.padding(vertical = 6.dp))
                    if (existing.host.isNotEmpty()) {
                        Text("Hapus host", color = Kaimux2026.Danger, fontSize = 14.sp,
                            modifier = Modifier.clickable(role = Role.Button) {
                                SftpStore.delete(this@SftpActivity, existing.id)
                                mProfiles = SftpStore.list(this@SftpActivity)
                                mShowEditor = false
                            }.padding(vertical = 6.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (host.isBlank() || username.isBlank()) {
                        Toast.makeText(this@SftpActivity,
                            "Hostname dan username wajib diisi", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    val profile = SftpStore.Profile().apply {
                        id = existing.id.ifEmpty { UUID.randomUUID().toString() }
                        this.name = name.trim().ifEmpty { host.trim() }
                        this.host = host.trim()
                        this.port = port.toIntOrNull() ?: 22
                        this.username = username.trim()
                        keyPath = existing.keyPath
                        passwordEnc = if (password.isNotEmpty())
                            SftpStore.encryptPassword(password) else existing.passwordEnc
                    }
                    SftpStore.save(this@SftpActivity, profile)
                    mProfiles = SftpStore.list(this@SftpActivity)
                    mShowEditor = false
                    connect(profile)
                }) { Text("Simpan & Hubungkan", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { mShowEditor = false }) {
                    Text("Batal", color = textDim)
                }
            }
        )
    }

    @Composable
    private fun ActionSheet(item: RemoteItem) {
        var renameDraft by remember(item.name) { mutableStateOf<String?>(null) }
        var confirmDelete by remember(item.name) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { mActionItem = null },
            containerColor = Kaimux2026.Surface,
            title = { Text(item.name, color = textMain, maxLines = 1) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        item.permissions + " · " +
                            if (item.isDir) "folder" else formatBytes(item.size) +
                            "\n" + joinPath(mPath, item.name),
                        color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                    if (!item.isDir) {
                        SheetAction("Unduh Lokal") {
                            mActionItem = null
                            download(item)
                        }
                    }
                    SheetAction("Buka SSH") {
                        val profile = activeProfile()
                        mActionItem = null
                        if (profile != null) {
                            startActivity(Intent(this@SftpActivity, TermuxActivity::class.java)
                                .putExtra(TermuxActivity.EXTRA_QUICK_COMMAND,
                                    "ssh -p ${profile.port} ${profile.username}@${profile.host}"))
                        }
                    }
                    if (renameDraft == null) {
                        SheetAction("Rename") { renameDraft = item.name }
                    } else {
                        OutlinedTextField(
                            renameDraft ?: "", { renameDraft = it },
                            label = { Text("Nama baru") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                        SheetAction("Simpan nama") {
                            val newName = renameDraft.orEmpty().trim()
                            mActionItem = null
                            if (newName.isNotEmpty() && newName != item.name) {
                                rename(item, newName)
                            }
                        }
                    }
                    if (!confirmDelete) {
                        Text("Hapus", color = Kaimux2026.Danger, fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { confirmDelete = true }
                                .padding(vertical = 12.dp))
                    } else {
                        Text("Yakin hapus ${item.name} dari server?",
                            color = Kaimux2026.Danger, fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 8.dp))
                        SheetAction("Ya, hapus permanen") {
                            mActionItem = null
                            delete(item)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mActionItem = null }) {
                    Text("Tutup", color = textDim)
                }
            }
        )
    }

    @Composable
    private fun SheetAction(label: String, onClick: () -> Unit) {
        Text(label, color = textMain, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { onClick() }
                .padding(vertical = 12.dp))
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
                                    0 -> BlurFocus.exitThen(this@SftpActivity) {
                                        startActivity(Intent(this@SftpActivity,
                                            TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@SftpActivity) {
                                        startActivity(Intent(this@SftpActivity,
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
                        AgentSettings.agentName(this@SftpActivity), false),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", true),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", false),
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
                                                this@SftpActivity, FileBrowserActivity::class.java))
                                            "Musik" -> startActivity(Intent(
                                                this@SftpActivity, MusicActivity::class.java))
                                            "GitHub" -> startActivity(Intent(
                                                this@SftpActivity,
                                                if (GitHubAuth.isConnected(this@SftpActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            "SFTP" -> startActivity(Intent(this@SftpActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(this@SftpActivity, SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(this@SftpActivity, VaultActivity::class.java))
                                            "Log" -> startActivity(Intent(this@SftpActivity, LogActivity::class.java))
                                            "Setelan" -> startActivity(Intent(
                                                this@SftpActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                            else -> startActivity(Intent(
                                                this@SftpActivity, AiActivity::class.java))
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

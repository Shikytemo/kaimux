package com.termux.app.home

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.TermuxActivity
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Kelola binary OpenCode CLI (unduh on-demand, verifikasi, pasang runtime,
 * luncurkan di terminal) tanpa membundel binary di dalam APK.
 */
class OpenCodeSettingsActivity : AppCompatActivity() {

    private var mStatus by mutableStateOf<OpenCodeManager.Status?>(null)
    private var mBusy by mutableStateOf(false)
    private var mProgress by mutableStateOf<OpenCodeManager.Progress?>(null)
    private var mActiveCancel: AtomicBoolean? = null
    private var mVerifyDialog by mutableStateOf<Pair<String, String>?>(null)
    private val mMain = Handler(Looper.getMainLooper())
    private val mExecutor: ExecutorService = Executors.newCachedThreadPool()
    private val mTasks = CopyOnWriteArrayList<Future<*>>()
    @Volatile private var mDestroyed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshStatus()
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        mDestroyed = true
        mActiveCancel?.set(true)
        mActiveCancel = null
        mTasks.forEach { runCatching { it.cancel(true) } }
        mTasks.clear()
        mExecutor.shutdownNow()
        mMain.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun submitIo(work: () -> Unit) {
        if (mDestroyed) return
        try {
            mTasks.add(mExecutor.submit { work() })
        } catch (_: Exception) {
        }
    }

    private fun postUi(block: () -> Unit) {
        if (mDestroyed || isFinishing || isDestroyed) return
        mMain.post {
            if (mDestroyed || isFinishing || isDestroyed) return@post
            block()
        }
    }

    private fun refreshStatus() {
        val ctx = applicationContext
        submitIo {
            val status = runCatching { OpenCodeManager.getStatus(ctx) }.getOrNull()
            if (status != null) postUi { mStatus = status }
        }
    }

    private fun startDownload() {
        if (mBusy || mDestroyed) return
        val cancel = AtomicBoolean(false)
        mActiveCancel = cancel
        mBusy = true
        mProgress = OpenCodeManager.Progress("check", 0, -1, -1, "Menyiapkan unduhan...")
        val ctx = applicationContext
        submitIo {
            try {
                OpenCodeManager.downloadAndInstall(
                    ctx,
                    OpenCodeManager.getChannel(ctx),
                    cancel
                ) { p ->
                    postUi {
                        if (mActiveCancel === cancel) mProgress = p
                    }
                }
                postUi {
                    if (mActiveCancel === cancel) mActiveCancel = null
                    mBusy = false
                    refreshStatus()
                    Toast.makeText(this@OpenCodeSettingsActivity,
                        "OpenCode selesai diunduh.", Toast.LENGTH_SHORT).show()
                }
            } catch (ie: InterruptedException) {
                postUi {
                    if (mActiveCancel === cancel) mActiveCancel = null
                    mBusy = false
                    mProgress = null
                    refreshStatus()
                    Toast.makeText(this@OpenCodeSettingsActivity,
                        "Unduhan dibatalkan.", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                postUi {
                    if (mActiveCancel === cancel) mActiveCancel = null
                    mBusy = false
                    mProgress = OpenCodeManager.Progress(
                        "error", 0, -1, -1,
                        e.message ?: "Gagal mengunduh OpenCode."
                    )
                    refreshStatus()
                }
            }
        }
    }

    private fun checkLatest() {
        if (mBusy || mDestroyed) return
        mBusy = true
        mProgress = OpenCodeManager.Progress("check", 0, -1, -1, "Mengecek rilis terbaru OpenCode...")
        val ctx = applicationContext
        submitIo {
            try {
                val info = OpenCodeManager.fetchLatestRelease(ctx, OpenCodeManager.getChannel(ctx))
                postUi {
                    mBusy = false
                    mProgress = null
                    refreshStatus()
                    Toast.makeText(
                        this@OpenCodeSettingsActivity,
                        "Versi terbaru: v${info.version} (${info.arch})",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                postUi {
                    mBusy = false
                    mProgress = null
                    Toast.makeText(
                        this@OpenCodeSettingsActivity,
                        "Gagal cek versi: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun runVerify() {
        if (mBusy || mDestroyed) return
        mBusy = true
        mProgress = OpenCodeManager.Progress("verify", 0, -1, -1, "Menjalankan opencode --version...")
        val ctx = applicationContext
        submitIo {
            try {
                val result = OpenCodeManager.verifyBinary(ctx)
                postUi {
                    mBusy = false
                    mProgress = null
                    refreshStatus()
                    val title = if (result.ok) {
                        "OpenCode v${result.version} berjalan"
                    } else {
                        "Uji jalankan gagal (exit ${result.exitCode})"
                    }
                    val body = result.output.ifBlank { "(tidak ada output)" }
                    mVerifyDialog = title to body
                }
            } catch (e: Exception) {
                postUi {
                    mBusy = false
                    mProgress = null
                    Toast.makeText(this@OpenCodeSettingsActivity,
                        "Uji jalankan gagal: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun repairLauncher() {
        if (mBusy || mDestroyed) return
        mBusy = true
        val ctx = applicationContext
        submitIo {
            try {
                OpenCodeManager.ensureLauncherAndLink(OpenCodeManager.detectArch())
                postUi {
                    mBusy = false
                    refreshStatus()
                    Toast.makeText(this@OpenCodeSettingsActivity,
                        "Launcher & symlink diperbarui.", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                postUi {
                    mBusy = false
                    Toast.makeText(this@OpenCodeSettingsActivity,
                        "Gagal: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openInTerminal(command: String) {
        val intent = Intent(this, TermuxActivity::class.java)
        intent.putExtra(TermuxActivity.EXTRA_QUICK_COMMAND, command)
        startActivity(intent)
    }

    @Composable
    private fun Screen() {
        val st = mStatus
        var channelDialog by remember { mutableStateOf(false) }
        var deleteDialog by remember { mutableStateOf(false) }

        if (st == null) {
            MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
                Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                    Kaimux2026.AmbientBackdrop()
                    Text(
                        "Memuat status OpenCode...",
                        color = Kaimux2026.TextDim,
                        fontSize = 13.sp,
                        fontFamily = Kaimux2026.Mono,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
            return
        }

        val badgeText: String
        val badgeColor: Color
        val badgeBg: Color
        when {
            !st.abiSupported -> {
                badgeText = "ABI TIDAK DIDUKUNG"
                badgeColor = Kaimux2026.Danger
                badgeBg = Kaimux2026.DangerBg.copy(alpha = 0.45f)
            }
            st.isReadyToRun() -> {
                badgeText = "SIAP DIPAKAI"
                badgeColor = Kaimux2026.Accent
                badgeBg = Kaimux2026.AccentDeep
            }
            st.installed && !st.hasGlibc -> {
                badgeText = "PERLU GLIBC"
                badgeColor = Color(0xFFFFD670)
                badgeBg = Color(0xFF4A3800)
            }
            else -> {
                badgeText = "BELUM DIUNDUH"
                badgeColor = Kaimux2026.TextDim
                badgeBg = Kaimux2026.SurfaceHigh
            }
        }

        MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .glassSurface(CircleShape, cornerRadius = 999.dp)
                                .clickable(role = Role.Button) { finish() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_kaimux_arrow_back),
                                contentDescription = "Kembali",
                                tint = Kaimux2026.TextMain,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                            Text(
                                "PORTINGAN OPENCODE",
                                color = Kaimux2026.TextDim,
                                fontSize = 10.5.sp,
                                letterSpacing = 1.2.sp,
                                fontFamily = Kaimux2026.Mono,
                                maxLines = 1
                            )
                            Text(
                                "OpenCode CLI",
                                color = Kaimux2026.TextMain,
                                fontSize = 21.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = Kaimux2026.Sans,
                                maxLines = 1
                            )
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(badgeBg)
                                .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                badgeText,
                                color = badgeColor,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = Kaimux2026.Mono,
                                maxLines = 1
                            )
                        }
                    }

                    // Hero status & download card
                    GroupCard {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                if (st.installed) {
                                    "Terpasang v${st.version.ifBlank { "?" }} (${st.arch})"
                                } else {
                                    "Binary belum diunduh (${st.arch})"
                                },
                                color = Kaimux2026.TextMain,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = Kaimux2026.Sans
                            )
                            val subtitle = buildString {
                                if (st.installed) {
                                    append(OpenCodeManager.formatBytes(st.sizeBytes))
                                    if (st.source.isNotBlank()) append(" · ${st.source}")
                                    if (st.hasUpdate()) {
                                        append("\nTersedia pembaruan v${st.latestKnownVersion}")
                                    }
                                } else {
                                    append("Binary OpenCode tidak dibundel dalam APK agar ukuran tetap kecil. Unduh langsung dari GitHub / npm saat diperlukan.")
                                    if (st.latestKnownVersion.isNotBlank()) {
                                        append("\nVersi terbaru: v${st.latestKnownVersion}")
                                    }
                                }
                            }
                            Text(
                                subtitle,
                                color = Kaimux2026.TextDim,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = Kaimux2026.Mono
                            )

                            val progress = mProgress
                            if (progress != null) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Kaimux2026.SurfaceLowest)
                                        .border(1.dp, Kaimux2026.Hairline, RoundedCornerShape(12.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            progress.message,
                                            color = if (progress.phase == "error") Kaimux2026.Danger
                                            else Kaimux2026.TextMain,
                                            fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (mBusy && progress.percent >= 0) {
                                            Text(
                                                "${progress.percent}%",
                                                color = Kaimux2026.Accent,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = Kaimux2026.Mono
                                            )
                                        }
                                    }
                                    if (mBusy) {
                                        if (progress.percent >= 0) {
                                            LinearProgressIndicator(
                                                progress = { progress.percent / 100f },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                                    .clip(RoundedCornerShape(999.dp)),
                                                color = Kaimux2026.Accent,
                                                trackColor = Kaimux2026.SurfaceHigh
                                            )
                                        } else {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                                    .clip(RoundedCornerShape(999.dp)),
                                                color = Kaimux2026.Accent,
                                                trackColor = Kaimux2026.SurfaceHigh
                                            )
                                        }
                                    }
                                }
                            } else if (st.lastError.isNotBlank()) {
                                Text(
                                    "Error terakhir: ${st.lastError}",
                                    color = Kaimux2026.Danger,
                                    fontSize = 11.5.sp,
                                    fontFamily = Kaimux2026.Mono
                                )
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (mBusy && mActiveCancel != null) {
                                    PillButton(
                                        label = "Batal",
                                        icon = R.drawable.ic_kaimux_close,
                                        bg = Kaimux2026.DangerBg.copy(alpha = 0.7f),
                                        fg = Kaimux2026.Danger,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        mActiveCancel?.set(true)
                                    }
                                } else {
                                    val dlLabel = when {
                                        !st.installed -> "Unduh Binary"
                                        st.hasUpdate() -> "Perbarui v${st.latestKnownVersion}"
                                        else -> "Unduh Ulang"
                                    }
                                    PillButton(
                                        label = dlLabel,
                                        icon = R.drawable.ic_kaimux_download,
                                        bg = Kaimux2026.Accent,
                                        fg = Color(0xFF003923),
                                        enabled = st.abiSupported && !mBusy,
                                        modifier = Modifier.weight(1f)
                                    ) { startDownload() }
                                }

                                if (st.installed) {
                                    PillButton(
                                        label = "Buka TUI",
                                        icon = R.drawable.ic_kaimux_terminal,
                                        bg = Kaimux2026.AccentDeep,
                                        fg = Kaimux2026.Accent,
                                        enabled = !mBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        openInTerminal(OpenCodeManager.launchCommand())
                                    }
                                }
                            }
                        }
                    }

                    // Runtime diagnostics
                    GroupLabel("RUNTIME ANDROID")
                    GroupCard {
                        StatusRow(
                            title = "Binary OpenCode",
                            subtitle = st.binaryPath,
                            ok = st.installed,
                            statusLabel = if (st.installed) "ADA" else "BELUM"
                        )
                        Hairline()
                        StatusRow(
                            title = "glibc Loader",
                            subtitle = if (st.hasGlibc) st.glibcLoaderPath else "Wajib untuk binary Linux Bun",
                            ok = st.hasGlibc,
                            statusLabel = if (st.hasGlibc) "SIAP" else "BELUM"
                        )
                        if (!st.hasGlibc) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                            ) {
                                PillButton(
                                    label = "Pasang glibc di Terminal",
                                    icon = R.drawable.ic_kaimux_terminal,
                                    bg = Kaimux2026.SurfaceHigh,
                                    fg = Kaimux2026.Accent,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    openInTerminal(OpenCodeManager.installRuntimeCommand())
                                }
                            }
                        }
                        Hairline()
                        StatusRow(
                            title = "patchelf",
                            subtitle = if (st.hasPatchelf) "Siap patch interpreter ELF" else "Opsional (fallback ld-linux aktif)",
                            ok = st.hasPatchelf,
                            statusLabel = if (st.hasPatchelf) "SIAP" else "OPSIONAL",
                            neutral = !st.hasPatchelf
                        )
                        Hairline()
                        StatusRow(
                            title = "Perintah 'opencode'",
                            subtitle = if (st.prefixLinked) st.prefixBinPath else "Launcher: ${st.launcherPath}",
                            ok = st.prefixLinked || st.launcherReady,
                            statusLabel = if (st.prefixLinked) "TERHUBUNG" else if (st.launcherReady) "LOKAL" else "BELUM"
                        )
                    }

                    // Actions & Settings
                    GroupLabel("PENGATURAN & AKSI")
                    GroupCard {
                        ActionRow(
                            icon = R.drawable.ic_kaimux_deployed_code,
                            title = "Sumber unduhan",
                            subtitle = OpenCodeManager.channelLabel(st.channel)
                        ) { channelDialog = true }
                        Hairline()
                        ActionRow(
                            icon = R.drawable.ic_kaimux_refresh,
                            title = "Cek versi terbaru",
                            subtitle = if (st.latestKnownVersion.isNotBlank())
                                "Terakhir dicek: v${st.latestKnownVersion}"
                            else "Periksa GitHub & npm"
                        ) { checkLatest() }
                        Hairline()
                        ActionRow(
                            icon = R.drawable.ic_kaimux_verified,
                            title = "Uji jalankan (--version)",
                            subtitle = "Verifikasi binary & runtime glibc"
                        ) { runVerify() }
                        Hairline()
                        ActionRow(
                            icon = R.drawable.ic_kaimux_tune,
                            title = "Perbaiki launcher & symlink",
                            subtitle = "Tulis ulang wrapper tanpa unduh ulang"
                        ) { repairLauncher() }
                        if (st.installed) {
                            Hairline()
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !mBusy, role = Role.Button) {
                                        deleteDialog = true
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_delete),
                                    contentDescription = null,
                                    tint = Kaimux2026.Danger,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    "Hapus binary OpenCode",
                                    color = Kaimux2026.Danger,
                                    fontSize = 14.sp,
                                    fontFamily = Kaimux2026.Sans,
                                    modifier = Modifier.padding(start = 12.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (channelDialog) {
                AlertDialog(
                    onDismissRequest = { channelDialog = false },
                    containerColor = Kaimux2026.Surface,
                    title = {
                        Text("Sumber unduhan", color = Kaimux2026.TextMain, fontFamily = Kaimux2026.Sans)
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OpenCodeManager.availableChannels().forEach { ch ->
                                val selected = ch == st.channel
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) Kaimux2026.AccentDeep else Kaimux2026.SurfaceLowest)
                                        .border(
                                            1.dp,
                                            if (selected) Kaimux2026.Accent else Kaimux2026.Hairline,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            val ctx = applicationContext
                                            submitIo {
                                                runCatching { OpenCodeManager.setChannel(ctx, ch) }
                                                postUi { refreshStatus() }
                                            }
                                            channelDialog = false
                                        }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        OpenCodeManager.channelLabel(ch),
                                        color = if (selected) Kaimux2026.Accent else Kaimux2026.TextMain,
                                        fontSize = 13.5.sp,
                                        fontFamily = Kaimux2026.Sans,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected) {
                                        Icon(
                                            painterResource(R.drawable.ic_kaimux_check),
                                            contentDescription = null,
                                            tint = Kaimux2026.Accent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { channelDialog = false }) {
                            Text("Tutup", color = Kaimux2026.Accent)
                        }
                    }
                )
            }

            if (deleteDialog) {
                AlertDialog(
                    onDismissRequest = { deleteDialog = false },
                    containerColor = Kaimux2026.Surface,
                    title = {
                        Text("Hapus binary OpenCode?", color = Kaimux2026.TextMain, fontFamily = Kaimux2026.Sans)
                    },
                    text = {
                        Text(
                            "Ini akan menghapus binary (~${OpenCodeManager.formatBytes(st.sizeBytes)}) dari perangkat. Anda bisa mengunduhnya lagi kapan saja dari halaman ini.",
                            color = Kaimux2026.TextDim,
                            fontSize = 13.sp,
                            fontFamily = Kaimux2026.Sans
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            deleteDialog = false
                            mProgress = null
                            val ctx = applicationContext
                            submitIo {
                                val deleted = runCatching {
                                    OpenCodeManager.deleteBinary(ctx)
                                }.getOrDefault(false)
                                postUi {
                                    refreshStatus()
                                    Toast.makeText(
                                        this@OpenCodeSettingsActivity,
                                        if (deleted) "Binary OpenCode dihapus."
                                        else "Gagal menghapus binary OpenCode.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }) {
                            Text("Hapus", color = Kaimux2026.Danger)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { deleteDialog = false }) {
                            Text("Batal", color = Kaimux2026.TextDim)
                        }
                    }
                )
            }

            mVerifyDialog?.let { (title, body) ->
                AlertDialog(
                    onDismissRequest = { mVerifyDialog = null },
                    containerColor = Kaimux2026.Surface,
                    title = {
                        Text(title, color = Kaimux2026.TextMain, fontFamily = Kaimux2026.Sans)
                    },
                    text = {
                        Text(
                            body,
                            color = Kaimux2026.TextDim,
                            fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { mVerifyDialog = null }) {
                            Text("OK", color = Kaimux2026.Accent)
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun GroupLabel(text: String) {
        Text(
            text,
            color = Kaimux2026.TextDim,
            fontSize = 11.5.sp,
            letterSpacing = 1.6.sp,
            fontFamily = Kaimux2026.Mono,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
        )
    }

    @Composable
    private fun GroupCard(content: @Composable () -> Unit) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Kaimux2026.Surface.copy(alpha = 0.88f))
                .border(1.dp, Kaimux2026.Hairline, RoundedCornerShape(18.dp))
        ) {
            content()
        }
    }

    @Composable
    private fun Hairline() {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Kaimux2026.Hairline.copy(alpha = 0.6f))
        )
    }

    @Composable
    private fun PillButton(
        label: String,
        icon: Int,
        bg: Color,
        fg: Color,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        onClick: () -> Unit
    ) {
        Row(
            modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (enabled) bg else Kaimux2026.SurfaceHigh)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = if (enabled) fg else Kaimux2026.TextDim,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                label,
                color = if (enabled) fg else Kaimux2026.TextDim,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = Kaimux2026.Sans,
                maxLines = 1
            )
        }
    }

    @Composable
    private fun StatusRow(
        title: String,
        subtitle: String,
        ok: Boolean,
        statusLabel: String,
        neutral: Boolean = false
    ) {
        val color = when {
            ok -> Kaimux2026.Accent
            neutral -> Kaimux2026.TextDim
            else -> Color(0xFFFFD670)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = Kaimux2026.TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = Kaimux2026.Sans
                )
                Text(
                    subtitle,
                    color = Kaimux2026.TextDim,
                    fontSize = 11.sp,
                    fontFamily = Kaimux2026.Mono,
                    maxLines = 2
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                statusLabel,
                color = color,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = Kaimux2026.Mono
            )
        }
    }

    @Composable
    private fun ActionRow(
        icon: Int,
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !mBusy, role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = Kaimux2026.TextMain,
                modifier = Modifier.size(18.dp)
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    title,
                    color = Kaimux2026.TextMain,
                    fontSize = 14.sp,
                    fontFamily = Kaimux2026.Sans
                )
                Text(
                    subtitle,
                    color = Kaimux2026.TextDim,
                    fontSize = 11.5.sp,
                    fontFamily = Kaimux2026.Mono,
                    maxLines = 1
                )
            }
            Icon(
                painterResource(R.drawable.ic_kaimux_chevron_right),
                contentDescription = null,
                tint = Kaimux2026.TextDim,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

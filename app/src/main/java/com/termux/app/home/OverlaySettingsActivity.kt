package com.termux.app.home

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.TermuxActivity

/**
 * Glass settings + interactive preview for Overlay Mengambang.
 * Real permission/service state drives the status card; the preview below is
 * explicitly labelled as sample data (pratinjau) and never claims to be live.
 */
class OverlaySettingsActivity : AppCompatActivity() {

    private var mPermission by mutableStateOf(false)
    private var mRunning by mutableStateOf(false)
    private var mEnabled by mutableStateOf(false)
    private var mPendingEnable = false
    private var mPreviewGen = 0
    private val mHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (mPendingEnable && mPermission) {
            mPendingEnable = false
            if (!OverlayService.start(this)) {
                previewToast(getString(R.string.kaimux_overlay_start_failed))
            }
            refreshStatus()
        }
    }

    override fun onDestroy() {
        mHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun refreshStatus() {
        mPermission = OverlayService.hasPermission(this)
        mRunning = OverlayService.isRunning()
        mEnabled = OverlayService.isEnabled(this)
    }

    private fun requestPermission() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (e2: Exception) {
                previewToast("Tidak bisa membuka pengaturan izin: ${e2.message}")
            }
        }
    }

    private fun enableOverlay() {
        refreshStatus()
        if (!mPermission) {
            mPendingEnable = true
            requestPermission()
            return
        }
        if (OverlayService.start(this)) {
            refreshStatus()
        } else {
            previewToast(getString(R.string.kaimux_overlay_start_failed))
        }
    }

    private fun disableOverlay() {
        OverlayService.stop(this)
        refreshStatus()
    }

    private fun minimizeOverlay() {
        OverlayService.collapse(this)
        refreshStatus()
    }

    private fun openTerminal() {
        try {
            startActivity(
                Intent(this, TermuxActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (e: Exception) {
            previewToast("Gagal membuka terminal: ${e.message}")
        }
    }

    private fun openAgent() {
        try {
            val intent = Intent(this, AiActivity::class.java)
            if (!AiProviderStore.active(this).isConfigured()) {
                intent.putExtra(AiActivity.EXTRA_OPEN_PANEL, "profiles")
            }
            startActivity(intent)
        } catch (e: Exception) {
            previewToast("Gagal membuka Agent: ${e.message}")
        }
    }

    private fun openMusic() {
        try {
            startActivity(Intent(this, MusicActivity::class.java))
        } catch (e: Exception) {
            previewToast("Gagal membuka musik: ${e.message}")
        }
    }

    private fun previewToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    @Composable
    private fun Screen() {
        val previewState = remember {
            OverlayUiState().apply {
                expanded = true
                tab = 0
                uptime = "02:14"
                terminalAvailable = true
                terminalLines = listOf(
                    OverlayTerminalLine("\$ npm run dev", true),
                    OverlayTerminalLine("VITE v6.2.0  ready in 412 ms", false),
                    OverlayTerminalLine("  ➜  Local: http://localhost:5173/", false)
                )
                agnesConfigured = true
                agnesReply = "Contoh jawaban Agent untuk pratinjau. Tidak ada permintaan sungguhan yang dikirim."
                agnesCommand = "npm run dev"
                musicHasTrack = true
                musicTitle = "Contoh Lagu"
                musicArtist = "Contoh Artis"
                musicPlaying = true
                musicPositionMs = 84_000
                musicDurationMs = 180_000
            }
        }
        val previewActions = remember {
            object : OverlayActions {
                override fun onExpand() {
                    previewState.expanded = true
                }

                override fun onCollapse() {
                    previewState.expanded = false
                }

                override fun onTab(index: Int) {
                    previewState.tab = index
                }

                override fun onDrag(dx: Float, dy: Float) {
                    // Preview stage keeps the window clamped in place.
                }

                override fun onDragEnd() {
                }

                override fun onTerminalCtrlC() {
                    this@OverlaySettingsActivity.previewToast(
                        "Pratinjau: ^C tidak dikirim ke terminal sungguhan"
                    )
                }

                override fun onTerminalClear() {
                    previewState.terminalLines = emptyList()
                    previewState.terminalCleared = true
                }

                override fun onTerminalOpen() {
                    previewState.expanded = false
                    openTerminal()
                }

                override fun onAgnesInput(value: String) {
                    previewState.agnesInput = value
                }

                override fun onAgnesSend() {
                    val q = previewState.agnesInput.trim()
                    if (q.isEmpty() || previewState.agnesLoading) return
                    previewState.agnesInput = ""
                    previewState.agnesLoading = true
                    previewState.agnesError = ""
                    previewState.agnesReply = ""
                    previewState.agnesCommand = ""
                    val gen = ++mPreviewGen
                    mHandler.postDelayed({
                        if (gen != mPreviewGen) return@postDelayed
                        previewState.agnesLoading = false
                        previewState.agnesReply =
                            "Pratinjau: pertanyaan \"$q\" tidak dikirim ke Agent. " +
                                "Gunakan overlay asli untuk bertanya."
                        previewState.agnesCommand = ""
                    }, 600L)
                }

                override fun onAgnesCancel() {
                    ++mPreviewGen
                    previewState.agnesLoading = false
                    previewState.agnesError = "Pratinjau: dibatalkan"
                    previewState.agnesReply = ""
                    previewState.agnesCommand = ""
                }

                override fun onAgnesPaste() {
                    this@OverlaySettingsActivity.previewToast(
                        "Pratinjau: perintah tidak ditempel ke terminal"
                    )
                }

                override fun onAgnesOpen() {
                    openAgent()
                }

                override fun onMusicPrev() {
                    this@OverlaySettingsActivity.previewToast(
                        "Pratinjau: lagu sebelumnya hanya contoh"
                    )
                }

                override fun onMusicToggle() {
                    previewState.musicPlaying = !previewState.musicPlaying
                }

                override fun onMusicNext() {
                    this@OverlaySettingsActivity.previewToast(
                        "Pratinjau: lagu berikutnya hanya contoh"
                    )
                }

                override fun onMusicOpen() {
                    openMusic()
                }
            }
        }

        MaterialTheme(
            colorScheme = Kaimux2026.ColorScheme,
            typography = Kaimux2026.Typography
        ) {
            Box(Modifier.fillMaxSize().background(Kaimux2026.Bg)) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    OverlayHeader(
                        expanded = previewState.expanded,
                        onBack = { finish() },
                        onTogglePreview = {
                            previewState.expanded = !previewState.expanded
                        }
                    )

                    StatusCard(
                        permission = mPermission,
                        running = mRunning,
                        enabled = mEnabled,
                        onAllow = { requestPermission() },
                        onEnable = { enableOverlay() },
                        onDisable = { disableOverlay() },
                        onMinimize = { minimizeOverlay() }
                    )

                    PreviewCard(previewState, previewActions)
                }
            }
        }
    }
}

@Composable
private fun OverlayHeader(
    expanded: Boolean,
    onBack: () -> Unit,
    onTogglePreview: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Kaimux2026.SurfaceHigh)
                .border(1.dp, Kaimux2026.Hairline, CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_arrow_back),
                contentDescription = stringResource(R.string.kaimux_overlay_back),
                tint = Kaimux2026.TextMain,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = stringResource(R.string.kaimux_overlay_title),
                color = Kaimux2026.TextMain,
                fontSize = 16.sp,
                fontFamily = Kaimux2026.Sans,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.kaimux_overlay_subtitle),
                color = Kaimux2026.TextDim,
                fontSize = 12.sp,
                fontFamily = Kaimux2026.Mono
            )
        }
        val label = stringResource(
            if (expanded) R.string.kaimux_overlay_preview_collapse
            else R.string.kaimux_overlay_preview_expand
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Kaimux2026.SurfaceHigh)
                .border(1.dp, Kaimux2026.Hairline, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onTogglePreview)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                color = Kaimux2026.TextMain,
                fontSize = 12.sp,
                fontFamily = Kaimux2026.Mono,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun StatusCard(
    permission: Boolean,
    running: Boolean,
    enabled: Boolean,
    onAllow: () -> Unit,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onMinimize: () -> Unit
) {
    val title = when {
        running -> stringResource(R.string.kaimux_overlay_running)
        permission -> stringResource(R.string.kaimux_overlay_ready)
        else -> stringResource(R.string.kaimux_overlay_permission_missing)
    }
    val hint = when {
        running -> stringResource(R.string.kaimux_overlay_running_hint)
        permission -> stringResource(R.string.kaimux_overlay_ready_hint)
        else -> stringResource(R.string.kaimux_overlay_permission_hint)
    }
    val dotColor = when {
        running -> Kaimux2026.Accent
        permission -> Kaimux2026.TextDim
        else -> Kaimux2026.Danger
    }
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape, cornerRadius = 24.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = title,
                color = Kaimux2026.TextMain,
                fontSize = 14.sp,
                fontFamily = Kaimux2026.Sans,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = hint,
            color = Kaimux2026.TextDim,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = Kaimux2026.Mono
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when {
                !permission -> {
                    PrimaryButton(stringResource(R.string.kaimux_overlay_allow), onAllow)
                    if (running || enabled) {
                        SecondaryButton(stringResource(R.string.kaimux_overlay_disable), onDisable)
                    }
                }
                running -> {
                    PrimaryButton(stringResource(R.string.kaimux_overlay_disable), onDisable)
                    SecondaryButton(stringResource(R.string.kaimux_overlay_minimize), onMinimize)
                }
                else -> {
                    PrimaryButton(stringResource(R.string.kaimux_overlay_enable), onEnable)
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Kaimux2026.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = Color(0xFF141313),
            fontSize = 12.sp,
            fontFamily = Kaimux2026.Mono,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SecondaryButton(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(Kaimux2026.SurfaceHigh.copy(alpha = 0.9f))
            .border(1.dp, Kaimux2026.Hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = Kaimux2026.TextMain,
            fontSize = 12.sp,
            fontFamily = Kaimux2026.Mono,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun PreviewCard(state: OverlayUiState, actions: OverlayActions) {
    val cardShape = RoundedCornerShape(24.dp)
    val stageShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(cardShape, cornerRadius = 24.dp)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.kaimux_overlay_preview_label),
                color = Kaimux2026.TextDim,
                fontSize = 11.sp,
                fontFamily = Kaimux2026.Mono,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (state.expanded) Kaimux2026.Accent else Kaimux2026.Hairline)
                )
                Text(
                    text = if (state.expanded) "Jendela mini" else "Kapsul",
                    color = Kaimux2026.TextDim,
                    fontSize = 11.sp,
                    fontFamily = Kaimux2026.Mono
                )
            }
        }

        // Host app layer + real overlay components in preview mode.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .clip(stageShape)
                .background(Color(0xFF0E0E0E))
                .border(1.dp, Kaimux2026.Hairline, stageShape)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Kaimux2026.SurfaceHigh)
                    )
                    Text(
                        text = stringResource(R.string.kaimux_overlay_host_app),
                        color = Kaimux2026.TextDim,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth(0.72f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Kaimux2026.SurfaceHigh)
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.55f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Kaimux2026.SurfaceHighest.copy(alpha = 0.6f))
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(76.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Kaimux2026.SurfaceHigh.copy(alpha = 0.6f))
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.85f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Kaimux2026.SurfaceHigh.copy(alpha = 0.7f))
                )
            }
            if (state.expanded) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    OverlayMiniWindow(state, actions)
                }
            } else {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                ) {
                    OverlayPill(state, actions)
                }
            }
        }

        Text(
            text = stringResource(R.string.kaimux_overlay_preview_note),
            color = Kaimux2026.TextDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontFamily = Kaimux2026.Mono
        )
    }
}

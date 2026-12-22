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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import com.termux.R
import com.termux.app.TermuxActivity
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val SERVICES_CONNECT_TIMEOUT_MS = 10_000
private const val SERVICES_READ_TIMEOUT_MS = 15_000

/**
 * Layanan / Kontainer & Proses (Stitch design, Kaii 2026-12-18).
 * Real data over the active SSH session: Docker, PM2, systemd.
 * Control actions always confirm first and report real output.
 */
class ServicesActivity : AppCompatActivity() {

    private data class Service(
        val name: String, val runtime: String, val active: Boolean,
        val status: String, val port: String, val cpu: String,
        val ram: String, val uptime: String
    )

    private val mExecutor = Executors.newCachedThreadPool()
    private val mTimeoutExecutor = Executors.newSingleThreadScheduledExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    @Volatile private var mAlive = true
    @Volatile private var mRefreshGen = 0
    private var mServices by mutableStateOf<List<Service>>(emptyList())
    private var mRuntimes by mutableStateOf<List<String>>(emptyList())
    private var mSearch by mutableStateOf("")
    private var mFilter by mutableStateOf("Semua")
    private var mDetail by mutableStateOf<Service?>(null)
    private var mConfirm by mutableStateOf<Pair<Service, String>?>(null)
    private var mMoreOpen by mutableStateOf(false)
    private var mError by mutableStateOf<String?>(null)
    private var mLoading by mutableStateOf(false)

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        mAlive = false
        mRefreshGen++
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

    private fun activeProfile(): SftpStore.Profile? =
        SftpStore.list(this).firstOrNull {
            SshSessions.sessions[it.id]?.isConnected == true
        }

    private fun execRemote(session: Session, command: String): Pair<Int, String> {
        val channel = session.openChannel("exec") as ChannelExec
        val timedOut = AtomicBoolean(false)
        var timeoutTask: ScheduledFuture<*>? = null
        try {
            channel.setCommand(command)
            val errBuf = ByteArrayOutputStream()
            channel.setErrStream(errBuf)
            channel.connect(SERVICES_CONNECT_TIMEOUT_MS)
            timeoutTask = try {
                mTimeoutExecutor.schedule({
                    timedOut.set(true)
                    runCatching { channel.disconnect() }
                }, SERVICES_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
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
            val errText = errBuf.toByteArray().toString(Charsets.UTF_8)
            val exit = channel.exitStatus
            return exit to (out + errText).trim()
        } finally {
            timeoutTask?.cancel(false)
            runCatching { channel.disconnect() }
        }
    }

    private fun refresh() {
        if (!mAlive) return
        val profile = activeProfile() ?: return
        val session = SshSessions.sessions[profile.id] ?: return
        val gen = ++mRefreshGen
        mLoading = true
        executeIo {
            if (gen != mRefreshGen) return@executeIo
            val services = ArrayList<Service>()
            val runtimes = ArrayList<String>()
            var error: String? = null
            try {
                // Docker
                val dockerCheck = execRemote(session, "command -v docker")
                if (dockerCheck.second.isNotEmpty()) {
                    runtimes.add("Docker")
                    val ps = execRemote(session,
                        "docker ps -a --format '{{.Names}}|{{.Status}}|{{.Ports}}' 2>/dev/null")
                    val stats = execRemote(session,
                        "docker stats --no-stream --format '{{.Name}}|{{.CPUPerc}}|{{.MemUsage}}' 2>/dev/null")
                    val statMap = stats.second.lines().mapNotNull {
                        val parts = it.split("|")
                        if (parts.size >= 3) parts[0] to (parts[1] to parts[2]) else null
                    }.toMap()
                    ps.second.lines().filter { it.contains("|") }.forEach { line ->
                        val parts = line.split("|")
                        val name = parts[0]
                        val status = parts.getOrNull(1) ?: ""
                        val ports = parts.getOrNull(2) ?: ""
                        val stat = statMap[name]
                        services.add(Service(name, "Docker",
                            status.startsWith("Up", true), status,
                            ports.ifEmpty { "-" },
                            stat?.first ?: "-", stat?.second ?: "-", status))
                    }
                }
                // PM2
                val pm2Check = execRemote(session, "command -v pm2")
                if (pm2Check.second.isNotEmpty()) {
                    runtimes.add("PM2")
                    val jlist = execRemote(session, "pm2 jlist 2>/dev/null")
                    runCatching {
                        val arr = JSONArray(jlist.second.substringAfter('[')
                            .let { "[$it" })
                        for (i in 0 until arr.length()) {
                            val item = arr.getJSONObject(i)
                            val env = item.optJSONObject("pm2_env")
                            val monit = item.optJSONObject("monit")
                            val status = env?.optString("status", "") ?: ""
                            val uptimeMs = env?.optLong("pm_uptime", 0) ?: 0
                            val uptime = if (uptimeMs > 0) {
                                val secs = (System.currentTimeMillis() - uptimeMs) / 1000
                                "${secs / 3600}j ${(secs % 3600) / 60}m"
                            } else "-"
                            services.add(Service(
                                item.optString("name", "?"), "PM2",
                                status == "online", status, "-",
                                (monit?.optDouble("cpu", 0.0)?.toInt()?.toString() ?: "-") + "%",
                                ((monit?.optLong("memory", 0) ?: 0) / 1048576).toString() + " MB",
                                uptime))
                        }
                    }
                }
                // systemd (user + system relevant units)
                val sysCheck = execRemote(session, "command -v systemctl")
                if (sysCheck.second.isNotEmpty()) {
                    runtimes.add("Systemd")
                    val units = execRemote(session,
                        "(systemctl list-units --type=service --all --no-legend --no-pager 2>/dev/null; " +
                        "systemctl --user list-units --type=service --all --no-legend --no-pager 2>/dev/null) | head -60")
                    units.second.lines().filter { it.contains(".service") }
                        .forEach { line ->
                            val parts = line.trim().removePrefix("\u25cf").trim().split(Regex("\\s+"))
                            if (parts.size < 4) return@forEach
                            val name = parts[0].removeSuffix(".service")
                            val activeState = parts[2]
                            val subState = parts[3]
                            services.add(Service(name, "Systemd",
                                activeState == "active",
                                "$activeState ($subState)", "-", "-", "-", "-"))
                        }
                }
            } catch (e: Exception) {
                error = "Gagal membaca layanan: ${e.message}"
            }
            if (!mAlive || gen != mRefreshGen) return@executeIo
            postUi {
                if (gen != mRefreshGen) return@postUi
                mServices = services
                mRuntimes = runtimes
                mError = error
                mLoading = false
                mDetail = mDetail?.let { old ->
                    services.firstOrNull { it.name == old.name && it.runtime == old.runtime }
                }
            }
        }
    }

    private fun control(service: Service, action: String) {
        val profile = activeProfile() ?: return
        val session = SshSessions.sessions[profile.id] ?: return
        val command = when (service.runtime) {
            "Docker" -> "docker $action ${service.name}"
            "PM2" -> "pm2 $action ${service.name}"
            else -> "systemctl $action ${service.name} 2>/dev/null || " +
                "systemctl --user $action ${service.name}"
        }
        executeIo {
            val result = runCatching { execRemote(session, command) }
            postUi {
                val (exit, output) = result.getOrNull() ?: (-1 to
                    (result.exceptionOrNull()?.message ?: "gagal"))
                Toast.makeText(this,
                    if (exit == 0) "${service.name}: $action berhasil"
                    else "${service.name}: $action gagal — ${output.take(200)}",
                    Toast.LENGTH_LONG).show()
                refresh()
            }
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
                    val profile = activeProfile()
                    val activeCount = mServices.count { it.active }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (profile == null) "BELUM ADA HOST TERHUBUNG"
                                else "${(profile.name.ifEmpty { profile.host }).uppercase()} · $activeCount AKTIF",
                                color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                            Text("Layanan", color = textMain, fontSize = 32.sp,
                                lineHeight = 36.sp, fontFamily = Kaimux2026.Sans,
                                fontWeight = FontWeight.Bold)
                        }
                        // Toggle Layanan | Log
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                .padding(4.dp)
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Layanan", color = Color(0xFF141313), fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) {
                                        startActivity(Intent(this@ServicesActivity,
                                            LogActivity::class.java))
                                    }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Log", color = textDim, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }

                    if (profile == null) {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_deployed_code),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(28.dp))
                            Text("Belum ada host SSH terhubung", color = textMain,
                                fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("Hubungkan host di SSH Manager untuk melihat " +
                                "Docker, PM2, dan systemd di server itu.",
                                color = textDim, fontSize = 14.sp)
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .clickable(role = Role.Button) {
                                        startActivity(Intent(this@ServicesActivity,
                                            SshManagerActivity::class.java))
                                    }
                                    .padding(horizontal = 20.dp, vertical = 10.dp)
                            ) {
                                Text("Ke SSH Manager", color = Color(0xFF141313),
                                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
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
                                        if (mSearch.isEmpty()) Text("Cari nama atau port…",
                                            color = textDim, fontSize = 14.sp)
                                        inner()
                                    }
                                }
                            )
                        }
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            (listOf("Semua") + listOf("Docker", "PM2", "Systemd"))
                                .forEach { filter ->
                                    val active = mFilter == filter
                                    val available = filter == "Semua" ||
                                        mRuntimes.contains(filter)
                                    Box(
                                        Modifier.clip(RoundedCornerShape(999.dp))
                                            .then(if (active) Modifier.background(Color.White)
                                                else Modifier.glassSurface(
                                                    RoundedCornerShape(999.dp),
                                                    cornerRadius = 999.dp))
                                            .clickable(role = Role.Button) {
                                                mFilter = filter
                                            }
                                            .padding(horizontal = 16.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            if (available) filter else "$filter (tidak ada)",
                                            color = if (active) Color(0xFF141313) else textDim,
                                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                                    }
                                }
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .glassSurface(RoundedCornerShape(999.dp),
                                        cornerRadius = 999.dp)
                                    .clickable(role = Role.Button) { refresh() }
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Text(if (mLoading) "Memuat…" else "Muat ulang",
                                    color = textMain, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                        }
                        mError?.let {
                            Text(it, color = Kaimux2026.Danger, fontSize = 13.sp,
                                fontFamily = Kaimux2026.Mono)
                        }
                        val shown = mServices.filter { service ->
                            val filterOk = mFilter == "Semua" ||
                                service.runtime == mFilter
                            val searchOk = mSearch.isBlank() ||
                                service.name.contains(mSearch, true) ||
                                service.port.contains(mSearch, true)
                            filterOk && searchOk
                        }
                        Text("${shown.size} layanan", color = textDim, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                        if (shown.isEmpty()) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .glassSurface(RoundedCornerShape(24.dp),
                                        cornerRadius = 24.dp)
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_kaimux_deployed_code),
                                    contentDescription = null, tint = textDim,
                                    modifier = Modifier.size(28.dp))
                                Text(
                                    if (mLoading) "Membaca layanan dari server…"
                                    else "Tidak ada layanan yang cocok.",
                                    color = textDim, fontSize = 14.sp)
                            }
                        } else {
                            Column(
                                Modifier.fillMaxWidth()
                                    .glassSurface(RoundedCornerShape(24.dp),
                                        cornerRadius = 24.dp)
                                    .padding(vertical = 4.dp)
                            ) {
                                shown.forEach { service ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable(role = Role.Button) {
                                                mDetail = service
                                            }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(painterResource(
                                            R.drawable.ic_kaimux_deployed_code),
                                            contentDescription = null, tint = Color.White,
                                            modifier = Modifier.size(20.dp))
                                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                            Text(service.name, color = textMain,
                                                fontSize = 14.sp,
                                                fontFamily = Kaimux2026.Mono,
                                                fontWeight = FontWeight.Medium, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${service.runtime} · ${service.port} · " +
                                                    "CPU ${service.cpu} · RAM ${service.ram}",
                                                color = textDim, fontSize = 12.sp,
                                                fontFamily = Kaimux2026.Mono, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(if (service.active) "Aktif" else "Berhenti",
                                            color = if (service.active) Color.White
                                                else Kaimux2026.Danger,
                                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                                        if (service.active) {
                                            Icon(painterResource(
                                                R.drawable.ic_kaimux_restart_alt),
                                                contentDescription = "Restart ${service.name}",
                                                tint = textDim,
                                                modifier = Modifier.size(20.dp)
                                                    .clickable(role = Role.Button) {
                                                        mConfirm = service to "restart"
                                                    }
                                                    .padding(2.dp))
                                            Icon(painterResource(
                                                R.drawable.ic_kaimux_stop_circle),
                                                contentDescription = "Hentikan ${service.name}",
                                                tint = Kaimux2026.Danger,
                                                modifier = Modifier.size(20.dp)
                                                    .clickable(role = Role.Button) {
                                                        mConfirm = service to "stop"
                                                    }
                                                    .padding(2.dp))
                                        } else {
                                            Icon(painterResource(
                                                R.drawable.ic_kaimux_play_arrow),
                                                contentDescription = "Start ${service.name}",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                                    .clickable(role = Role.Button) {
                                                        mConfirm = service to "start"
                                                    }
                                                    .padding(2.dp))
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

            mDetail?.let { service ->
                AlertDialog(
                    onDismissRequest = { mDetail = null },
                    containerColor = Kaimux2026.Surface,
                    title = {
                        Text(service.name, color = textMain,
                            fontFamily = Kaimux2026.Mono)
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${service.runtime} · ${service.port} · ${service.status}",
                                color = textDim, fontSize = 13.sp,
                                fontFamily = Kaimux2026.Mono)
                            Text("CPU ${service.cpu} · RAM ${service.ram} · " +
                                "Uptime ${service.uptime}",
                                color = textMain, fontSize = 13.sp,
                                fontFamily = Kaimux2026.Mono)
                            DetailAction(
                                if (service.active) "Restart" else "Start") {
                                mConfirm = service to
                                    if (service.active) "restart" else "start"
                            }
                            DetailAction("Lihat Log") {
                                mDetail = null
                                startActivity(Intent(this@ServicesActivity,
                                    LogActivity::class.java)
                                    .putExtra(LogActivity.EXTRA_FILTER, service.name))
                            }
                            if (service.active) {
                                Text("Hentikan Layanan", color = Kaimux2026.Danger,
                                    fontSize = 15.sp,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            mConfirm = service to "stop"
                                        }
                                        .padding(vertical = 12.dp))
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { mDetail = null }) {
                            Text("Tutup", color = textDim)
                        }
                    }
                )
            }
            mConfirm?.let { (service, action) ->
                val host = activeProfile()?.name ?: "host"
                AlertDialog(
                    onDismissRequest = { mConfirm = null },
                    containerColor = Kaimux2026.Surface,
                    title = {
                        Text("${action.replaceFirstChar { it.uppercase() }} " +
                            "${service.name}?", color = textMain)
                    },
                    text = {
                        Text("Perintah $action dijalankan di $host " +
                            "(${service.runtime}).", color = textDim)
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            mConfirm = null
                            mDetail = null
                            control(service, action)
                        }) { Text("Ya, $action", color = Color.White) }
                    },
                    dismissButton = {
                        TextButton(onClick = { mConfirm = null }) {
                            Text("Batal", color = textDim)
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun DetailAction(label: String, onClick: () -> Unit) {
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
                                    0 -> BlurFocus.exitThen(this@ServicesActivity) {
                                        startActivity(Intent(this@ServicesActivity,
                                            TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@ServicesActivity) {
                                        startActivity(Intent(this@ServicesActivity,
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
                        AgentSettings.agentName(this@ServicesActivity), false),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", false),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", false),
                    Triple(R.drawable.ic_kaimux_key, "Brankas", false),
                    Triple(R.drawable.ic_kaimux_article, "Log", true),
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
                                                this@ServicesActivity,
                                                FileBrowserActivity::class.java))
                                            "Musik" -> startActivity(Intent(
                                                this@ServicesActivity, MusicActivity::class.java))
                                            "GitHub" -> startActivity(Intent(
                                                this@ServicesActivity,
                                                if (GitHubAuth.isConnected(this@ServicesActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            "SFTP" -> startActivity(Intent(
                                                this@ServicesActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(
                                                this@ServicesActivity,
                                                SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(
                                                this@ServicesActivity, VaultActivity::class.java))
                                            "Log" -> startActivity(Intent(
                                                this@ServicesActivity, LogActivity::class.java))
                                            "Setelan" -> startActivity(Intent(
                                                this@ServicesActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                            else -> startActivity(Intent(
                                                this@ServicesActivity, AiActivity::class.java))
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

package com.termux.app.home

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import com.termux.R
import com.termux.app.TermuxActivity
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Log Sistem (Stitch design, Kaii 2026-12-18). Real sources only:
 * local logcat (app-visible) or journalctl over an active SSH session.
 * Secrets are redacted before display.
 */
class LogActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILTER = "filter"
    }

    private data class LogLine(
        val level: String, val service: String, val time: String, val message: String,
        val count: Int = 1, val detail: String = message
    )

    private val mExecutor = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private val mStreamLock = Any()
    @Volatile private var mStreamProcess: Process? = null
    @Volatile private var mStreamReader: BufferedReader? = null
    @Volatile private var mStreamChannel: ChannelExec? = null
    @Volatile private var mStreamThread: Thread? = null
    private var mLines by mutableStateOf<List<LogLine>>(emptyList())
    private var mLive by mutableStateOf(true)
    private var mSearch by mutableStateOf("")
    private var mLevel by mutableStateOf("Semua")
    private var mSource by mutableStateOf("LOKAL")
    private var mDetail by mutableStateOf<LogLine?>(null)
    private var mMoreOpen by mutableStateOf(false)
    private var mError by mutableStateOf<String?>(null)
    private var mCrashStatus by mutableStateOf("")
    private var mNoiseHidden by mutableStateOf(0)
    // Crash-report grouping state (main thread only, inside append posts).
    private var mCrashOpen = false
    private var mCrashAwaitMessage = false
    // Whether the previous local logcat entry was filtered as system noise;
    // headerless continuation lines inherit that verdict (see append()).
    private var mLastLineNoise = false
    @Volatile private var mAlive = true
    @Volatile private var mStreamGen = 0

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val remote = activeRemoteProfile()
        if (remote != null) mSource = remote.name.ifEmpty { remote.host }.uppercase()
        intent.getStringExtra(EXTRA_FILTER)?.let { mSearch = it }
        mCrashStatus = CrashReporter.statusText(this)
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onResume() {
        super.onResume()
        if (mLive) startStream(clear = false)
    }

    override fun onPause() {
        stopStream()
        super.onPause()
    }

    override fun onStop() {
        stopStream()
        super.onStop()
    }

    override fun onDestroy() {
        mAlive = false
        stopStream()
        mExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun postUi(action: () -> Unit) {
        if (!mAlive) return
        mMain.post {
            if (mAlive) action()
        }
    }

    private fun closeStreamResources() {
        val process: Process?
        val reader: BufferedReader?
        val channel: ChannelExec?
        val thread: Thread?
        synchronized(mStreamLock) {
            process = mStreamProcess
            mStreamProcess = null
            reader = mStreamReader
            mStreamReader = null
            channel = mStreamChannel
            mStreamChannel = null
            thread = mStreamThread
            mStreamThread = null
        }
        runCatching { reader?.close() }
        runCatching { channel?.disconnect() }
        runCatching { process?.destroy() }
        if (thread != null && thread !== Thread.currentThread()) thread.interrupt()
    }

    private fun stopStream() {
        mStreamGen++
        closeStreamResources()
    }

    private fun toggleLive() {
        if (mLive) {
            mLive = false
            stopStream()
        } else {
            mLive = true
            startStream(clear = false)
        }
    }

    private fun activeRemoteProfile(): SftpStore.Profile? =
        SftpStore.list(this).firstOrNull {
            SshSessions.sessions[it.id]?.isConnected == true
        }

    private fun redact(text: String): String {
        var out = text
        out = out.replace(Regex("(?i)(password|passwd|token|api[_-]?key|secret|authorization)(\\s*[:=]\\s*)\\S+"),
            "$1$2•••")
        out = out.replace(Regex("(?i)bearer\\s+[A-Za-z0-9._\\-]+"), "Bearer •••")
        out = out.replace(Regex("ghp_[A-Za-z0-9]{20,}"), "ghp_•••")
        out = out.replace(Regex("sk-[A-Za-z0-9]{16,}"), "sk-•••")
        return out
    }

    private fun parse(line: String): LogLine? {
        // logcat -v time: MM-DD HH:MM:SS.mmm LEVEL/TAG(PID): message
        val logcat = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d)\.\d+ ([VDIWEF])/([^(:]+)(?:\(\s*\d+\))?: (.*)$""")
            .find(line)
        if (logcat != null) {
            val level = when (logcat.groupValues[2]) {
                "E", "F" -> "ERR"
                "W" -> "WRN"
                else -> "INF"
            }
            return LogLine(level, logcat.groupValues[3].trim(),
                logcat.groupValues[1].substringAfter(' '),
                redact(logcat.groupValues[4]))
        }
        // Local logcat with no header on the line: the previous entry's
        // message contained a newline, so this is its continuation.
        if (mSource == "LOKAL") return null
        // journalctl short: Mon DD HH:MM:SS host service[pid]: message
        val journal = Regex("""^\w{3} +\d+ (\d\d:\d\d:\d\d) \S+ ([^:\s\[]+)(?:\[\d+\])?: (.*)$""")
            .find(line)
        if (journal != null) {
            val msg = journal.groupValues[3]
            val level = when {
                msg.contains("error", true) || msg.contains("failed", true) -> "ERR"
                msg.contains("warn", true) -> "WRN"
                else -> "INF"
            }
            return LogLine(level, journal.groupValues[2], journal.groupValues[1],
                redact(msg))
        }
        val level = when {
            line.contains("error", true) || line.contains("exception", true) -> "ERR"
            line.contains("warn", true) -> "WRN"
            else -> "INF"
        }
        return LogLine(level, mSource.lowercase(), "", redact(line))
    }

    private fun isSystemNoise(parsed: LogLine): Boolean =
        // Framework/vendor chatter that floods the local log on real phones
        // (Kaii 2026-12-18: 168 error rows; 2026-12-19 issues #5/#6:
        // "140 baris bug" / "49 bug", almost all buffer-queue / input /
        // autofill / IME noise). One shared list with CrashReporter so the
        // screen and bug reports agree; filtered lines are counted honestly
        // in the header, never shown as app errors. Exceptions/FATAL are
        // never hidden (guard lives in CrashReporter.isSystemNoise).
        CrashReporter.isSystemNoise(parsed.service, parsed.message)

    // Same line with different hex addresses / object hashes / long numbers
    // is one repeated line, not dozens of distinct "bugs".
    private fun normalizeForDedupe(message: String): String = message
        .replace(Regex("0x[0-9a-fA-F]+"), "0x…")
        .replace(Regex("@[0-9a-fA-F]+"), "@…")
        .replace(Regex("\\b\\d{6,}\\b"), "N")

    private fun append(line: String, gen: Int) {
        if (line.isBlank()) return
        if (line.startsWith("--------- beginning of")) return
        if (!mAlive || gen != mStreamGen) return
        val parsed = parse(line)
        if (parsed != null && parsed.message.isBlank()) return
        mMain.post {
            if (!mAlive || gen != mStreamGen || !mLive) return@post
            if (parsed == null) {
                // Headerless continuation line: hide it when its parent was
                // noise, otherwise keep it in the detail of the entry above.
                if (mLastLineNoise) {
                    mNoiseHidden++
                    return@post
                }
                val idx = mLines.lastIndex
                if (idx >= 0) {
                    val cur = mLines[idx]
                    val merged = cur.copy(detail = cur.detail + "\n" + redact(line))
                    mLines = mLines.toMutableList().also { it[idx] = merged }
                }
                return@post
            }
            if (isSystemNoise(parsed)) {
                mLastLineNoise = true
                mNoiseHidden++
                return@post
            }
            mLastLineNoise = false
            // One crash report is written line-by-line by the crash handler;
            // fold the whole block into a single tappable entry with the
            // full stack trace in its detail instead of dozens of rows.
            val isCrashStart = parsed.message.contains("Crash Details")
            val isCrashLine = mCrashOpen && (
                parsed.message.startsWith("**") || parsed.message.startsWith("##") ||
                parsed.message.startsWith("```") || parsed.message.startsWith("at ") ||
                parsed.message.startsWith("\tat") || parsed.message.contains("Exception") ||
                parsed.message.contains("Error:") || mCrashAwaitMessage)
            if (isCrashStart) {
                mCrashOpen = true
                mCrashAwaitMessage = false
                mLines = (mLines + LogLine("ERR", "Kaimux Crash", parsed.time,
                    "Crash aplikasi — ketuk untuk detail & salin",
                    detail = parsed.message)).takeLast(500)
                return@post
            }
            if (isCrashLine) {
                val idx = mLines.indexOfLast { it.service == "Kaimux Crash" }
                if (idx >= 0) {
                    val cur = mLines[idx]
                    val summary = if (mCrashAwaitMessage &&
                        parsed.message.isNotBlank() &&
                        !parsed.message.startsWith("```")) {
                        "Crash: " + parsed.message.trim('`', ' ').take(90)
                    } else cur.message
                    mCrashAwaitMessage = parsed.message.contains("Crash Message")
                    val merged = cur.copy(message = summary,
                        detail = cur.detail + "\n" + parsed.message)
                    mLines = mLines.toMutableList().also { it[idx] = merged }
                    return@post
                }
                mCrashOpen = false
            } else {
                mCrashOpen = false
                mCrashAwaitMessage = false
            }
            val normalized = normalizeForDedupe(parsed.message)
            val idx = mLines.indexOfLast {
                it.level == parsed.level && it.service == parsed.service &&
                    normalizeForDedupe(it.message) == normalized
            }
            mLines = if (idx >= 0) {
                val merged = mLines[idx].copy(
                    time = parsed.time, count = mLines[idx].count + 1)
                (mLines.toMutableList().also { it[idx] = merged }).takeLast(500)
            } else {
                (mLines + parsed).takeLast(500)
            }
        }
    }

    private fun startStream(clear: Boolean = true) {
        if (!mAlive) return
        val gen = ++mStreamGen
        closeStreamResources()
        if (clear) {
            mLines = emptyList()
            mNoiseHidden = 0
        }
        mCrashOpen = false
        mLastLineNoise = false
        mError = null
        val remoteSource = mSource != "LOKAL"
        val remote = if (remoteSource) activeRemoteProfile() else null
        if (remoteSource && remote == null) {
            postUi {
                if (gen == mStreamGen) mError = "Sesi SSH untuk $mSource tidak aktif"
            }
            return
        }
        val task = Runnable {
            Thread.interrupted()
            var process: Process? = null
            var reader: BufferedReader? = null
            var channel: ChannelExec? = null
            try {
                if (!mAlive || gen != mStreamGen) return@Runnable
                if (remote != null) {
                    val session = SshSessions.sessions[remote.id]
                        ?: throw Exception("sesi SSH tidak aktif")
                    val ch = session.openChannel("exec") as ChannelExec
                    channel = ch
                    ch.setCommand(
                        "journalctl -f -n 100 --no-pager 2>/dev/null || " +
                        "tail -f -n 100 /var/log/syslog /var/log/messages 2>/dev/null")
                    val r = BufferedReader(InputStreamReader(ch.inputStream))
                    reader = r
                    synchronized(mStreamLock) {
                        if (!mAlive || gen != mStreamGen) return@Runnable
                        mStreamChannel = ch
                        mStreamReader = r
                        mStreamThread = Thread.currentThread()
                    }
                    ch.connect(10000)
                    while (mAlive && gen == mStreamGen) {
                        val line = r.readLine() ?: break
                        if (!mAlive || gen != mStreamGen) break
                        append(line, gen)
                    }
                } else {
                    val p = ProcessBuilder("logcat", "-v", "time", "-T", "200")
                        .redirectErrorStream(true).start()
                    process = p
                    val r = BufferedReader(InputStreamReader(p.inputStream))
                    reader = r
                    synchronized(mStreamLock) {
                        if (!mAlive || gen != mStreamGen) return@Runnable
                        mStreamProcess = p
                        mStreamReader = r
                        mStreamThread = Thread.currentThread()
                    }
                    while (mAlive && gen == mStreamGen) {
                        val line = r.readLine() ?: break
                        if (!mAlive || gen != mStreamGen) break
                        append(line, gen)
                    }
                }
            } catch (e: Exception) {
                if (mAlive && gen == mStreamGen) {
                    postUi {
                        if (gen == mStreamGen) {
                            mError = if (remoteSource) "Stream remote gagal: ${e.message}"
                            else "logcat lokal gagal: ${e.message}"
                        }
                    }
                }
            } finally {
                runCatching { reader?.close() }
                runCatching { channel?.disconnect() }
                runCatching { process?.destroy() }
                synchronized(mStreamLock) {
                    val current = Thread.currentThread()
                    if (mStreamThread === current) mStreamThread = null
                    if (mStreamReader === reader) mStreamReader = null
                    if (mStreamChannel === channel) mStreamChannel = null
                    if (mStreamProcess === process) mStreamProcess = null
                }
            }
        }
        try {
            mExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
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
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            "$mSource · " + if (mLive) "LIVE STREAM" else "DIJEDA",
                            color = textDim, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                        Text("Log Sistem", color = textMain, fontSize = 32.sp,
                            lineHeight = 36.sp, fontFamily = Kaimux2026.Sans,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                .padding(4.dp)
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) {
                                        startActivity(Intent(this@LogActivity,
                                            ServicesActivity::class.java))
                                    }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Layanan", color = textDim, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Log", color = Color(0xFF141313), fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(role = Role.Button) { toggleLive() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(
                                if (mLive) R.drawable.ic_kaimux_pause
                                else R.drawable.ic_kaimux_play_arrow),
                                contentDescription = null, tint = Color(0xFF141313),
                                modifier = Modifier.size(16.dp))
                            Text(if (mLive) "Jeda" else "Live",
                                color = Color(0xFF141313), fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp))
                        }
                    }

                    // Source selector when remote available
                    val remote = activeRemoteProfile()
                    if (remote != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("LOKAL",
                                remote.name.ifEmpty { remote.host }.uppercase()
                            ).forEach { source ->
                                val active = mSource == source
                                Box(
                                    Modifier.clip(RoundedCornerShape(999.dp))
                                        .then(if (active) Modifier.background(Color.White)
                                            else Modifier.glassSurface(
                                                RoundedCornerShape(999.dp),
                                                cornerRadius = 999.dp))
                                        .clickable(role = Role.Button) {
                                            if (mSource != source) {
                                                mSource = source
                                                mLive = true
                                                startStream()
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                ) {
                                    Text(source,
                                        color = if (active) Color(0xFF141313) else textDim,
                                        fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                                }
                            }
                        }
                    }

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
                                    if (mSearch.isEmpty()) Text("Cari pesan atau layanan…",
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
                        listOf("Semua", "Error", "Warn", "Info").forEach { level ->
                            val active = mLevel == level
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .then(if (active) Modifier.background(Color.White)
                                        else Modifier.glassSurface(
                                            RoundedCornerShape(999.dp), cornerRadius = 999.dp))
                                    .clickable(role = Role.Button) { mLevel = level }
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Text(level,
                                    color = if (active) Color(0xFF141313) else textDim,
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }

                    mError?.let {
                        Text(it, color = Kaimux2026.Danger, fontSize = 13.sp,
                            fontFamily = Kaimux2026.Mono)
                    }

                    // Crash/bug reports to Adit (Kaii 2026-12-19).
                    Row(
                        Modifier.fillMaxWidth()
                            .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                            .clickable(role = Role.Button) {
                                CrashReporter.showQueueDialog(this@LogActivity) {
                                    mCrashStatus = CrashReporter.statusText(this@LogActivity)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_bug_report),
                            contentDescription = null, tint = Color.White,
                            modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Laporan ke Adit", color = textMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(mCrashStatus, color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(role = Role.Button) {
                                    CrashReporter.showBugDialog(this@LogActivity) {
                                        mCrashStatus =
                                            CrashReporter.statusText(this@LogActivity)
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Lapor Bug", color = Color(0xFF141313), fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }

                    val shown = mLines.filter { line ->
                        val levelOk = when (mLevel) {
                            "Error" -> line.level == "ERR"
                            "Warn" -> line.level == "WRN"
                            "Info" -> line.level == "INF"
                            else -> true
                        }
                        val searchOk = mSearch.isBlank() ||
                            line.message.contains(mSearch, true) ||
                            line.service.contains(mSearch, true)
                        levelOk && searchOk
                    }
                    // Parenthesised on purpose: without them the noise count
                    // vanished whenever repeated lines existed (else-branch
                    // swallowed it), so the screen looked full of "bugs"
                    // with no sign anything had been filtered.
                    Text("${shown.size} baris" +
                            " · ${mLines.count { it.level == "ERR" }} error" +
                            (if (shown.any { it.count > 1 })
                                " · baris berulang digabung ×N" else "") +
                            (if (mNoiseHidden > 0)
                                " · $mNoiseHidden noise sistem disaring" else ""),
                        color = textDim, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono)

                    if (shown.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_article),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(28.dp))
                            Text(
                                when {
                                    mLines.isEmpty() && mNoiseHidden > 0 ->
                                        "Tidak ada baris aplikasi — " +
                                            "$mNoiseHidden noise sistem disaring."
                                    mLines.isEmpty() -> "Menunggu log masuk…"
                                    else -> "Tidak ada baris yang cocok dengan filter."
                                },
                                color = textDim, fontSize = 14.sp)
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            shown.takeLast(200).forEach { line ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) { mDetail = line }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(line.level,
                                        color = when (line.level) {
                                            "ERR" -> Kaimux2026.Danger
                                            "WRN" -> Color.White
                                            else -> textDim
                                        },
                                        fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(36.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            line.service +
                                                if (line.time.isNotEmpty()) " · ${line.time}"
                                                else "",
                                            color = textDim, fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                                        Text(line.message +
                                                if (line.count > 1) "  ×${line.count}" else "",
                                            color = textMain, fontSize = 13.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 2,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                BottomNav()
                if (mMoreOpen) MoreSheet()
            }

            mDetail?.let { line ->
                AlertDialog(
                    onDismissRequest = { mDetail = null },
                    containerColor = Kaimux2026.Surface,
                    title = {
                        Text("${line.service} · ${line.level}", color = textMain,
                            maxLines = 1)
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (line.time.isNotEmpty()) {
                                Text(line.time, color = textDim, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                            Text(line.detail, color = textMain, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono,
                                modifier = Modifier.height(220.dp)
                                    .verticalScroll(rememberScrollState()))
                            Text("Salin detail", color = Color.White,
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        val cm = getSystemService(
                                            android.content.Context.CLIPBOARD_SERVICE)
                                            as android.content.ClipboardManager
                                        cm.setPrimaryClip(android.content.ClipData
                                            .newPlainText("kaimux-log", line.detail))
                                        android.widget.Toast.makeText(
                                            this@LogActivity,
                                            "Detail log tersalin",
                                            android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(vertical = 12.dp))
                            Text(
                                "Tanya " + AgentSettings.agentName(this@LogActivity),
                                color = Color.White, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        mDetail = null
                                        startActivity(Intent(this@LogActivity,
                                            AiActivity::class.java)
                                            .putExtra(Intent.EXTRA_TEXT,
                                                "Jelaskan log ini dan cara memperbaikinya:\n" +
                                                "[${line.level}] ${line.service} " +
                                                "${line.time}\n${line.detail}"))
                                    }
                                    .padding(vertical = 12.dp))
                            Text("Cek Shell", color = textMain, fontSize = 15.sp,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        val remote = if (mSource == "LOKAL") null
                                            else activeRemoteProfile()
                                        mDetail = null
                                        if (remote != null) {
                                            startActivity(Intent(this@LogActivity,
                                                TermuxActivity::class.java)
                                                .putExtra(
                                                    TermuxActivity.EXTRA_QUICK_COMMAND,
                                                    "ssh -p ${remote.port} " +
                                                    "${remote.username}@${remote.host}"))
                                        } else {
                                            startActivity(Intent(this@LogActivity,
                                                TermuxActivity::class.java))
                                        }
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
        }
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
                                    0 -> BlurFocus.exitThen(this@LogActivity) {
                                        startActivity(Intent(this@LogActivity,
                                            TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@LogActivity) {
                                        startActivity(Intent(this@LogActivity,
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
                        AgentSettings.agentName(this@LogActivity), false),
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
                                                this@LogActivity, FileBrowserActivity::class.java))
                                            "Musik" -> startActivity(Intent(
                                                this@LogActivity, MusicActivity::class.java))
                                            "GitHub" -> startActivity(Intent(
                                                this@LogActivity,
                                                if (GitHubAuth.isConnected(this@LogActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            "SFTP" -> startActivity(Intent(
                                                this@LogActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(
                                                this@LogActivity, SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(this@LogActivity, VaultActivity::class.java))
                                            "Log" -> {}
                                            "Setelan" -> startActivity(Intent(
                                                this@LogActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                            else -> startActivity(Intent(
                                                this@LogActivity, AiActivity::class.java))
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

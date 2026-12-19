package com.termux.app.home

import android.content.ClipData
import android.content.ClipDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PersistableBundle
import android.content.ClipboardManager
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.TermuxService
import java.util.concurrent.Executors

/**
 * Agnes AI, modeled on a modern agent chat: plain assistant replies with
 * markdown, tool steps as quiet monospace rows, a pill composer with a stop
 * button, and suggestion cards. Mode Agent is the full agent (terminal
 * sessions, files, memory, compaction, MCP, skills, sub-agents); the other
 * modes are single-shot helpers. One user key powers everything.
 */
class AiActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_PANEL = "com.termux.app.home.EXTRA_OPEN_PANEL"
    }

    private enum class Kind { USER, ASSISTANT, STEP, DIFF }
    private data class Message(val kind: Kind, val text: String)

    private val mExecutor = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private var mMessages by mutableStateOf<List<Message>>(emptyList())
    private var mInput by mutableStateOf("")
    private var mMode by mutableStateOf("agent")
    private var mSending by mutableStateOf(false)
    private var mThinkingSlow by mutableStateOf(false)
    private var mStreamingText by mutableStateOf("")
    private var mStreamingReasoning by mutableStateOf("")
    private var mKeyDraft by mutableStateOf("")
    private var mConfigured by mutableStateOf(false)
    private var mPanel by mutableStateOf<String?>(null)
    private var mDrawerOpen by mutableStateOf(false)
    private var mAttachMenu by mutableStateOf(false)
    private var mModelDraft by mutableStateOf("")
    private var mModelsDraft by mutableStateOf<List<String>>(emptyList())
    private var mApproval by mutableStateOf<Pair<String, String>?>(null)
    @Volatile private var mApprovalResult: Boolean? = null
    private var mBaseDraft by mutableStateOf("")
    private var mEditingProfileId by mutableStateOf<String?>(null)
    private var mProfileNameDraft by mutableStateOf("")
    private var mAssistantNameDraft by mutableStateOf("")
    private var mProtoDraft by mutableStateOf(AiProfile.PROTO_OPENAI)
    private var mPersonaDraft by mutableStateOf("")
    private var mToolsDraft by mutableStateOf(true)
    private var mStreamDraft by mutableStateOf(true)
    private var mUiVersion by mutableStateOf(0)
    private var mContextOpen by mutableStateOf(false)
    private var mMcpOpen by mutableStateOf(false)
    private var mMoreOpen by mutableStateOf(false)
    private var mPlusOpen by mutableStateOf(false)
    private var mModelOpen by mutableStateOf(false)
    private var mEffort by mutableStateOf("High")
    private var mWebSearch by mutableStateOf(false)
    private var mLastApproved by mutableStateOf<Pair<String, String>?>(null)
    private var mCloseChatId by mutableStateOf<String?>(null)
    private var mSendStartMs by mutableStateOf(0L)
    private var mSendGen = 0

    private val mAttachLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            mExecutor.execute {
                val text = try {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText().take(8000)
                    }.orEmpty()
                } catch (e: Exception) { "" }
                mMain.post {
                    if (text.isNotEmpty()) {
                        mInput = (mInput + "\n```\n" + text + "\n```\n").trim()
                    } else {
                        Toast.makeText(this, R.string.kaimux_ai_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private val mVoiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            mInput = if (mInput.isBlank()) spoken else mInput + " " + spoken
        }
    }

    private val modes = listOf("agent", "plan", "chat", "terminal", "error", "summary", "translate")
    private var mTermuxService: TermuxService? = null
    private val mServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            mTermuxService = (binder as? TermuxService.LocalBinder)?.service
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            mTermuxService = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("input", mInput)
        outState.putString("mode", mMode)
        val recent = mMessages.filter { it.kind != Kind.STEP }.takeLast(50)
        outState.putStringArrayList("msg_from",
            ArrayList(recent.map { (it.kind == Kind.USER).toString() }))
        outState.putStringArrayList("msg_text", ArrayList(recent.map { it.text }))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            mInput = it.getString("input").orEmpty()
            mMode = it.getString("mode")?.takeIf { m -> m in modes } ?: "agent"
            val from = it.getStringArrayList("msg_from").orEmpty()
            val text = it.getStringArrayList("msg_text").orEmpty()
            mMessages = text.indices.map { i ->
                Message(if (from.getOrNull(i) == "true") Kind.USER else Kind.ASSISTANT, text[i])
            }
        }
        if (savedInstanceState == null) {
            mMessages = AgentMemory.loadChat(this)
                .filter { it.role != "summary" }
                .map { Message(if (it.role == "user") Kind.USER else Kind.ASSISTANT, it.text) }
        }
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared ->
                mInput = shared
                mMode = "agent"
            }
        }
        AgnesAgent.pendingRunState()?.let { pending ->
            mMessages = mMessages + Message(Kind.ASSISTANT,
                "Run sebelumnya terputus: \"$pending\". Kirim \"lanjut\" untuk meneruskan.")
        }
        intent?.getStringExtra(EXTRA_OPEN_PANEL)?.let { mPanel = it }
        mConfigured = AgnesAi.isConfigured(this)
        mEffort = getSharedPreferences("kaimux_ai_ui", MODE_PRIVATE).getString("effort", "High") ?: "High"
        AgnesAgent.approvalHandler = AgnesAgent.ApprovalHandler { tool, args ->
            mApprovalResult = null
            mMain.post { mApproval = tool to args }
            val deadline = System.currentTimeMillis() + 120000
            while (mApprovalResult == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(200)
            }
            mMain.post { mApproval = null }
            mApprovalResult == true
        }
        bindService(
            Intent(this, TermuxService::class.java),
            mServiceConnection, Context.BIND_AUTO_CREATE
        )
        setContent { AiScreen() }
        BlurFocus.enter(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_PANEL)?.let { mPanel = it }
        mUiVersion++
    }

    override fun onResume() {
        super.onResume()
        mUiVersion++
    }

    override fun onDestroy() {
        mApprovalResult = false
        AgnesAgent.approvalHandler = null
        runCatching { unbindService(mServiceConnection) }
        super.onDestroy()
    }

    private fun modeLabel(mode: String): String = getString(
        when (mode) {
            "agent" -> R.string.kaimux_ai_mode_agent_id
            "plan" -> R.string.kaimux_ai_mode_plan_id
            "terminal" -> R.string.kaimux_ai_mode_terminal_id
            "error" -> R.string.kaimux_ai_mode_error_id
            "summary" -> R.string.kaimux_ai_mode_summary_id
            "translate" -> R.string.kaimux_ai_mode_translate_id
            else -> R.string.kaimux_ai_mode_chat_id
        }
    )

    private fun systemPrompt(): String {
        val profile = AiProviderStore.active(this)
        val persona = profile.systemPersona.orEmpty().trim()
        val extra = if (persona.isNotEmpty()) "\n\n$persona" else ""
        return when (mMode) {
            "terminal" -> "You are a Termux shell expert inside Kaimux, an Android " +
                "terminal. Answer in Indonesian. Give the exact command first in a " +
                "code block, then a one-line explanation. Warn before destructive commands."
            "error" -> "You explain terminal and programming errors. Answer in " +
                "Indonesian: what it means, why it happened, and the concrete fix."
            "summary" -> "Summarize the user's text in Indonesian, keeping the key " +
                "points as short bullets."
            "translate" -> "Translate the user's text. Indonesian becomes English, " +
                "English becomes Indonesian. Output only the translation."
            else -> "You are ${profile.displayAssistantName()} inside Kaimux. Answer in the user's language, " +
                "concise and helpful."
        } + extra
    }

    private fun openProfileEditor(profile: AiProfile?) {
        val p = profile?.copy() ?: AiProfile().apply {
            id = "p-" + System.currentTimeMillis()
            name = "Custom Provider"
            assistantName = "Kaimux AI"
        }
        mEditingProfileId = p.id
        mProfileNameDraft = p.name
        mAssistantNameDraft = p.assistantName
        mProtoDraft = p.protocol
        mBaseDraft = p.baseUrl
        mModelDraft = p.model
        mModelsDraft = p.models?.toList() ?: emptyList()
        mPersonaDraft = p.systemPersona
        mToolsDraft = p.supportsTools
        mStreamDraft = p.supportsStreaming
        mKeyDraft = ""
        mPanel = "settings"
    }

    private fun exportChat() {
        val turns = AgentMemory.loadChat(this)
        if (turns.isEmpty()) {
            Toast.makeText(this, "Obrolan masih kosong", Toast.LENGTH_SHORT).show()
            return
        }
        val md = buildString {
            append("# Kaimux Chat Export\n\n")
            for (t in turns) {
                append("## ").append(t.role.uppercase()).append("\n\n")
                append(t.text).append("\n\n---\n\n")
            }
        }
        try {
            val dir = java.io.File(AgentMemory.agentWorkDir(this), "exports")
            if (!dir.exists()) dir.mkdirs()
            val file = java.io.File(dir, "chat-" + System.currentTimeMillis() + ".md")
            file.writeText(md, Charsets.UTF_8)
            Toast.makeText(this, "Diekspor: ${file.absolutePath}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            copy(md)
        }
    }

    private fun undoTurn() {
        val result = AgentTools.undoTurnCheckpoint(this)
        mMessages = mMessages + Message(Kind.STEP, "↺ $result")
        mUiVersion++
    }

    private fun send() {
        val rawPrompt = mInput.trim()
        val prompt = if (mWebSearch && !rawPrompt.startsWith("/"))
            "[Pencarian web aktif: gunakan tool web_search/web_fetch untuk info terkini sebelum menjawab]\n" + rawPrompt
            else rawPrompt
        if (prompt.isEmpty() || mSending) return
        when (prompt.lowercase()) {
            "/new" -> { mInput = ""; newChat(); return }
            "/clear" -> { mInput = ""; AgentMemory.clearChat(this); mMessages = emptyList(); return }
            "/undo" -> { mInput = ""; undoTurn(); return }
            "/export" -> { mInput = ""; exportChat(); return }
            "/model" -> { mInput = ""; mPanel = "profiles"; return }
            "/memory" -> { mInput = ""; mPanel = "memory"; return }
            "/skills" -> { mInput = ""; mPanel = "skills"; return }
            "/mcp" -> { mInput = ""; mPanel = "mcp"; return }
            "/eval" -> { mInput = ""; mPanel = "eval"; return }
            "/settings" -> { mInput = ""; openProfileEditor(AiProviderStore.active(this)); return }
            "/plan" -> { mInput = ""; mMode = "plan"; return }
            "/agent" -> { mInput = ""; mMode = "agent"; return }
            "/ask" -> { mInput = ""; mMode = "chat"; return }
            "/terminal" -> { mInput = ""; mMode = "terminal"; return }
            "/compact" -> {
                mInput = ""
                mSending = true
                mExecutor.execute {
                    val turns = AgentMemory.loadChat(applicationContext)
                    AgnesAgent.maybeCompact(applicationContext, turns) { step ->
                        mMain.post { mMessages = mMessages + Message(Kind.STEP, step) }
                    }
                    mMain.post {
                        mSending = false
                        mMessages = AgentMemory.loadChat(this@AiActivity)
                            .filter { it.role != "summary" }
                            .map { Message(if (it.role == "user") Kind.USER else Kind.ASSISTANT, it.text) }
                    }
                }
                return
            }
        }
        if (!AgnesAi.isConfigured(this)) {
            mConfigured = false
            return
        }
        mInput = ""
        mSending = true
        mSendStartMs = System.currentTimeMillis()
        mThinkingSlow = false
        mStreamingText = ""
        mStreamingReasoning = ""
        val gen = ++mSendGen
        mMain.postDelayed({ if (mSending && mSendGen == gen) mThinkingSlow = true }, 15000L)
        val history = mMessages.filter { it.kind != Kind.STEP && it.kind != Kind.DIFF }.map { it.text }
        mMessages = mMessages + Message(Kind.USER, prompt)
        val system = systemPrompt()
        val agentMode = mMode == "agent" || mMode == "plan"
        if (agentMode) runCatching { AgentForegroundService.start(this) }
        AgnesAgent.planMode = mMode == "plan"
        mExecutor.execute {
            val reply = try {
                if (agentMode) {
                    val transcript = AgentMemory.loadChat(applicationContext)
                    AgnesAgent.run(
                        applicationContext, mTermuxService, transcript, prompt,
                        object : AgnesAgent.StreamListener {
                            override fun onStep(text: String) {
                                mMain.post {
                                    mStreamingText = ""
                                    // One ThoughtLine per run: merge into the
                                    // trailing STEP message instead of adding a
                                    // row per activity (and never drop older
                                    // chat messages to cap the list). Only the
                                    // displayed activity text is tail-capped.
                                    val part = text.take(4000)
                                    val last = mMessages.lastOrNull()
                                    mMessages = if (last != null && last.kind == Kind.STEP) {
                                        var merged = last.text + "\n\u0001\n" + part
                                        if (merged.length > 120_000) {
                                            merged = "(aktivitas awal dipotong dari tampilan)\n\u0001\n" +
                                                merged.takeLast(100_000)
                                        }
                                        mMessages.dropLast(1) + Message(Kind.STEP, merged)
                                    } else {
                                        mMessages + Message(Kind.STEP, part)
                                    }
                                }
                            }
                            override fun onToken(text: String) {
                                mMain.post { mStreamingText = text }
                            }
                            override fun onReasoning(text: String) {
                                mMain.post { mStreamingReasoning = text }
                            }
                            override fun onDiff(path: String, diff: String) {
                                mMain.post {
                                    mMessages = mMessages + Message(Kind.DIFF, "$path\n$diff")
                                }
                            }
                        }
                    )
                } else {
                    val expanded = AgentTools(applicationContext, mTermuxService)
                        .expandContextMentions(prompt)
                    val sb = StringBuilder()
                    val rb = StringBuilder()
                    AgnesAi.chatStream(
                        applicationContext, system, history, expanded,
                        object : AiStreamClient.StreamCallback {
                            override fun onTextDelta(delta: String) {
                                sb.append(delta)
                                val snap = sb.toString()
                                mMain.post { mStreamingText = snap }
                            }
                            override fun onReasoningDelta(delta: String) {
                                rb.append(delta)
                                val snap = rb.toString()
                                mMain.post { mStreamingReasoning = snap }
                            }
                        }
                    )
                }
            } catch (e: Exception) {
                val detail = e.message?.take(200).orEmpty()
                val base = getString(R.string.kaimux_ai_error)
                if (detail.isNotEmpty()) "$base ($detail)" else base
            }
            mMain.post {
                runCatching { AgentForegroundService.stop(this@AiActivity) }
                if (mSendGen == gen) {
                    mSending = false
                    mThinkingSlow = false
                    mStreamingText = ""
                    mStreamingReasoning = ""
                }
                mMessages = mMessages + Message(Kind.ASSISTANT, reply.trim())
                mUiVersion++
            }
        }
    }

    private fun stop() {
        AgnesAgent.cancelRequested = true
    }

    private fun newChat() {
        AgentMemory.newChat(this)
        mMessages = emptyList()
        mDrawerOpen = false
    }

    private fun closeChat(id: String) {
        val wasActive = id == AgentMemory.activeChatId(this)
        AgentMemory.deleteChat(this, id)
        if (wasActive) openChat(AgentMemory.activeChatId(this))
        mUiVersion++
    }

    private fun openChat(id: String) {
        AgentMemory.setActiveChatId(this, id)
        mMessages = AgentMemory.loadChat(this, id)
            .filter { it.role != "summary" }
            .map { Message(if (it.role == "user") Kind.USER else Kind.ASSISTANT, it.text) }
        mDrawerOpen = false
    }

    private fun chatTitle(id: String): String {
        val first = AgentMemory.loadChat(this, id).firstOrNull { it.role == "user" }
        return first?.text?.take(42)?.ifBlank { id } ?: "Obrolan kosong"
    }

    private fun saveKey() {
        AgnesAi.saveSettings(this, mKeyDraft, AgnesAi.model(this), AgnesAi.baseUrl(this))
        mKeyDraft = ""
        mConfigured = AgnesAi.isConfigured(this)
        Toast.makeText(
            this,
            if (mConfigured) R.string.kaimux_ai_key_saved_id
            else R.string.kaimux_ai_key_failed,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun copy(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("kaimux-ai", text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, R.string.kaimux_ai_copied, Toast.LENGTH_SHORT).show()
    }


    private fun contextStats(): IntArray {
        var conv = 0; var tool = 0; var files = 0
        for (m in mMessages) {
            when (m.kind) {
                Kind.STEP, Kind.DIFF -> tool += m.text.length / 4
                else -> {
                    conv += m.text.length / 4
                    // attached file text lands in fenced blocks
                    m.text.split("```").forEachIndexed { i, part ->
                        if (i % 2 == 1) files += part.length / 4
                    }
                }
            }
        }
        val instr = systemPrompt().length / 4
        return intArrayOf(conv, files, tool, instr)
    }
    private fun fmtTok(n: Int): String =
        if (n >= 1000) String.format(java.util.Locale.US, "%.1fk", n / 1000f) else "$n"
    private fun applyEffort(e: String) {
        mEffort = e
        getSharedPreferences("kaimux_ai_ui", MODE_PRIVATE).edit().putString("effort", e).apply()
        val temp = when (e) { "Low" -> 0.1; "Med" -> 0.25; "High" -> 0.4; "Extra" -> 0.6; else -> 0.8 }
        val profile = AiProviderStore.active(this)
        profile.temperature = temp
        AiProviderStore.saveProfile(this, profile, true)
        mUiVersion++
    }
    // ---- Palette (Kaimux 2026) ---------------------------------------------
    private val bg = Kaimux2026.Bg
    private val surface = Kaimux2026.Surface
    private val surfaceHigh = Kaimux2026.SurfaceHigh
    private val hairline = Kaimux2026.Hairline
    private val accent = Kaimux2026.Accent
    private val textMain = Kaimux2026.TextMain
    private val textDim = Kaimux2026.TextDim

    @Composable
    private fun AiScreen() {
        MaterialTheme(
            colorScheme = Kaimux2026.ColorScheme,
            typography = Kaimux2026.Typography
        ) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
            Kaimux2026.AmbientBackdrop()
            Column(
                Modifier.fillMaxSize().blurFocusBackground(mMoreOpen || mDrawerOpen || mPanel != null || mAttachMenu)
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 96.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)
            ) {
                TopBar()
                SessionPills()
                if (mMcpOpen) McpPanel()
                if (mContextOpen) ContextPanel()
                // Frameless conversation over the ambient glass (Stitch design)
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                ) {
                    if (mMessages.isEmpty() && !mSending) {
                        EmptyState(Modifier.weight(1f))
                    } else {
                        if (!mConfigured) {
                            // Slim banner: the full KeyCard squeezed the
                            // composer off-screen (sweep bug 2026-12-18).
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                    .clickable(role = Role.Button) { mPanel = "profiles" }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Key belum terhubung", color = textMain, fontSize = 13.sp,
                                    fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                                Text("Atur ›", color = Color.White, fontSize = 13.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                        }
                        MessageList(Modifier.weight(1f))
                    }
                }
                mApproval?.let { (tool, args) -> ApprovalCard(tool, args) }
                    if (mApproval == null && mSending) mLastApproved?.let { (tool, args) ->
                        val index = Regex("\"index\"\\s*:\\s*(\\d+)").find(args)
                            ?.groupValues?.get(1)?.toIntOrNull()
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(999.dp)).background(Color.White)
                            .clickable(role = Role.Button) {
                                startActivity(Intent(this@AiActivity,
                                    com.termux.app.TermuxActivity::class.java))
                            }
                            .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center) {
                            Text(if (index != null) "Pantau di Terminal ${index + 1}"
                                    else "Pantau di Terminal",
                                color = Color(0xFF141313), fontSize = 13.sp,
                                fontFamily = Kaimux2026.Mono, fontWeight = FontWeight.SemiBold)
                        }
                }
                Composer()
            }
            AiBottomNav()
            mCloseChatId?.let { closeId ->
                AlertDialog(
                    onDismissRequest = { mCloseChatId = null },
                    containerColor = Kaimux2026.Surface,
                    title = { Text("Tutup sesi chat?", color = textMain) },
                    text = {
                        Text("Sesi \"${chatTitle(closeId)}\" dan isinya dihapus " +
                            "permanen dari perangkat ini.",
                            color = textDim, fontSize = 14.sp, lineHeight = 20.sp)
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            mCloseChatId = null
                            closeChat(closeId)
                        }) { Text("Tutup Sesi", color = Kaimux2026.Danger) }
                    },
                    dismissButton = {
                        TextButton(onClick = { mCloseChatId = null }) {
                            Text("Batal", color = textDim)
                        }
                    }
                )
            }
            if (mMoreOpen) AiMoreSheet()
            if (mDrawerOpen) Drawer()
            mPanel?.let { Panel(it) }
            if (mAttachMenu && mPanel == null) AttachMenu()
            }
        }
    }

    @Composable
    private fun ContextPanel() {
        val st = contextStats()
        val used = st.sum()
        val model = AiProviderStore.active(this@AiActivity).model
        val limit = AgentSettings.modelContextLimit(model)
        val pct = if (limit > 0) (used * 100 / limit).coerceIn(0, 100) else 0
        Column(
            Modifier.fillMaxWidth()
                .softSurface(RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text("Context window", color = textMain, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, fontWeight = FontWeight.Medium)
                Text(if (limit > 0)
                        "±${fmtTok(used)} / ${fmtTok(limit)} · Sisa ${fmtTok((limit-used).coerceAtLeast(0))}"
                     else "±${fmtTok(used)} token · batas model tidak diketahui",
                    color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
            }
            // 48-segment meter, proportions from real estimates
            val filled = (48 * pct / 100)
            val shares = if (used > 0) st.map { (48 * it / used) } else listOf(0,0,0,0)
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                for (row in 0 until 4) {
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                        for (col in 0 until 12) {
                            val idx = row * 12 + col
                            val c = when {
                                idx >= filled -> Color(0xFF353434)
                                idx < shares[0] -> Color.White
                                idx < shares[0]+shares[1] -> Color(0xFFC9C6C5)
                                idx < shares[0]+shares[1]+shares[2] -> Color(0xFFADAAAA)
                                else -> Color(0xFFC4C7C7)
                            }
                            Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(999.dp)).background(c))
                        }
                    }
                }
            }
            val labels = listOf("Conversation" to Color.White, "Files" to Color(0xFFC9C6C5),
                "Tool calls" to Color(0xFFADAAAA), "Instructions" to Color(0xFFC4C7C7))
            for (r in 0 until 2) {
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    for (c in 0 until 2) {
                        val i = r * 2 + c
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(labels[i].second))
                            Text(labels[i].first, color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono,
                                modifier = Modifier.weight(1f).padding(start = 6.dp))
                            Text(fmtTok(st[i]), color = textMain, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                        }
                    }
                }
            }
            Text("Estimasi ±token (karakter/4) · model ${model.ifBlank { "-" }}" +
                if (limit > 0) " · batas ±${fmtTok(limit)}" else " · batas tidak diketahui" +
                " · compact di ±${fmtTok(AgentSettings.contextLimit(this@AiActivity))}",
                color = textDim, fontSize = 11.sp, fontFamily = Kaimux2026.Mono)
        }
    }

    @Composable
    private fun AiBottomNav() {
        Box(Modifier.fillMaxSize().padding(bottom = 16.dp), contentAlignment = Alignment.BottomCenter) {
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
                                    0 -> BlurFocus.exitThen(this@AiActivity) {
                                        startActivity(Intent(this@AiActivity,
                                            com.termux.app.TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@AiActivity) {
                                        startActivity(Intent(this@AiActivity,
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
    private fun AiMoreSheet() {
        Box(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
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
                    Triple(R.drawable.ic_kaimux_smart_toy, AgentSettings.agentName(this@AiActivity), true),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", false),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", false),
                    Triple(R.drawable.ic_kaimux_key, "Brankas", false),
                    Triple(R.drawable.ic_kaimux_article, "Log", false),
                    Triple(R.drawable.ic_settings, "Setelan", false)
                )
                tiles.chunked(3).forEach { rowTiles ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        rowTiles.forEach { (icon, label, active) ->
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (active) Color.White else Color(0xBF201F1F))
                                    .border(1.dp, Color(0xFF353434), RoundedCornerShape(20.dp))
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        when (label) {
                                            "File" -> startActivity(Intent(this@AiActivity, FileBrowserActivity::class.java))
                                            "Musik" -> startActivity(Intent(this@AiActivity, MusicActivity::class.java))
                                            "GitHub" -> startActivity(Intent(this@AiActivity,
                                                if (GitHubAuth.isConnected(this@AiActivity)) GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            "SFTP" -> startActivity(Intent(this@AiActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(this@AiActivity, SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(this@AiActivity, VaultActivity::class.java))
                                            "Log" -> startActivity(Intent(this@AiActivity, LogActivity::class.java))
                                            "Setelan" -> startActivity(Intent(this@AiActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                        }
                                    }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(painterResource(icon), contentDescription = label,
                                    tint = if (active) Color(0xFF141313) else Color.White,
                                    modifier = Modifier.size(18.dp))
                                Text(label, color = if (active) Color(0xFF141313) else textMain,
                                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ApprovalCard(tool: String, args: String) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(surface)
                .border(1.dp, Kaimux2026.AccentContainer.copy(alpha = 0.33f), RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_kaimux_verified_user),
                    contentDescription = null, tint = Color.White,
                    modifier = Modifier.size(18.dp))
                Text(
                    "Persetujuan Eksekusi · $tool",
                    color = textMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            if (args.isNotBlank()) {
                Text(
                    args, color = textDim, fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace, maxLines = 4,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End
            ) {
                TextButton(onClick = { mApprovalResult = false }) {
                    Text("Tolak", color = Color(0xFFFCA5A5))
                }
                TextButton(onClick = {
                    AgnesAgent.rememberApproval(this@AiActivity, tool)
                    mApprovalResult = true
                }) {
                    Text("Selalu", color = textDim)
                }
                TextButton(onClick = {
                    mLastApproved = tool to args
                    mApprovalResult = true
                }) {
                    Text("Izinkan", color = accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    @Composable
    private fun TopBar() {
        mUiVersion
        val st = contextStats(); val used = st.sum()
        val modelLimit = AgentSettings.modelContextLimit(
            AiProviderStore.active(this@AiActivity).model)
        val pctText = if (modelLimit > 0) {
            val pct = used * 100f / modelLimit
            if (pct < 10f) String.format(java.util.Locale.US, "%.1f%%", pct)
            else "${pct.toInt().coerceAtMost(100)}%"
        } else "±${fmtTok(used)} tok"
        val mcpCount = AgentSettings.mcpEnabledCount()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
            Text(AgentSettings.agentName(this@AiActivity), color = textMain, fontSize = 14.sp,
                softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
                lineHeight = 20.sp, fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 8.dp)
                    .clickable { mDrawerOpen = true })
            // MCP pill: real enabled server count
            Row(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .softSurface(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) { mMcpOpen = !mMcpOpen }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_extension),
                    contentDescription = "MCP", tint = Color.White,
                    modifier = Modifier.size(18.dp))
                Text("$mcpCount MCP", color = textMain, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono,
                    modifier = Modifier.padding(start = 4.dp))
                val chev by animateFloatAsState(
                    if (mMcpOpen) 180f else 0f, tween(240), label = "mcpChevron")
                Icon(painterResource(R.drawable.ic_kaimux_expand_more),
                    contentDescription = null, tint = textDim,
                    modifier = Modifier.size(16.dp).padding(start = 2.dp).rotate(chev))
            }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .softSurface(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) { mContextOpen = !mContextOpen }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_data_usage),
                    contentDescription = "Context window", tint = Color.White,
                    modifier = Modifier.size(18.dp))
                Text(pctText, color = textDim, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono,
                    modifier = Modifier.padding(start = 4.dp))
                val chev by animateFloatAsState(
                    if (mContextOpen) 180f else 0f, tween(240), label = "ctxChevron")
                Icon(painterResource(R.drawable.ic_kaimux_expand_more),
                    contentDescription = null, tint = textDim,
                    modifier = Modifier.size(16.dp).padding(start = 2.dp).rotate(chev))
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .softSurface(CircleShape)
                    .clickable(role = Role.Button) {
                        startActivity(Intent(this@AiActivity, AgentSettingsActivity::class.java))
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_tune),
                    contentDescription = "Pengaturan Agent", tint = textMain,
                    modifier = Modifier.size(16.dp))
            }
        }
    }

    @Composable
    private fun McpPanel() {
        mUiVersion
        val servers = AgentSettings.mcpServers()
        val skills = AgentSettings.skillNames()
        val skillsOn = skills.count { AgentSettings.isSkillEnabled(this@AiActivity, it) }
        Column(
            Modifier.fillMaxWidth()
                .softSurface(RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("MCP & Skills", color = textMain, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f))
                Text("${servers.count { it.enabled }}/${servers.size} server · $skillsOn/${skills.size} skill",
                    color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
            }
            if (servers.isEmpty()) {
                Text("Belum ada server MCP. Buat ~/.kaimux-agent/mcp.json dari Pengaturan Agent.",
                    color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
            } else {
                servers.forEach { server ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(when {
                                server.transport.contains("http", true) -> R.drawable.ic_kaimux_cloud
                                server.name.contains("file", true) -> R.drawable.ic_kaimux_folder
                                else -> R.drawable.ic_kaimux_terminal
                            }), contentDescription = null, tint = textDim,
                            modifier = Modifier.size(18.dp).padding(end = 2.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(server.name, color = textMain, fontSize = 14.sp,
                                fontFamily = Kaimux2026.Sans)
                            Text(server.transport, color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono, maxLines = 1)
                        }
                        Text(if (server.enabled) "Aktif" else "Nonaktif",
                            color = if (server.enabled) Color.White else textDim,
                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                .background(if (server.enabled) Color(0xFF2B2A2A) else Color(0x14FFFFFF))
                                .clickable(role = Role.Button) {
                                    AgentSettings.setMcpEnabled(server.name, !server.enabled)
                                    mUiVersion++
                                }
                                .padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }
            Text("Skills aktif $skillsOn dari ${skills.size} · atur di Pengaturan Agent",
                color = textDim, fontSize = 11.sp, fontFamily = Kaimux2026.Mono)
            if (skills.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    skills.forEach { skill ->
                        val on = AgentSettings.isSkillEnabled(this@AiActivity, skill)
                        Box(Modifier.clip(RoundedCornerShape(999.dp))
                            .background(if (on) Color.White else Color(0x14FFFFFF))
                            .clickable(role = Role.Button) {
                                AgentSettings.setSkillEnabled(this@AiActivity, skill, !on)
                                mUiVersion++
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("#$skill",
                                color = if (on) Color(0xFF141313) else textDim,
                                fontSize = 11.sp, fontFamily = Kaimux2026.Mono, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SessionPills() {
        mUiVersion
        val active = AgentMemory.activeChatId(this@AiActivity)
        val chats = AgentMemory.listChats(this@AiActivity)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
        ) {
            chats.forEachIndexed { index, id ->
                val isActive = id == active
                Row(
                    Modifier.widthIn(max = 200.dp).clip(RoundedCornerShape(999.dp))
                        .then(if (isActive) Modifier.background(Color.White)
                              else Modifier.softSurface(RoundedCornerShape(999.dp)))
                        .clickable(role = Role.Button) { openChat(id) }
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${index + 1} · " + chatTitle(id),
                        color = if (isActive) Color(0xFF141313) else textDim,
                        fontSize = 12.sp, fontFamily = Kaimux2026.Mono, maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false))
                    // Close session (Kaii 2026-12-18): every pill can be
                    // closed; a session with messages asks first.
                    Box(
                        Modifier.size(28.dp).clip(CircleShape)
                            .clickable(role = Role.Button) {
                                if (AgentMemory.loadChat(this@AiActivity, id)
                                        .any { it.role == "user" }) {
                                    mCloseChatId = id
                                } else {
                                    closeChat(id)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup sesi chat",
                            tint = if (isActive) Color(0xFF141313) else textDim,
                            modifier = Modifier.size(14.dp))
                    }
                }
            }
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .softSurface(CircleShape)
                    .clickable(role = Role.Button) { newChat() },
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_plus),
                    contentDescription = "Sesi agent baru", tint = textDim,
                    modifier = Modifier.size(16.dp))
            }
            // Mode (Chat/Shell/Review) lives in the same row: tap cycles.
            val modeLabel = when (mMode) {
                "terminal" -> "Shell"; "plan" -> "Review"; else -> "Chat"
            }
            Box(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .softSurface(RoundedCornerShape(999.dp))
                    .semantics { selected = mMode != "agent" && mMode != "chat" }
                    .clickable(role = Role.Button) {
                        mMode = when (mMode) {
                            "agent", "chat" -> "terminal"
                            "terminal" -> "plan"
                            else -> "agent"
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(modeLabel, color = textMain, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, maxLines = 1)
            }
        }
    }

    private data class Suggestion(val icon: Int, val textRes: Int)

    private val suggestions = listOf(
        Suggestion(R.drawable.ic_kaimux_terminal, R.string.kaimux_ai_agent_example_1),
        Suggestion(R.drawable.ic_kaimux_files, R.string.kaimux_ai_agent_example_2),
        Suggestion(R.drawable.ic_kaimux_sparkles, R.string.kaimux_ai_agent_example_3),
        Suggestion(R.drawable.ic_kaimux_prompt, R.string.kaimux_ai_agent_example_4)
    )

    @Composable
    private fun EmptyState(modifier: Modifier) {
        LazyColumn(modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            item {
                Spacer(Modifier.height(36.dp))
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(surfaceHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_smart_toy),
                        contentDescription = null, tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    getString(R.string.kaimux_ai_agent_greeting),
                    color = textMain, fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() }
                )
                Text(
                    getString(R.string.kaimux_ai_agent_subtitle, AgentSettings.agentName(this@AiActivity)),
                    color = textDim, fontSize = 14.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 20.dp)
                )
            }
            itemsIndexed(suggestions) { _, suggestion ->
                val prompt = getString(suggestion.textRes)
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp)
                        .springPress()
                        .clip(RoundedCornerShape(18.dp))
                        .kaimuxGlass(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button) {
                            mMode = "agent"
                            mInput = prompt
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painterResource(suggestion.icon), contentDescription = null,
                        tint = accent, modifier = Modifier.size(20.dp)
                    )
                    Text(
                        prompt, color = textMain, fontSize = 15.sp, lineHeight = 20.sp,
                        modifier = Modifier.weight(1f).padding(start = 12.dp)
                    )
                    Icon(
                        painterResource(R.drawable.ic_kaimux_chevron_right),
                        contentDescription = null, tint = textDim,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (!mConfigured) {
                item { KeyCard(Modifier.padding(top = 8.dp, bottom = 16.dp)) }
            }
        }
    }

    @Composable
    private fun KeyCard(modifier: Modifier = Modifier.padding(16.dp)) {
        Column(
            modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .kaimuxGlass(RoundedCornerShape(20.dp), accented = true)
                .padding(20.dp)
        ) {
            Text(
                getString(R.string.kaimux_ai_key_title_id),
                color = textMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                getString(R.string.kaimux_ai_key_body_id),
                color = textDim, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(top = 12.dp)
            ) {
                AiProviderStore.presets().take(5).forEach { preset ->
                    Box(
                        Modifier.padding(end = 8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(surfaceHigh)
                            .clickable { openProfileEditor(preset) }
                            .heightIn(min = 36.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(preset.name, color = accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            OutlinedTextField(
                value = mKeyDraft,
                onValueChange = { mKeyDraft = it },
                label = { Text(getString(R.string.kaimux_ai_key_hint)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { saveKey() }),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { mPanel = "profiles" },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Atur Provider Lain", color = textDim, fontSize = 13.sp)
                }
                TextButton(
                    onClick = { saveKey() },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(getString(R.string.kaimux_ai_key_save_id), color = accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }


    /** One ThoughtLine per agent run: consecutive STEP/DIFF entries (tool
     *  calls, stream steps) merge into a single collapsible row instead of
     *  stacking a "Berpikir" line per step. Also cleans up old sessions
     *  that already accumulated stacked steps. */
    private fun groupedMessages(): List<Message> {
        val out = ArrayList<Message>(mMessages.size)
        for (m in mMessages) {
            val last = out.lastOrNull()
            if ((m.kind == Kind.STEP || m.kind == Kind.DIFF) &&
                last != null && last.kind == Kind.STEP) {
                out[out.size - 1] = Message(Kind.STEP, last.text + "\n\u0001\n" + m.text)
            } else if (m.kind == Kind.DIFF) {
                out.add(Message(Kind.STEP, m.text))
            } else {
                out.add(m)
            }
        }
        return out
    }

    @Composable
    private fun MessageList(modifier: Modifier) {
        val listState = rememberLazyListState()
        LaunchedEffect(mMessages.size, mSending) {
            val target = mMessages.size + if (mSending) 1 else 0
            if (target > 0) listState.animateScrollToItem(target - 1)
        }
        val activeProfile = AiProviderStore.active(this@AiActivity)
        val assistantLabel = AgentSettings.agentName(this@AiActivity)
        LazyColumn(
            modifier.fillMaxWidth().padding(horizontal = 20.dp),
            state = listState
        ) {
            itemsIndexed(groupedMessages()) { _, message ->
                when (message.kind) {
                    Kind.USER -> Row(
                        Modifier.fillMaxWidth().padding(top = 18.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End
                    ) {
                        Box(
                            Modifier.fillMaxWidth(0.85f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(message.text, color = Color(0xFF141313), fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                    Kind.STEP -> StepRow(message.text)
                    Kind.DIFF -> DiffRow(message.text)
                    Kind.ASSISTANT -> Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(26.dp).clip(CircleShape).background(surfaceHigh)
                                    .border(1.dp, hairline, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_smart_toy),
                                    contentDescription = null, tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                assistantLabel, color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                        MarkdownText(message.text, Modifier.padding(top = 8.dp))
                        Row(Modifier.padding(top = 2.dp)) {
                            IconButton(
                                onClick = { copy(message.text) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_copy),
                                    contentDescription = getString(R.string.kaimux_ai_copy),
                                    tint = textDim, modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
            if (mSending) {
                if (mStreamingReasoning.isNotEmpty() || mStreamingText.isNotEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                            Text(
                                assistantLabel, color = accent, fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (mStreamingReasoning.isNotEmpty()) {
                                var showReason by remember { mutableStateOf(false) }
                                Text(
                                    if (showReason) "▼ Penalaran" else "▶ Penalaran…",
                                    color = textDim, fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 6.dp)
                                        .clickable { showReason = !showReason }
                                )
                                if (showReason) {
                                    Text(
                                        mStreamingReasoning, color = textDim, fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                                    )
                                }
                            }
                            if (mStreamingText.isNotEmpty()) {
                                MarkdownText(mStreamingText, Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
                item { WorkingRow() }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    @Composable
    private fun DiffRow(text: String) {
        val lines = text.split("\n")
        val header = lines.firstOrNull().orEmpty()
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp, start = 34.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Kaimux2026.SurfaceLowest)
                .border(1.dp, hairline, RoundedCornerShape(14.dp))
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Kaimux2026.Surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
            ) {
                Text(
                    "DIFF · $header", color = accent, fontSize = 11.sp,
                    fontFamily = Kaimux2026.Mono, fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    "±", color = textDim, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono
                )
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                lines.drop(1).take(14).forEachIndexed { idx, line ->
                    val isAdd = line.startsWith("+")
                    val isDel = line.startsWith("-")
                    val rowBg = when {
                        isAdd -> Color(0x2822C55E)
                        isDel -> Color(0x28EF4444)
                        else -> Color.Transparent
                    }
                    val color = when {
                        isAdd -> Kaimux2026.Accent
                        isDel -> Kaimux2026.Danger
                        else -> textDim
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .background(rowBg)
                            .padding(horizontal = 10.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${idx + 1}".padStart(2, ' '),
                            color = Kaimux2026.Outline.copy(alpha = 0.65f),
                            fontSize = 10.sp,
                            fontFamily = Kaimux2026.Mono,
                            modifier = Modifier.width(22.dp)
                        )
                        Text(
                            line, color = color, fontSize = 11.sp,
                            fontFamily = Kaimux2026.Mono, lineHeight = 15.sp,
                            maxLines = 2
                        )
                    }
                }
            }
        }
    }

    /** ThoughtLine: collapsible real agent step. */
    @Composable
    private fun StepRow(text: String) {
        val parts = text.split("\n\u0001\n")
        var expanded by remember(text) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Row(
                Modifier.clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_sparkles),
                    contentDescription = null, tint = Color.White,
                    modifier = Modifier.size(16.dp))
                Text("Berpikir",
                    color = textDim, fontSize = 14.sp,
                    modifier = Modifier.padding(start = 4.dp))
                val chev by animateFloatAsState(
                    if (expanded) 180f else 0f, tween(240), label = "thoughtChevron")
                Icon(painterResource(R.drawable.ic_kaimux_expand_more),
                    contentDescription = null, tint = textDim,
                    modifier = Modifier.size(16.dp).padding(start = 2.dp).rotate(chev))
            }
            if (expanded) {
                Text(parts.joinToString("\n"), color = textDim, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, lineHeight = 16.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp)
                        .border(1.dp, Color(0xFF353434), RoundedCornerShape(0.dp))
                        .padding(start = 12.dp))
            }
        }
    }

    @Composable
    private fun WorkingRow() {
        val transition = rememberInfiniteTransition(label = "working")
        // ThoughtLine breathing: opacity 1 <-> 0.55, 1.6s ease-in-out infinite
        val pulse by transition.animateFloat(
            initialValue = 0.55f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pulse"
        )
        var elapsed by remember { mutableStateOf(0L) }
        LaunchedEffect(mSendStartMs) {
            while (true) {
                elapsed = (System.currentTimeMillis() - mSendStartMs).coerceAtLeast(0)
                kotlinx.coroutines.delay(100)
            }
        }
        val lastStep = mMessages.lastOrNull { it.kind == Kind.STEP }?.text
            ?.split("\n\u0001\n")?.lastOrNull()
        Column(Modifier.padding(top = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.alpha(pulse)) {
                Icon(painterResource(R.drawable.ic_kaimux_sparkles),
                    contentDescription = null, tint = Color.White,
                    modifier = Modifier.size(16.dp))
                Text(
                    if (mThinkingSlow) getString(R.string.kaimux_ai_thinking_slow,
                        AgentSettings.agentName(this@AiActivity))
                    else "Berpikir",
                    color = textMain, fontSize = 14.sp,
                    modifier = Modifier.padding(start = 4.dp))
                Text(String.format(java.util.Locale.US, "%.1fs", elapsed / 1000f),
                    color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                    modifier = Modifier.padding(start = 6.dp))
            }
            if (!lastStep.isNullOrBlank()) {
                // Thought steps cross-fade with blur, 350ms (Stitch design)
                val stepBlur = remember { Animatable(0f) }
                LaunchedEffect(lastStep) {
                    stepBlur.snapTo(8f)
                    stepBlur.animateTo(0f, tween(350))
                }
                AnimatedContent(
                    targetState = lastStep,
                    transitionSpec = {
                        (fadeIn(tween(350)) togetherWith fadeOut(tween(350)))
                    },
                    label = "thoughtStep",
                    modifier = Modifier.blur(stepBlur.value.dp)
                ) { step ->
                    Text(step, color = textDim, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono, maxLines = 2,
                        modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                }
            }
        }
    }

    /** Lightweight markdown: headings, bold, inline code, bullets, code fences. */
    @Composable
    private fun MarkdownText(text: String, modifier: Modifier = Modifier) {
        Column(modifier.fillMaxWidth()) {
            val parts = text.split("```")
            parts.forEachIndexed { index, part ->
                if (index % 2 == 1) {
                    val code = part.substringAfter('\n', part).trimEnd()
                    val lang = part.substringBefore('\n', "").trim()
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xCC201F1F))
                            .border(1.dp, Color(0xFF353434), RoundedCornerShape(20.dp))
                            .padding(12.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (lang.lowercase() in setOf("sh","bash","zsh","shell","termux"))
                                    "Perintah disarankan" else lang.ifEmpty { "code" },
                                color = textDim, fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            val isShell = lang.lowercase() in setOf("sh", "bash", "zsh", "shell", "termux")
                            if (isShell && code.isNotBlank()) {
                                Row(
                                    Modifier.clip(RoundedCornerShape(999.dp))
                                        .background(Color.White)
                                        .clickable(role = Role.Button) {
                                            val intent = Intent(this@AiActivity, com.termux.app.TermuxActivity::class.java)
                                            intent.putExtra(com.termux.app.TermuxActivity.EXTRA_QUICK_COMMAND, code)
                                            startActivity(intent)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(painterResource(R.drawable.ic_kaimux_terminal),
                                        contentDescription = null, tint = Color(0xFF141313),
                                        modifier = Modifier.size(16.dp))
                                    Text("Jalankan di Terminal", color = Color(0xFF141313),
                                        fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                        modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                            IconButton(onClick = { copy(code) }, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_copy),
                                    contentDescription = getString(R.string.kaimux_ai_copy),
                                    tint = textDim, modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Text(
                            code, color = Kaimux2026.TextMain, fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace, lineHeight = 18.sp,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
                        )
                    }
                } else {
                    part.trim('\n').split('\n').forEach { line ->
                        when {
                            line.isBlank() -> Spacer(Modifier.height(8.dp))
                            line.startsWith("#") -> Text(
                                inlineMarkdown(line.trimStart('#').trim()),
                                color = textMain, fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            line.trimStart().startsWith("- ") ||
                                line.trimStart().startsWith("* ") -> Row(
                                Modifier.padding(vertical = 2.dp)
                            ) {
                                Text("•  ", color = accent, fontSize = 15.sp)
                                Text(
                                    inlineMarkdown(line.trimStart().substring(2)),
                                    color = textMain, fontSize = 14.sp, lineHeight = 20.sp
                                )
                            }
                            else -> Text(
                                inlineMarkdown(line),
                                color = textMain, fontSize = 14.sp, lineHeight = 20.sp
                            )
                        }
                    }
                }
            }
        }
    }

    private fun inlineMarkdown(line: String): AnnotatedString = buildAnnotatedString {
        var rest = line
        while (rest.isNotEmpty()) {
            val bold = rest.indexOf("**")
            val code = rest.indexOf('`')
            when {
                bold >= 0 && (code < 0 || bold < code) -> {
                    val end = rest.indexOf("**", bold + 2)
                    if (end < 0) { append(rest); break }
                    append(rest.substring(0, bold))
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(rest.substring(bold + 2, end))
                    }
                    rest = rest.substring(end + 2)
                }
                code >= 0 -> {
                    val end = rest.indexOf('`', code + 1)
                    if (end < 0) { append(rest); break }
                    append(rest.substring(0, code))
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = accent, background = surfaceHigh
                        )
                    ) { append(rest.substring(code + 1, end)) }
                    rest = rest.substring(end + 1)
                }
                else -> { append(rest); break }
            }
        }
    }

    @Composable
    private fun Composer() {
        mUiVersion
        val activeProfile = AiProviderStore.active(this@AiActivity)
        Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            if (mInput.endsWith("@")) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(bottom = 8.dp)) {
                    listOf("terminal", "git", "repo", "file:~/").forEach { tag ->
                        Box(Modifier.padding(end = 6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                            .clickable { mInput = mInput + tag + " " }
                            .padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Text("@$tag", color = Color.White, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                        }
                    }
                }
            } else if (mInput.startsWith("/") && !mInput.contains(" ")) {
                val needle = mInput.lowercase()
                val cmds = listOf("/agent","/plan","/ask","/terminal","/model","/undo",
                    "/compact","/export","/clear","/new","/memory","/skills","/mcp",
                    "/settings","/eval","/summarize").filter { it.startsWith(needle) }
                if (cmds.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp)) {
                        cmds.forEach { cmd ->
                            Box(Modifier.padding(end = 6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                .clickable {
                                    if (cmd == "/summarize") {
                                        mInput = "Ringkas percakapan sejauh ini jadi poin singkat."
                                    } else { mInput = cmd; send() }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)) {
                                Text(cmd, color = textMain, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }
                }
            }
            if (mPlusOpen) {
                Column(
                    Modifier.width(256.dp).heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                        .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
                        .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                        .padding(8.dp)
                ) {
                    val rows = listOf(
                        Triple("Foto & file", "Unggah dari perangkat") { mPlusOpen = false; mAttachMenu = true },
                        Triple("Pencarian web", if (mWebSearch) "Aktif · agent mencari di web" else "Nonaktif · ketuk untuk aktifkan") {
                            mWebSearch = !mWebSearch; mPlusOpen = false },
                        Triple("/summarize", "Ringkas percakapan sejauh ini") {
                            mPlusOpen = false
                            mInput = "Ringkas percakapan sejauh ini jadi poin singkat." },
                        Triple("Riwayat & panel", "Chat, memory, skills, MCP") {
                            mPlusOpen = false; mDrawerOpen = true },
                        Triple("Mode lain", "Error · Ringkasan · Terjemah") {
                            mPlusOpen = false; mInput = "/" },
                        Triple("Provider & model", "Atur profil AI") {
                            mPlusOpen = false; mPanel = "profiles" }
                    )
                    rows.forEach { (title, sub, action) ->
                        Column(Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(role = Role.Button) { action() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)) {
                            Text(title, color = textMain, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                            Text(sub, color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (mModelOpen) {
                Column(
                    Modifier.width(288.dp)
                        .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
                        .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                        .padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
                ) {
                    Text("MODEL", color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                    AiProviderStore.list(this@AiActivity).forEach { prof ->
                        val active = prof.id == activeProfile.id
                        Row(Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (active) Color.White else Color.Transparent)
                            .clickable(role = Role.Button) {
                                AiProviderStore.setActiveId(this@AiActivity, prof.id)
                                mConfigured = AgnesAi.isConfigured(this@AiActivity)
                                mUiVersion++
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(AiProfile.displayLabel(prof.model.ifBlank { prof.name }),
                                color = if (active) Color(0xFF141313) else textMain,
                                fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                modifier = Modifier.weight(1f), maxLines = 1)
                            Text(AiProfile.displayLabel(prof.name), color = if (active) Color(0xFF141313) else textDim,
                                fontSize = 12.sp, fontFamily = Kaimux2026.Mono, maxLines = 1)
                        }
                    }
                    Text("EFFORT", color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                        listOf("Low","Med","High","Extra","Max").forEach { e ->
                            val active = mEffort == e
                            Box(Modifier.weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Color.White else Color(0xFF201F1F))
                                .clickable(role = Role.Button) { applyEffort(e) }
                                .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center) {
                                Text(e, color = if (active) Color(0xFF141313) else textDim,
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }
                    Text("Effort mengatur temperature profil aktif.",
                        color = textDim, fontSize = 11.sp, fontFamily = Kaimux2026.Mono)
                }
                Spacer(Modifier.height(8.dp))
            }
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xE6201F1F))
                    .padding(12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                BasicTextField(
                    value = mInput,
                    onValueChange = { mInput = it },
                    textStyle = TextStyle(color = textMain, fontSize = 14.sp, lineHeight = 20.sp),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        autoCorrect = true, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 120.dp)
                        .semantics { contentDescription = "Tanya apa saja" },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (mInput.isEmpty()) Text(
                                "Tanya " + AgentSettings.agentName(this@AiActivity) + "…",
                                color = Color(0xFF8E9192), fontSize = 14.sp)
                            inner()
                        }
                    }
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(CircleShape)
                        .background(Color(0xFF2B2A2A))
                        .clickable(role = Role.Button) {
                            mPlusOpen = !mPlusOpen; mModelOpen = false },
                        contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_kaimux_plus),
                            contentDescription = "Sumber dan perintah", tint = textDim,
                            modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Row(Modifier.weight(1f, fill = false)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF2B2A2A))
                        .clickable(role = Role.Button) {
                            mModelOpen = !mModelOpen; mPlusOpen = false }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${AiProfile.displayLabel(activeProfile.model.ifBlank { activeProfile.name })} · $mEffort",
                            color = textMain, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        Icon(painterResource(R.drawable.ic_kaimux_expand_more),
                            contentDescription = null, tint = textDim,
                            modifier = Modifier.size(16.dp).padding(start = 2.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    if (!mSending) {
                        Box(Modifier.size(32.dp).clip(CircleShape)
                            .clickable(role = Role.Button) {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                                }
                                runCatching { mVoiceLauncher.launch(intent) }
                            }, contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_kaimux_mic),
                                contentDescription = getString(R.string.kaimux_ai_voice),
                                tint = textDim, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Box(Modifier.size(32.dp).clip(CircleShape)
                        .background(Color.White)
                        .clickable(role = Role.Button, enabled = mSending || mInput.isNotBlank()) {
                            if (mSending) stop() else send() },
                        contentAlignment = Alignment.Center) {
                        Icon(painterResource(
                                if (mSending) R.drawable.ic_kaimux_stop else R.drawable.ic_kaimux_arrow_up),
                            contentDescription = if (mSending) "Hentikan" else getString(R.string.kaimux_ai_send),
                            tint = Color(0xFF141313), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }

    /** Golden-task self test: exercises read-only core tools without mutating state. */
    private fun runEval(): String {
        val tools = AgentTools(this, mTermuxService)
        val checks = listOf(
            "todo" to tools.execute("todo_list", org.json.JSONObject()),
            "glob" to tools.execute("glob_files",
                org.json.JSONObject("{\"pattern\":\"*.md\"}")),
            "memory" to tools.execute("memory_list", org.json.JSONObject()),
            "device" to tools.execute("device_info", org.json.JSONObject()),
            "skills" to tools.execute("skill_list", org.json.JSONObject()),
            "mcp" to tools.execute("mcp_list_servers", org.json.JSONObject())
        )
        val parallel = if (mTermuxService != null) {
            AgnesAgent.cancelRequested = false
            val t0 = System.currentTimeMillis()
            val res = tools.execute("run_parallel", org.json.JSONObject(
                "{\"tasks\":[{\"name\":\"eval-a\",\"command\":\"sleep 3; echo A-selesai\"},{\"name\":\"eval-b\",\"command\":\"sleep 3; echo B-selesai\"},{\"name\":\"eval-c\",\"command\":\"sleep 3; echo C-selesai\"}],\"timeout_seconds\":30}"))
            val secs = (System.currentTimeMillis() - t0) / 1000
            listOf("paralel-3x3dtk=" + secs + "dtk" to res)
        } else listOf("paralel" to "error: service belum terhubung")
        return (checks + parallel).joinToString("\n\n") { (name, result) ->
            (if (result.startsWith("error")) "Gagal: " else "OK: ") + name + ": " +
                if (name.startsWith("paralel")) result
                else result.lineSequence().firstOrNull().orEmpty()
        }
    }

    @Composable
    private fun Drawer() {
        Box(Modifier.fillMaxSize().background(Color(0x99000000))
            .clickable { mDrawerOpen = false }) {
            Column(
                Modifier.fillMaxHeight().width(320.dp)
                    .background(surface)
                    .clickable(enabled = false) {}
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(getString(R.string.kaimux_ai_panel_history),
                        color = textMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = { mDrawerOpen = false }) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = null, tint = textDim,
                            modifier = Modifier.size(22.dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        .clip(RoundedCornerShape(16.dp)).background(surfaceHigh)
                        .clickable(role = Role.Button) { newChat() }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_edit),
                        contentDescription = null, tint = accent,
                        modifier = Modifier.size(20.dp))
                    Text(getString(R.string.kaimux_ai_agent_new), color = textMain,
                        fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp))
                }
                mUiVersion
                val active = AgentMemory.activeChatId(this@AiActivity)
                for (id in AgentMemory.listChats(this@AiActivity)) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (id == active) surfaceHigh else Color.Transparent)
                            .clickable(role = Role.Button) { openChat(id) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(chatTitle(id), color = textMain, fontSize = 14.sp,
                            maxLines = 1, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            if (AgentMemory.loadChat(this@AiActivity, id)
                                    .any { it.role == "user" }) {
                                mCloseChatId = id
                            } else {
                                closeChat(id)
                            }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(painterResource(R.drawable.ic_kaimux_delete),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(17.dp))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (AgentTools.hasTurnCheckpoint(this@AiActivity)) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(14.dp)).background(surfaceHigh)
                            .clickable(role = Role.Button) {
                                mDrawerOpen = false
                                undoTurn()
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Undo Edit Turn Terakhir", color = accent, fontSize = 14.sp)
                    }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) {
                            mDrawerOpen = false
                            exportChat()
                        }
                        .padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_share),
                        contentDescription = null, tint = accent,
                        modifier = Modifier.size(19.dp))
                    Text("Ekspor Obrolan (.md)", color = textMain, fontSize = 15.sp,
                        modifier = Modifier.padding(start = 12.dp))
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) {
                            mDrawerOpen = false
                            mPanel = "profiles"
                        }
                        .padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_sparkles),
                        contentDescription = null, tint = accent,
                        modifier = Modifier.size(19.dp))
                    Text("Provider & Model AI", color = textMain, fontSize = 15.sp,
                        modifier = Modifier.padding(start = 12.dp))
                }
                listOf(
                    "memory" to R.string.kaimux_ai_panel_memory,
                    "skills" to R.string.kaimux_ai_panel_skills,
                    "mcp" to R.string.kaimux_ai_panel_mcp,
                    "settings" to R.string.kaimux_ai_panel_settings,
                    "eval" to R.string.kaimux_ai_panel_eval
                ).forEach { (key, label) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) {
                                mDrawerOpen = false
                                if (key == "settings") {
                                    openProfileEditor(AiProviderStore.active(this@AiActivity))
                                    return@clickable
                                }
                                mPanel = key
                            }
                            .padding(vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_sparkles),
                            contentDescription = null, tint = accent,
                            modifier = Modifier.size(19.dp))
                        Text(getString(label), color = textMain, fontSize = 15.sp,
                            modifier = Modifier.padding(start = 12.dp))
                    }
                }
                val tokens = AgentMemory.estimateTokens(
                    AgentMemory.loadChat(this@AiActivity))
                Text("Konteks obrolan ini: ±$tokens token · batas ±${AgentSettings.contextLimit(this@AiActivity)}",
                    color = textDim, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 16.dp))
            }
        }
    }

    @Composable
    private fun Panel(kind: String) {
        val title = when (kind) {
            "profiles" -> "Provider & Model AI"
            "memory" -> getString(R.string.kaimux_ai_panel_memory)
            "skills" -> getString(R.string.kaimux_ai_panel_skills)
            "mcp" -> getString(R.string.kaimux_ai_panel_mcp)
            "eval" -> getString(R.string.kaimux_ai_panel_eval)
            else -> getString(R.string.kaimux_ai_panel_settings)
        }
        AlertDialog(
            onDismissRequest = { mPanel = null },
            containerColor = surface,
            title = { Text(title, color = textMain) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (kind) {
                        "profiles" -> {
                            mUiVersion
                            val all = AiProviderStore.list(this@AiActivity)
                            val activeId = AiProviderStore.activeId(this@AiActivity)
                            all.forEach { p ->
                                val isActive = p.id == activeId
                                Row(
                                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isActive) surfaceHigh else Color.Transparent)
                                        .border(1.dp, if (isActive) accent else hairline, RoundedCornerShape(14.dp))
                                        .clickable {
                                            AiProviderStore.setActiveId(this@AiActivity, p.id)
                                            mConfigured = AgnesAi.isConfigured(this@AiActivity)
                                            mUiVersion++
                                            mPanel = null
                                        }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            AiProfile.displayLabel(p.name) + if (isActive) " · Aktif" else "",
                                            color = if (isActive) accent else textMain,
                                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            "${AiProfile.displayLabel(p.model)} (${p.protocol})",
                                            color = textDim, fontSize = 12.sp, maxLines = 1
                                        )
                                    }
                                    TextButton(onClick = { openProfileEditor(p) }) {
                                        Text("Edit", color = textDim, fontSize = 12.sp)
                                    }
                                    if (all.size > 1) {
                                        IconButton(onClick = {
                                            AiProviderStore.deleteProfile(this@AiActivity, p.id)
                                            mConfigured = AgnesAi.isConfigured(this@AiActivity)
                                            mUiVersion++
                                        }, modifier = Modifier.size(32.dp)) {
                                            Icon(painterResource(R.drawable.ic_kaimux_delete),
                                                contentDescription = null, tint = textDim,
                                                modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                            TextButton(
                                onClick = { openProfileEditor(null) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("+ Tambah Provider / Model Baru", color = accent)
                            }
                        }
                        "memory" -> {
                            mUiVersion
                            val facts = AgentMemory.factsMap(this@AiActivity)
                            if (facts.isEmpty()) {
                                Text("Belum ada ingatan. Suruh ${AgentSettings.agentName(this@AiActivity)} mengingat sesuatu.",
                                    color = textDim, fontSize = 14.sp)
                            }
                            facts.forEach { (key, value) ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(key, color = accent, fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold)
                                        Text(value, color = textMain, fontSize = 14.sp)
                                    }
                                    IconButton(onClick = {
                                        AgentMemory.deleteFact(this@AiActivity, key)
                                        mUiVersion++
                                    }, modifier = Modifier.size(36.dp)) {
                                        Icon(painterResource(R.drawable.ic_kaimux_delete),
                                            contentDescription = null, tint = textDim,
                                            modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                        "skills" -> Text(
                            AgentTools(this@AiActivity, null).skillList(),
                            color = textMain, fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace, lineHeight = 19.sp)
                        "mcp" -> Text(
                            AgentTools(this@AiActivity, null).execute(
                                "mcp_list_servers", org.json.JSONObject()),
                            color = textMain, fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace, lineHeight = 19.sp)
                        "eval" -> {
                            var evalText by remember { mutableStateOf("Menjalankan self-test…") }
                            LaunchedEffect(Unit) {
                                mExecutor.execute {
                                    val res = runEval()
                                    mMain.post { evalText = res }
                                }
                            }
                            Text(evalText, color = textMain, fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace, lineHeight = 19.sp)
                        }
                        else -> {
                            Text("Template Cepat", color = textDim, fontSize = 12.sp)
                            Row(
                                Modifier.horizontalScroll(rememberScrollState())
                                    .padding(top = 6.dp, bottom = 10.dp)
                            ) {
                                AiProviderStore.presets().forEach { preset ->
                                    Box(
                                        Modifier.padding(end = 8.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(surfaceHigh)
                                            .border(1.dp, hairline, RoundedCornerShape(999.dp))
                                            .clickable {
                                                mProfileNameDraft = preset.name
                                                mAssistantNameDraft = preset.assistantName
                                                mProtoDraft = preset.protocol
                                                mModelDraft = preset.model
                                                mModelsDraft = preset.models?.toList() ?: emptyList()
                                                mBaseDraft = preset.baseUrl
                                                mToolsDraft = preset.supportsTools
                                                mStreamDraft = preset.supportsStreaming
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text(preset.name, color = accent, fontSize = 12.sp)
                                    }
                                }
                            }
                            Text("Protokol API", color = textDim, fontSize = 12.sp)
                            Row(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                                listOf(
                                    AiProfile.PROTO_OPENAI to "OpenAI",
                                    AiProfile.PROTO_ANTHROPIC to "Anthropic",
                                    AiProfile.PROTO_GEMINI to "Gemini"
                                ).forEach { (protoId, label) ->
                                    val selected = mProtoDraft == protoId
                                    Box(
                                        Modifier.padding(end = 8.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (selected) textMain else surfaceHigh)
                                            .border(1.dp, if (selected) textMain else hairline, RoundedCornerShape(999.dp))
                                            .clickable { mProtoDraft = protoId }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text(label, color = if (selected) bg else textDim, fontSize = 12.sp)
                                    }
                                }
                            }
                            Text("Nama Profil", color = textDim, fontSize = 12.sp)
                            OutlinedTextField(mProfileNameDraft, { mProfileNameDraft = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                            Text("Nama Asisten", color = textDim, fontSize = 12.sp)
                            OutlinedTextField(mAssistantNameDraft, { mAssistantNameDraft = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                            Text("Model", color = textDim, fontSize = 12.sp)
                            OutlinedTextField(mModelDraft, { mModelDraft = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                            if (mModelsDraft.isNotEmpty()) {
                                Column(Modifier.padding(bottom = 8.dp)) {
                                    mModelsDraft.forEach { knownModel ->
                                        val selected = mModelDraft == knownModel
                                        Box(
                                            Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (selected) textMain else surfaceHigh)
                                                .clickable { mModelDraft = knownModel }
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                        ) {
                                            Text(knownModel,
                                                color = if (selected) bg else textDim,
                                                fontSize = 12.sp, maxLines = 1)
                                        }
                                    }
                                }
                            }
                            Text("Base URL", color = textDim, fontSize = 12.sp)
                            OutlinedTextField(mBaseDraft, { mBaseDraft = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                            Text("API key", color = textDim, fontSize = 12.sp)
                            OutlinedTextField(mKeyDraft, { mKeyDraft = it },
                                singleLine = true,
                                placeholder = { Text("Kosongkan kalau tidak diganti") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                            Text("Instruksi / Persona (opsional)", color = textDim, fontSize = 12.sp)
                            OutlinedTextField(mPersonaDraft, { mPersonaDraft = it },
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = { mToolsDraft = !mToolsDraft }) {
                                    Text(if (mToolsDraft) "Native Tools" else "JSON Tools",
                                        color = if (mToolsDraft) accent else textDim, fontSize = 12.sp)
                                }
                                TextButton(onClick = { mStreamDraft = !mStreamDraft }) {
                                    Text(if (mStreamDraft) "Streaming" else "Non-stream",
                                        color = if (mStreamDraft) accent else textDim, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (kind == "settings") {
                    TextButton(onClick = {
                        val existingId = mEditingProfileId ?: AiProviderStore.activeId(this@AiActivity)
                        val existing = AiProviderStore.list(this@AiActivity)
                            .firstOrNull { it.id == existingId }
                        val profile = (existing?.copy() ?: AiProfile()).apply {
                            id = existingId
                            name = mProfileNameDraft.ifBlank { "Custom" }
                            assistantName = mAssistantNameDraft.ifBlank { name }
                            protocol = mProtoDraft
                            model = mModelDraft.trim()
                            models = ArrayList(mModelsDraft)
                            baseUrl = mBaseDraft.trim()
                            systemPersona = mPersonaDraft
                            supportsTools = mToolsDraft
                            supportsStreaming = mStreamDraft
                            if (mKeyDraft.isNotBlank()) apiKey = mKeyDraft.trim()
                        }
                        AiProviderStore.saveProfile(this@AiActivity, profile, true)
                        mKeyDraft = ""
                        mConfigured = AgnesAi.isConfigured(this@AiActivity)
                        mUiVersion++
                        mPanel = null
                    }) { Text("Simpan") }
                } else {
                    TextButton(onClick = { mPanel = null }) { Text("Tutup") }
                }
            },
            dismissButton = {
                if (kind == "settings") {
                    TextButton(onClick = { mPanel = null }) { Text("Batal") }
                }
            }
        )
    }

    @Composable
    private fun AttachMenu() {
        AlertDialog(
            onDismissRequest = { mAttachMenu = false },
            containerColor = surface,
            title = { Text(getString(R.string.kaimux_ai_attach), color = textMain) },
            text = {
                Column {
                    listOf(
                        "Lampirkan file teks" to {
                            mAttachMenu = false
                            mAttachLauncher.launch(arrayOf("text/*", "application/json"))
                        },
                        "Sisipkan path home" to {
                            mAttachMenu = false
                            mInput = (mInput + " ~/").trim()
                        },
                        "Minta ${AgentSettings.agentName(this@AiActivity)} baca terminal" to {
                            mAttachMenu = false
                            mMode = "agent"
                            mInput = "Baca sesi terminal aktif dan jelaskan isinya"
                        }
                    ).forEach { (label, action) ->
                        Text(label, color = textMain, fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { action() }
                                .padding(vertical = 13.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mAttachMenu = false }) { Text("Batal") }
            }
        )
    }
}

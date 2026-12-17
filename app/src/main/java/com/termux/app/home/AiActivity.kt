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
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.draw.clip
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

    private enum class Kind { USER, ASSISTANT, STEP }
    private data class Message(val kind: Kind, val text: String)

    private val mExecutor = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private var mMessages by mutableStateOf<List<Message>>(emptyList())
    private var mInput by mutableStateOf("")
    private var mMode by mutableStateOf("agent")
    private var mSending by mutableStateOf(false)
    private var mThinkingSlow by mutableStateOf(false)
    private var mKeyDraft by mutableStateOf("")
    private var mConfigured by mutableStateOf(false)
    private var mPanel by mutableStateOf<String?>(null)
    private var mDrawerOpen by mutableStateOf(false)
    private var mAttachMenu by mutableStateOf(false)
    private var mModelDraft by mutableStateOf("")
    private var mApproval by mutableStateOf<Pair<String, String>?>(null)
    @Volatile private var mApprovalResult: Boolean? = null
    private var mBaseDraft by mutableStateOf("")
    private var mUiVersion by mutableStateOf(0)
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
        mConfigured = AgnesAi.isConfigured(this)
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

    private fun systemPrompt(): String = when (mMode) {
        "terminal" -> "You are a Termux shell expert inside Kaimux, an Android " +
            "terminal. Answer in Indonesian. Give the exact command first in a " +
            "code block, then a one-line explanation. Warn before destructive commands."
        "error" -> "You explain terminal and programming errors. Answer in " +
            "Indonesian: what it means, why it happened, and the concrete fix."
        "summary" -> "Summarize the user's text in Indonesian, keeping the key " +
            "points as short bullets."
        "translate" -> "Translate the user's text. Indonesian becomes English, " +
            "English becomes Indonesian. Output only the translation."
        else -> "You are Agnes AI inside Kaimux. Answer in the user's language, " +
            "concise and helpful."
    }

    private fun send() {
        val prompt = mInput.trim()
        if (prompt.isEmpty() || mSending) return
        when (prompt.lowercase()) {
            "/new" -> { mInput = ""; newChat(); return }
            "/memory" -> { mInput = ""; mPanel = "memory"; return }
            "/skills" -> { mInput = ""; mPanel = "skills"; return }
            "/mcp" -> { mInput = ""; mPanel = "mcp"; return }
            "/settings" -> { mInput = ""; mPanel = "settings"; return }
            "/plan" -> { mInput = ""; mMode = "plan"; return }
            "/agent" -> { mInput = ""; mMode = "agent"; return }
        }
        if (!AgnesAi.isConfigured(this)) {
            mConfigured = false
            return
        }
        mInput = ""
        mSending = true
        mThinkingSlow = false
        val gen = ++mSendGen
        mMain.postDelayed({ if (mSending && mSendGen == gen) mThinkingSlow = true }, 15000L)
        val history = mMessages.filter { it.kind != Kind.STEP }.map { it.text }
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
                        applicationContext, mTermuxService, transcript, prompt
                    ) { step ->
                        mMain.post { mMessages = mMessages + Message(Kind.STEP, step) }
                    }
                } else {
                    AgnesAi.chat(applicationContext, system, history, prompt)
                }
            } catch (e: Exception) {
                val detail = e.message?.take(160).orEmpty()
                val base = getString(R.string.kaimux_ai_error)
                if (detail.isNotEmpty()) "$base ($detail)" else base
            }
            mMain.post {
                runCatching { AgentForegroundService.stop(this@AiActivity) }
                if (mSendGen == gen) {
                    mSending = false
                    mThinkingSlow = false
                }
                mMessages = mMessages + Message(Kind.ASSISTANT, reply.trim())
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

    // ---- Palette -----------------------------------------------------------
    private val bg = Color(0xFF0B0D0C)
    private val surface = Color(0xFF171A18)
    private val surfaceHigh = Color(0xFF20241F)
    private val hairline = Color(0x1FFFFFFF)
    private val accent = Color(0xFF96D5AF)
    private val textMain = Color(0xFFF2F4F2)
    private val textDim = Color(0xFFA7AEA9)

    @Composable
    private fun AiScreen() {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = accent, background = bg, surface = surface, onSurface = textMain
            )
        ) {
            Box(Modifier.fillMaxSize().background(bg)) {
            Column(Modifier.fillMaxSize()) {
                TopBar()
                ModeChips()
                if (mMessages.isEmpty() && !mSending) {
                    EmptyState(Modifier.weight(1f))
                } else {
                    if (!mConfigured) {
                        Box(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState())) {
                            KeyCard()
                        }
                    }
                    MessageList(Modifier.weight(1f))
                }
                Composer()
            }
            if (mDrawerOpen) Drawer()
            mPanel?.let { Panel(it) }
            if (mAttachMenu && mPanel == null) AttachMenu()
            mApproval?.let { (tool, args) ->
                AlertDialog(
                    onDismissRequest = { mApprovalResult = false },
                    containerColor = surface,
                    title = { Text("Izinkan Agnes?", color = textMain) },
                    text = {
                        Text("Tool berisiko: $tool\n$args", color = textDim,
                            fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    },
                    confirmButton = {
                        Row {
                            TextButton(onClick = {
                                AgnesAgent.rememberApproval(tool)
                                mApprovalResult = true
                            }) { Text("Selalu") }
                            TextButton(onClick = { mApprovalResult = true }) { Text("Izinkan") }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { mApprovalResult = false }) { Text("Tolak") }
                    }
                )
            }
            }
        }
    }

    @Composable
    private fun TopBar() {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { finish() }) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_arrow_back),
                    contentDescription = getString(R.string.kaimux_back),
                    tint = textMain, modifier = Modifier.size(24.dp)
                )
            }
            IconButton(onClick = { mDrawerOpen = true }) {
                Icon(
                    painterResource(R.drawable.ic_menu),
                    contentDescription = getString(R.string.kaimux_ai_menu),
                    tint = textMain, modifier = Modifier.size(24.dp)
                )
            }
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(surfaceHigh)
                    .border(1.dp, hairline, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_sparkles),
                    contentDescription = null, tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Agnes", color = textMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    AgnesAi.model(this@AiActivity) + " · " + modeLabel(mMode).lowercase(),
                    color = textDim, fontSize = 12.sp, maxLines = 1
                )
            }
            IconButton(onClick = {
                mModelDraft = AgnesAi.model(this@AiActivity)
                mBaseDraft = AgnesAi.baseUrl(this@AiActivity)
                mPanel = "settings"
            }) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_settings),
                    contentDescription = getString(R.string.kaimux_ai_panel_settings),
                    tint = textDim, modifier = Modifier.size(22.dp)
                )
            }
            if (mMessages.isNotEmpty()) {
                IconButton(onClick = { newChat() }) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_edit),
                        contentDescription = getString(R.string.kaimux_ai_agent_new),
                        tint = textDim, modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun ModeChips() {
        Row(
            Modifier.fillMaxWidth().selectableGroup()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 8.dp, end = 16.dp)
        ) {
            for (mode in modes) {
                val active = mMode == mode
                Box(
                    Modifier.padding(end = 8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) textMain else surface)
                        .border(1.dp, if (active) textMain else hairline, RoundedCornerShape(999.dp))
                        .semantics { selected = active }
                        .clickable(role = Role.RadioButton) { mMode = mode }
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        modeLabel(mode),
                        color = if (active) bg else textDim,
                        fontSize = 13.sp, maxLines = 1,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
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
                    Modifier.size(52.dp).clip(CircleShape).background(surfaceHigh)
                        .border(1.dp, hairline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_sparkles),
                        contentDescription = null, tint = accent,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    getString(R.string.kaimux_ai_agent_greeting),
                    color = textMain, fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() }
                )
                Text(
                    getString(R.string.kaimux_ai_agent_subtitle),
                    color = textDim, fontSize = 14.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 20.dp)
                )
            }
            itemsIndexed(suggestions) { _, suggestion ->
                val prompt = getString(suggestion.textRes)
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(surface)
                        .border(1.dp, hairline, RoundedCornerShape(18.dp))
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
                .clip(RoundedCornerShape(18.dp))
                .background(surface)
                .border(1.dp, Color(0x4096D5AF), RoundedCornerShape(18.dp))
                .padding(16.dp)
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
            TextButton(
                onClick = { saveKey() },
                modifier = Modifier.align(Alignment.End).padding(top = 6.dp).heightIn(min = 48.dp)
            ) {
                Text(getString(R.string.kaimux_ai_key_save_id))
            }
        }
    }

    @Composable
    private fun MessageList(modifier: Modifier) {
        val listState = rememberLazyListState()
        LaunchedEffect(mMessages.size, mSending) {
            val target = mMessages.size + if (mSending) 1 else 0
            if (target > 0) listState.animateScrollToItem(target - 1)
        }
        LazyColumn(
            modifier.fillMaxWidth().padding(horizontal = 20.dp),
            state = listState
        ) {
            itemsIndexed(mMessages) { _, message ->
                when (message.kind) {
                    Kind.USER -> Row(
                        Modifier.fillMaxWidth().padding(top = 18.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End
                    ) {
                        Box(
                            Modifier.widthIn(max = 300.dp)
                                .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                                .background(surfaceHigh)
                                .padding(horizontal = 16.dp, vertical = 11.dp)
                        ) {
                            Text(message.text, color = textMain, fontSize = 15.sp, lineHeight = 21.sp)
                        }
                    }
                    Kind.STEP -> StepRow(message.text)
                    Kind.ASSISTANT -> Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(26.dp).clip(CircleShape).background(surfaceHigh)
                                    .border(1.dp, hairline, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_sparkles),
                                    contentDescription = null, tint = accent,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                "Agnes", color = textDim, fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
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
                item { WorkingRow() }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    /** Tool steps: quiet monospace rows, tap to expand the full text. */
    @Composable
    private fun StepRow(text: String) {
        var expanded by remember(text) { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, start = 34.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(surface)
                .border(1.dp, hairline, RoundedCornerShape(12.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(R.drawable.ic_kaimux_prompt),
                contentDescription = null, tint = accent,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text, color = textDim, fontSize = 12.sp,
                fontFamily = FontFamily.Monospace, lineHeight = 16.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                modifier = Modifier.weight(1f).padding(start = 8.dp)
            )
        }
    }

    @Composable
    private fun WorkingRow() {
        val transition = rememberInfiniteTransition(label = "working")
        val pulse by transition.animateFloat(
            initialValue = 0.35f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(700, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse"
        )
        Row(
            Modifier.padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(surfaceHigh)
                    .border(1.dp, hairline, CircleShape).alpha(pulse),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_sparkles),
                    contentDescription = null, tint = accent,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                getString(
                    if (mThinkingSlow) R.string.kaimux_ai_thinking_slow
                    else R.string.kaimux_ai_agent_working
                ),
                color = textDim, fontSize = 14.sp,
                modifier = Modifier.padding(start = 10.dp).alpha(pulse)
            )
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
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0E1110))
                            .border(1.dp, hairline, RoundedCornerShape(14.dp))
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                lang.ifEmpty { "code" }, color = textDim, fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            val isShell = lang.lowercase() in setOf("sh", "bash", "zsh", "shell", "termux")
                            if (isShell && code.isNotBlank()) {
                                IconButton(
                                    onClick = {
                                        val intent = Intent(this@AiActivity, com.termux.app.TermuxActivity::class.java)
                                        intent.putExtra(com.termux.app.TermuxActivity.EXTRA_QUICK_COMMAND, code)
                                        startActivity(intent)
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_kaimux_prompt),
                                        contentDescription = "Jalankan di Terminal",
                                        tint = accent, modifier = Modifier.size(15.dp)
                                    )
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
                            code, color = Color(0xFFD6E4D8), fontSize = 13.sp,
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
                                    color = textMain, fontSize = 15.sp, lineHeight = 22.sp
                                )
                            }
                            else -> Text(
                                inlineMarkdown(line),
                                color = textMain, fontSize = 15.sp, lineHeight = 22.sp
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
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(surface)
                    .border(1.dp, hairline, RoundedCornerShape(28.dp))
                    .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(surfaceHigh)
                        .clickable(role = Role.Button) { mAttachMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_plus),
                        contentDescription = getString(R.string.kaimux_ai_attach),
                        tint = textMain, modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = mInput,
                    onValueChange = { mInput = it },
                    textStyle = TextStyle(color = textMain, fontSize = 16.sp),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        autoCorrect = true,
                        imeAction = ImeAction.Send
                    ),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    maxLines = 5,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp, max = 130.dp)
                        .semantics {
                            contentDescription = getString(R.string.kaimux_ai_agent_hint)
                        },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (mInput.isEmpty()) {
                                Text(
                                    getString(
                                        if (mMode == "agent") R.string.kaimux_ai_agent_hint
                                        else R.string.kaimux_ai_hint_id
                                    ),
                                    color = textDim, fontSize = 16.sp
                                )
                            }
                            inner()
                        }
                    }
                )
                if (mInput.isBlank() && !mSending) {
                    IconButton(onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                        }
                        runCatching { mVoiceLauncher.launch(intent) }
                    }) {
                        Icon(
                            painterResource(R.drawable.ic_kaimux_mic),
                            contentDescription = getString(R.string.kaimux_ai_voice),
                            tint = textDim, modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (mSending) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(textMain)
                            .clickable(role = Role.Button) { stop() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_kaimux_stop),
                            contentDescription = getString(R.string.kaimux_ai_agent_stop),
                            tint = bg, modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    val ready = mInput.isNotBlank()
                    Box(
                        Modifier.size(44.dp).clip(CircleShape)
                            .background(if (ready) accent else surfaceHigh)
                            .clickable(role = Role.Button, enabled = ready) { send() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_kaimux_arrow_up),
                            contentDescription = getString(R.string.kaimux_ai_send),
                            tint = if (ready) bg else textDim,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
            Text(
                "Agnes bisa salah, cek hasil penting.",
                color = textDim, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)
            )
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
        return checks.joinToString("\n\n") { (name, result) ->
            (if (result.startsWith("error")) "✗ " else "✓ ") + name + ": " +
                result.lineSequence().firstOrNull().orEmpty()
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
                            AgentMemory.deleteChat(this@AiActivity, id)
                            if (id == active) openChat(AgentMemory.activeChatId(this@AiActivity))
                            mUiVersion++
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(painterResource(R.drawable.ic_kaimux_delete),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(17.dp))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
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
                                    mModelDraft = AgnesAi.model(this@AiActivity)
                                    mBaseDraft = AgnesAi.baseUrl(this@AiActivity)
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
                Text("Konteks obrolan ini: ±$tokens token · compact otomatis di ±9000",
                    color = textDim, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 16.dp))
            }
        }
    }

    @Composable
    private fun Panel(kind: String) {
        val title = getString(when (kind) {
            "memory" -> R.string.kaimux_ai_panel_memory
            "skills" -> R.string.kaimux_ai_panel_skills
            "mcp" -> R.string.kaimux_ai_panel_mcp
            "eval" -> R.string.kaimux_ai_panel_eval
            else -> R.string.kaimux_ai_panel_settings
        })
        AlertDialog(
            onDismissRequest = { mPanel = null },
            containerColor = surface,
            title = { Text(title, color = textMain) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (kind) {
                        "memory" -> {
                            mUiVersion
                            val facts = AgentMemory.factsMap(this@AiActivity)
                            if (facts.isEmpty()) {
                                Text("Belum ada ingatan. Suruh Agnes mengingat sesuatu.",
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
                            Row(
                                Modifier.horizontalScroll(rememberScrollState())
                                    .padding(bottom = 10.dp)
                            ) {
                                listOf(
                                    Triple("Agnes Flash", AgnesAi.DEFAULT_MODEL, AgnesAi.DEFAULT_BASE_URL),
                                    Triple("Ollama Lokal", "qwen2.5-coder:7b", "http://127.0.0.1:11434/v1"),
                                    Triple("OpenRouter", "anthropic/claude-sonnet-4", "https://openrouter.ai/api/v1")
                                ).forEach { (label, presetModel, presetBase) ->
                                    Box(
                                        Modifier.padding(end = 8.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(surfaceHigh)
                                            .border(1.dp, hairline, RoundedCornerShape(999.dp))
                                            .clickable {
                                                mModelDraft = presetModel
                                                mBaseDraft = presetBase
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text(label, color = accent, fontSize = 12.sp)
                                    }
                                }
                            }
                            Text("Model", color = textDim, fontSize = 13.sp)
                            OutlinedTextField(mModelDraft, { mModelDraft = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                            Text("Base URL", color = textDim, fontSize = 13.sp)
                            OutlinedTextField(mBaseDraft, { mBaseDraft = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                            Text("API key", color = textDim, fontSize = 13.sp)
                            OutlinedTextField(mKeyDraft, { mKeyDraft = it },
                                singleLine = true,
                                placeholder = { Text("Kosongkan kalau tidak diganti") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        }
                    }
                }
            },
            confirmButton = {
                if (kind == "settings") {
                    TextButton(onClick = {
                        val key = if (mKeyDraft.isBlank()) AgnesAi.apiKey(this@AiActivity)
                            else mKeyDraft
                        AgnesAi.saveSettings(this@AiActivity, key, mModelDraft, mBaseDraft)
                        mKeyDraft = ""
                        mConfigured = AgnesAi.isConfigured(this@AiActivity)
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
                        "Minta Agnes baca terminal" to {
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

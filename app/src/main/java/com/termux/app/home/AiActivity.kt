package com.termux.app.home

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import android.os.PersistableBundle
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.TermuxService
import java.util.concurrent.Executors

/**
 * Agnes AI, multipurpose, with the user's own API key. Modes cover general
 * chat, terminal commands for Termux, explaining errors, summarizing, and
 * translating. The same key powers music recommendations.
 */
class AiActivity : AppCompatActivity() {

    private data class Message(val fromUser: Boolean, val text: String)

    private val mExecutor = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private var mMessages by mutableStateOf<List<Message>>(emptyList())
    private var mInput by mutableStateOf("")
    private var mMode by mutableStateOf("agent")
    private var mSending by mutableStateOf(false)
    private var mThinkingSlow by mutableStateOf(false)
    private var mKeyDraft by mutableStateOf("")
    private var mConfigured by mutableStateOf(false)

    private val modes = listOf("agent", "chat", "terminal", "error", "summary", "translate")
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
        // Chat survives rotation/process death; the key draft never does.
        outState.putString("input", mInput)
        outState.putString("mode", mMode)
        val recent = mMessages.takeLast(50)
        outState.putStringArrayList("msg_from", ArrayList(recent.map { it.fromUser.toString() }))
        outState.putStringArrayList("msg_text", ArrayList(recent.map { it.text }))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            mInput = it.getString("input").orEmpty()
            mMode = it.getString("mode")?.takeIf { m -> m in modes } ?: "agent"
            val from = it.getStringArrayList("msg_from").orEmpty()
            val text = it.getStringArrayList("msg_text").orEmpty()
            mMessages = text.indices.map { i -> Message(from.getOrNull(i) == "true", text[i]) }
        }
        if (savedInstanceState == null) {
            // Agent transcript persists across restarts (memory + compaction).
            mMessages = AgentMemory.loadChat(this)
                .filter { it.role != "summary" }
                .map { Message(it.role == "user", it.text) }
        }
        mConfigured = AgnesAi.isConfigured(this)
        bindService(
            Intent(this, TermuxService::class.java),
            mServiceConnection, Context.BIND_AUTO_CREATE
        )
        setContent { AiScreen() }
    }

    override fun onDestroy() {
        runCatching { unbindService(mServiceConnection) }
        super.onDestroy()
    }

    private fun modeLabel(mode: String): String = getString(
        when (mode) {
            "agent" -> R.string.kaimux_ai_mode_agent_id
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
        if (!AgnesAi.isConfigured(this)) {
            mConfigured = false
            return
        }
        mInput = ""
        mSending = true
        mThinkingSlow = false
        mMain.postDelayed({ if (mSending) mThinkingSlow = true }, 15000L)
        val history = mMessages.map { it.text }
        mMessages = mMessages + Message(true, prompt)
        val system = systemPrompt()
        val agentMode = mMode == "agent"
        mExecutor.execute {
            val reply = try {
                if (agentMode) {
                    val transcript = AgentMemory.loadChat(applicationContext)
                    AgnesAgent.run(
                        applicationContext, mTermuxService, transcript, prompt
                    ) { step ->
                        mMain.post { mMessages = mMessages + Message(false, step) }
                    }
                } else {
                    AgnesAi.chat(applicationContext, system, history, prompt)
                }
            } catch (e: Exception) {
                getString(R.string.kaimux_ai_error)
            }
            mMain.post {
                mSending = false
                mThinkingSlow = false
                mMessages = mMessages + Message(false, reply.trim())
            }
        }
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
            // AI replies can echo pasted secrets: hide from clipboard previews.
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, R.string.kaimux_ai_copied, Toast.LENGTH_SHORT).show()
    }

    
private fun Modifier.fadingEdge(): Modifier = drawWithContent {
    drawContent()
    val fade = 36.dp.toPx()
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color(0xFF070907)),
            startX = size.width - fade, endX = size.width),
        topLeft = Offset(size.width - fade, 0f),
        size = Size(fade, size.height))
}

@Composable
    private fun AiScreen() {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Color(0xFF96D5AF),
                background = Color(0xFF070907),
                surface = Color(0xFF121316),
                onSurface = Color.White
            )
        ) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0C120E), Color(0xFF070907), Color(0xFF050705))
                    )
                )
            ) {
                Box(
                    Modifier.fillMaxWidth().height(300.dp).background(
                        Brush.radialGradient(
                            listOf(Color(0xFF2E6B4F).copy(alpha = 0.35f), Color.Transparent)
                        )
                    )
                )
                Column(Modifier.fillMaxSize()) {
                    TopBar()
                    ModeChips()
                    if (mMessages.isEmpty() && !mSending) {
                        EmptyState(Modifier.weight(1f))
                    } else {
                        if (!mConfigured) Box(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) { KeyCard() }
                        MessageList(Modifier.weight(1f))
                    }
                    InputBar()
                }
            }
        }
    }

    @Composable
    private fun TopBar() {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { finish() }) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_arrow_back),
                    contentDescription = getString(R.string.kaimux_back),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            Icon(
                painterResource(R.drawable.ic_kaimux_sparkles),
                contentDescription = null,
                tint = Color(0xFF96D5AF),
                modifier = Modifier.size(20.dp).padding(start = 4.dp)
            )
            Text(
                text = getString(R.string.kaimux_ai_title).uppercase(),
                color = Color(0xFFC4C4CC),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.4.sp,
                modifier = Modifier.weight(1f).padding(start = 8.dp)
            )
            if (mMessages.isNotEmpty()) {
                IconButton(onClick = { mMessages = emptyList(); AgentMemory.clearChat(this@AiActivity) }) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_delete),
                        contentDescription = getString(R.string.kaimux_ai_clear),
                        tint = Color(0xFFA1A1AA),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun ModeChips() {
        Row(
            Modifier.fillMaxWidth().selectableGroup().fadingEdge().horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 6.dp, end = 8.dp)
        ) {
            for (mode in modes) {
                val active = mMode == mode
                Box(
                    Modifier.padding(end = 8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) Color.White else Color(0xFF1C1D21))
                        .border(
                            1.dp,
                            if (active) Color.White else Color(0x33FFFFFF),
                            RoundedCornerShape(999.dp)
                        )
                        .semantics { selected = active }
                        .clickable(role = Role.RadioButton) { mMode = mode }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = modeLabel(mode).uppercase(),
                        color = if (active) Color(0xFF070708) else Color.White,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                }
            }
        }
    }

    private data class Example(val mode: String, val textRes: Int)

    private val examples = listOf(
        Example("terminal", R.string.kaimux_ai_example_file_size),
        Example("terminal", R.string.kaimux_ai_example_install_python),
        Example("error", R.string.kaimux_ai_example_permission),
        Example("summary", R.string.kaimux_ai_example_summarize),
        Example("translate", R.string.kaimux_ai_example_translate)
    )

    /** Examples first, key second: a new user sees the value before the form. */
    @Composable
    private fun EmptyState(modifier: Modifier) {
        LazyColumn(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            item {
                Text(
                    text = getString(
                        if (mConfigured) R.string.kaimux_ai_empty_connected_title
                        else R.string.kaimux_ai_empty_title
                    ),
                    color = Color.White,
                    fontSize = 22.sp,
                    modifier = Modifier.padding(top = 20.dp).semantics { heading() }
                )
                Text(
                    text = getString(
                        if (mConfigured) R.string.kaimux_ai_empty_connected_body
                        else R.string.kaimux_ai_empty_body
                    ),
                    color = Color(0xFFC4C4CC),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
                )
            }
            itemsIndexed(examples) { _, example ->
                val prompt = getString(example.textRes)
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF121316))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                        .semantics(mergeDescendants = true) {
                            contentDescription = modeLabel(example.mode) + ": " + prompt
                        }
                        .clickable(role = Role.Button) {
                            // Fill mode + text only; the user decides when to send.
                            mMode = example.mode
                            mInput = prompt
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = modeLabel(example.mode).uppercase(),
                        color = Color(0xFF96D5AF),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        text = prompt,
                        color = Color.White,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            if (!mConfigured) {
                item { KeyCard(Modifier.padding(top = 6.dp, bottom = 16.dp)) }
            }
        }
    }

    @Composable
    private fun KeyCard(modifier: Modifier = Modifier.padding(16.dp)) {
        Column(
            modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF121316))
                .border(1.dp, Color(0x4096D5AF), RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Text(
                text = getString(R.string.kaimux_ai_key_title_id),
                color = Color.White,
                fontSize = 16.sp,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = getString(R.string.kaimux_ai_key_body_id),
                color = Color(0xFFC4C4CC),
                fontSize = 13.sp,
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
            modifier.fillMaxWidth().padding(horizontal = 16.dp),
            state = listState
        ) {
            itemsIndexed(mMessages) { _, message ->
                Column(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalAlignment = if (message.fromUser) {
                        Alignment.End
                    } else {
                        Alignment.Start
                    }
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(16.dp))
                            .background(
                                if (message.fromUser) Color(0xFF2E6B4F)
                                else Color(0xFF1C1D21)
                            )
                            .border(
                                1.dp,
                                if (message.fromUser) Color(0xFF2E6B4F)
                                else Color(0x33FFFFFF),
                                RoundedCornerShape(16.dp)
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = message.text,
                            color = Color.White,
                            fontSize = 14.sp
                        )
                    }
                    if (!message.fromUser) {
                        TextButton(onClick = { copy(message.text) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(
                                text = getString(R.string.kaimux_ai_copy),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
            if (mSending) {
                item {
                    Row(
                        Modifier.padding(top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            color = Color(0xFF96D5AF),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = getString(if (mThinkingSlow) R.string.kaimux_ai_thinking_slow else R.string.kaimux_ai_thinking),
                            color = Color(0xFFA1A1AA),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(start = 10.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun InputBar() {
        Row(
            Modifier.fillMaxWidth().padding(16.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1C1D21))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = mInput,
                onValueChange = { mInput = it },
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences, autoCorrect = true),
                maxLines = 4,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 120.dp)
                    .semantics { contentDescription = getString(R.string.kaimux_ai_hint_id) },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (mInput.isEmpty()) {
                            Text(
                                text = getString(R.string.kaimux_ai_hint_id),
                                color = Color(0xFFA1A1AA),
                                fontSize = 15.sp
                            )
                        }
                        inner()
                    }
                }
            )
            IconButton(onClick = { send() }) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_arrow_up),
                    contentDescription = getString(R.string.kaimux_ai_send),
                    tint = if (mInput.isBlank()) Color(0xFFA1A1AA) else Color(0xFF96D5AF),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

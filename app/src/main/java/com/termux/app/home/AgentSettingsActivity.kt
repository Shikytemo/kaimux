package com.termux.app.home

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import java.io.File

/**
 * Pengaturan Agent (glass UI, Kaii 2026-12-18).
 * Every row is real: agent name, provider/model/key (masked), context
 * limit, auto-compact, instructions file, MCP servers, skills, memory,
 * approval mode. No dummy servers/skills/paths.
 */
class AgentSettingsActivity : AppCompatActivity() {

    private var mVersion by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onResume() {
        super.onResume()
        mVersion++
    }

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    @Composable
    private fun Screen() {
        mVersion
        var nameDialog by remember { mutableStateOf(false) }
        var contextDialog by remember { mutableStateOf(false) }
        var approvalDialog by remember { mutableStateOf(false) }
        var yoloConfirm by remember { mutableStateOf(false) }
        var deleteMemoryDialog by remember { mutableStateOf(false) }
        var skillsOpen by remember { mutableStateOf(false) }

        val agentName = AgentSettings.agentName(this)
        val profile = AiProviderStore.active(this)
        val key = profile.apiKey.orEmpty().trim()
        val maskedKey = if (key.isEmpty()) "belum ada API key"
            else "API key ••••" + key.takeLast(4)
        val limit = AgentSettings.contextLimit(this)
        val instructions = AgentSettings.instructionsFile()
        val mcp = AgentSettings.mcpServers()
        val skills = AgentSettings.skillNames()
        val skillsOn = skills.count { AgentSettings.isSkillEnabled(this, it) }
        val facts = AgentMemory.factsMap(this).size

        MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    Modifier.fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header: back + effective name uppercase + Simpan
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .glassSurface(CircleShape, cornerRadius = 999.dp)
                                .clickable(role = Role.Button) { finish() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_arrow_back),
                                contentDescription = "Kembali", tint = textMain,
                                modifier = Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(agentName.uppercase(), color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                            Text("Pengaturan", color = textMain, fontSize = 28.sp,
                                lineHeight = 34.sp, fontFamily = Kaimux2026.Sans,
                                fontWeight = FontWeight.Bold)
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(role = Role.Button) {
                                    Toast.makeText(this@AgentSettingsActivity,
                                        "Tersimpan", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("Simpan", color = Color(0xFF141313), fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono, fontWeight = FontWeight.Medium)
                        }
                    }

                    GroupLabel("MODEL & CONTEXT")
                    GroupCard {
                        SettingRow(
                            icon = R.drawable.ic_kaimux_smart_toy,
                            title = "Nama Agent",
                            subtitle = agentName + if (AgentSettings.hasManualName(this@AgentSettingsActivity))
                                "" else " · default dari namamu"
                        ) { nameDialog = true }
                        Divider()
                        SettingRow(
                            icon = R.drawable.ic_kaimux_sparkles,
                            title = "Provider",
                            subtitle = "${AiProfile.displayLabel(profile.name)} · ${AiProfile.displayLabel(profile.model)} · $maskedKey"
                        ) {
                            startActivity(Intent(this@AgentSettingsActivity, AiActivity::class.java)
                                .putExtra(AiActivity.EXTRA_OPEN_PANEL, "profiles"))
                        }
                        Divider()
                        SettingRow(
                            icon = R.drawable.ic_kaimux_prompt,
                            title = "Batas context",
                            subtitle = "±${limit / 1000}k token"
                        ) { contextDialog = true }
                        Divider()
                        SwitchRow(
                            icon = R.drawable.ic_kaimux_refresh,
                            title = "Ringkas otomatis",
                            subtitle = "Compact di 85% batas context",
                            checked = AgentSettings.autoCompact(this@AgentSettingsActivity)
                        ) { AgentSettings.setAutoCompact(this@AgentSettingsActivity, it); mVersion++ }
                        Divider()
                        SettingRow(
                            icon = R.drawable.ic_kaimux_file,
                            title = "Instruksi sistem",
                            subtitle = instructions?.let { "~/${it.name}" }
                                ?: "belum ada · ketuk untuk buat ~/AGENTS.md"
                        ) { openInstructions(instructions) }
                    }

                    GroupLabel("MCP & SKILLS")
                    GroupCard {
                        if (mcp.isEmpty()) {
                            SettingRow(
                                icon = R.drawable.ic_kaimux_cloud,
                                title = "Server MCP",
                                subtitle = "belum ada · buat ~/.kaimux-agent/mcp.json"
                            ) { openMcpConfig() }
                        } else {
                            mcp.forEachIndexed { i, server ->
                                if (i > 0) Divider()
                                SwitchRow(
                                    icon = R.drawable.ic_kaimux_cloud,
                                    title = server.name,
                                    subtitle = server.transport +
                                        if (server.enabled) " · aktif" else " · nonaktif",
                                    checked = server.enabled
                                ) {
                                    AgentSettings.setMcpEnabled(server.name, it)
                                    mVersion++
                                }
                            }
                        }
                        Divider()
                        SettingRow(
                            icon = R.drawable.ic_kaimux_sparkles,
                            title = "Skills",
                            subtitle = if (skills.isEmpty())
                                "belum ada · ~/.kaimux-agent/skills/<nama>/SKILL.md"
                            else "$skillsOn dari ${skills.size} aktif",
                            chevron = if (skillsOpen) "▴" else "▾"
                        ) { skillsOpen = !skillsOpen }
                        if (skillsOpen) {
                            skills.forEach { skill ->
                                Divider()
                                SwitchRow(
                                    icon = R.drawable.ic_kaimux_file,
                                    title = skill,
                                    subtitle = if (AgentSettings.isSkillEnabled(
                                            this@AgentSettingsActivity, skill))
                                        "aktif" else "nonaktif",
                                    checked = AgentSettings.isSkillEnabled(
                                        this@AgentSettingsActivity, skill)
                                ) {
                                    AgentSettings.setSkillEnabled(
                                        this@AgentSettingsActivity, skill, it)
                                    mVersion++
                                }
                            }
                        }
                    }

                    GroupLabel("OPENCODE CLI")
                    GroupCard {
                        val oc = OpenCodeManager.getStatus(this@AgentSettingsActivity)
                        val ocSubtitle = when {
                            !oc.abiSupported -> "ABI ${oc.arch} tidak didukung"
                            oc.isReadyToRun() -> "v${oc.version.ifBlank { "?" }} · siap dipakai · ${OpenCodeManager.formatBytes(oc.sizeBytes)}"
                            oc.installed -> "v${oc.version.ifBlank { "?" }} · perlu glibc runtime"
                            else -> "Binary belum diunduh · ketuk untuk unduh"
                        }
                        SettingRow(
                            icon = R.drawable.ic_kaimux_deployed_code,
                            title = "OpenCode Binary",
                            subtitle = ocSubtitle
                        ) {
                            startActivity(Intent(this@AgentSettingsActivity, OpenCodeSettingsActivity::class.java))
                        }
                    }

                    GroupLabel("INGATAN & IZIN")
                    GroupCard {
                        SwitchRow(
                            icon = R.drawable.ic_kaimux_save,
                            title = "Ingatan lintas sesi",
                            subtitle = "$facts catatan tersimpan",
                            checked = AgentSettings.memoryEnabled(this@AgentSettingsActivity)
                        ) { AgentSettings.setMemoryEnabled(this@AgentSettingsActivity, it); mVersion++ }
                        Divider()
                        val approvalMode = AgentSettings.approvalMode(this@AgentSettingsActivity)
                        SettingRow(
                            icon = R.drawable.ic_kaimux_terminal,
                            title = "Izin eksekusi perintah",
                            subtitle = AgentSettings.approvalModeLabel(approvalMode) +
                                " · " + AgentSettings.approvalModeDescription(approvalMode)
                        ) { approvalDialog = true }
                        Divider()
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { deleteMemoryDialog = true }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_delete),
                                contentDescription = null, tint = Kaimux2026.Danger,
                                modifier = Modifier.size(18.dp))
                            Text("Hapus semua ingatan", color = Kaimux2026.Danger,
                                fontSize = 14.sp, fontFamily = Kaimux2026.Sans,
                                modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }

            if (nameDialog) NameDialog(agentName) { nameDialog = false }
            if (contextDialog) ChoiceDialog(
                title = "Batas context",
                choices = AgentSettings.CONTEXT_CHOICES.map { "±${it / 1000}k token" to it },
                selected = limit,
                onPick = { AgentSettings.setContextLimit(this, it); mVersion++ },
                onDismiss = { contextDialog = false }
            )
            if (approvalDialog) {
                val modes = listOf(
                    AgentSettings.APPROVAL_ASK,
                    AgentSettings.APPROVAL_EDIT,
                    AgentSettings.APPROVAL_SAFE,
                    AgentSettings.APPROVAL_YOLO
                )
                ChoiceDialog(
                    title = "Izin eksekusi perintah",
                    choices = modes.map { AgentSettings.approvalModeLabel(it) to it },
                    descriptions = modes.map { AgentSettings.approvalModeDescription(it) },
                    selected = AgentSettings.approvalMode(this),
                    onPick = {
                        if (it == AgentSettings.APPROVAL_YOLO &&
                            AgentSettings.approvalMode(this) != AgentSettings.APPROVAL_YOLO
                        ) {
                            yoloConfirm = true
                        } else {
                            AgentSettings.setApprovalMode(this, it)
                            mVersion++
                        }
                    },
                    onDismiss = { approvalDialog = false }
                )
            }
            if (yoloConfirm) {
                AlertDialog(
                    onDismissRequest = { yoloConfirm = false },
                    containerColor = Kaimux2026.Surface,
                    title = { Text("Aktifkan mode YOLO?", color = textMain) },
                    text = {
                        Text("Agent akan menjalankan tool dan perintah tanpa bertanya lagi. " +
                            "Aturan tolak (deny) di permissions.json tetap berlaku, " +
                            "tapi perintah berisiko bisa langsung jalan. Aktifkan hanya " +
                            "kalau kamu percaya tugasnya.",
                            color = textDim, fontSize = 13.sp, lineHeight = 19.sp)
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            AgentSettings.setApprovalMode(this, AgentSettings.APPROVAL_YOLO)
                            yoloConfirm = false
                            mVersion++
                            Toast.makeText(this@AgentSettingsActivity,
                                "Mode YOLO aktif", Toast.LENGTH_SHORT).show()
                        }) { Text("Aktifkan YOLO", color = Kaimux2026.Danger) }
                    },
                    dismissButton = {
                        TextButton(onClick = { yoloConfirm = false }) {
                            Text("Batal", color = textDim)
                        }
                    }
                )
            }
            if (deleteMemoryDialog) {
                AlertDialog(
                    onDismissRequest = { deleteMemoryDialog = false },
                    containerColor = Kaimux2026.Surface,
                    title = { Text("Hapus semua ingatan?", color = textMain) },
                    text = {
                        Text("$facts catatan ingatan agent akan dihapus permanen.",
                            color = textDim, fontSize = 14.sp)
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            AgentMemory.clearFacts(this@AgentSettingsActivity)
                            deleteMemoryDialog = false
                            mVersion++
                            Toast.makeText(this@AgentSettingsActivity,
                                "Ingatan dihapus", Toast.LENGTH_SHORT).show()
                        }) { Text("Hapus", color = Kaimux2026.Danger) }
                    },
                    dismissButton = {
                        TextButton(onClick = { deleteMemoryDialog = false }) {
                            Text("Batal", color = textDim)
                        }
                    }
                )
            }
        }
    }

    private fun openInstructions(existing: File?) {
        val file = existing ?: File(
            com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH, "AGENTS.md")
        if (!file.isFile()) {
            runCatching {
                file.writeText("# Instruksi ${AgentSettings.agentName(this)}\n\n" +
                    "Tulis instruksi sistem agent di sini.\n")
            }
        }
        startActivity(Intent(this, TextEditorActivity::class.java)
            .putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.absolutePath))
    }

    private fun openMcpConfig() {
        val file = AgentSettings.mcpConfigFile()
        if (!file.isFile()) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText("{\n  \"servers\": {}\n}\n")
            }
        }
        startActivity(Intent(this, TextEditorActivity::class.java)
            .putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.absolutePath))
    }

    @Composable
    private fun NameDialog(current: String, onDismiss: () -> Unit) {
        var draft by remember {
            mutableStateOf(
                if (AgentSettings.hasManualName(this)) current else "")
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Kaimux2026.Surface,
            title = { Text("Nama Agent", color = textMain) },
            text = {
                Column {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        placeholder = { Text(AgentSettings.agentName(this@AgentSettingsActivity)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Kosongkan untuk balik ke default \"<namamu> Agent\".",
                        color = textDim, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    AgentSettings.setAgentName(this@AgentSettingsActivity, draft)
                    mVersion++
                    onDismiss()
                    Toast.makeText(this@AgentSettingsActivity,
                        "Tersimpan", Toast.LENGTH_SHORT).show()
                }) { Text("Simpan", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Batal", color = textDim) }
            }
        )
    }

    @Composable
    private fun <T> ChoiceDialog(
        title: String,
        choices: List<Pair<String, T>>,
        selected: T,
        onPick: (T) -> Unit,
        onDismiss: () -> Unit,
        descriptions: List<String>? = null
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Kaimux2026.Surface,
            title = { Text(title, color = textMain) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEachIndexed { index, (label, value) ->
                        val active = value == selected
                        val desc = descriptions?.getOrNull(index).orEmpty()
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) Color.White else Color(0x14FFFFFF))
                                .clickable(role = Role.Button) { onPick(value); onDismiss() }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(label,
                                color = if (active) Color(0xFF141313) else textMain,
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                fontFamily = Kaimux2026.Mono)
                            if (desc.isNotEmpty()) {
                                Text(desc,
                                    color = if (active) Color(0xFF3A3838) else textDim,
                                    fontSize = 12.sp, lineHeight = 16.sp,
                                    fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("Batal", color = textDim) }
            }
        )
    }

    @Composable
    private fun GroupLabel(text: String) {
        Text(text, color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
    }

    @Composable
    private fun GroupCard(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxWidth()
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .padding(vertical = 4.dp)
        ) { content() }
    }

    @Composable
    private fun Divider() {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp)
                .background(Color(0xFF353434))
        )
    }

    @Composable
    private fun SettingRow(
        icon: Int,
        title: String,
        subtitle: String,
        chevron: String = "›",
        onClick: () -> Unit
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { onClick() }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.White,
                modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = textMain, fontSize = 14.sp, fontFamily = Kaimux2026.Sans)
                Text(subtitle, color = textDim, fontSize = 12.sp, lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Mono, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Text(chevron, color = textDim, fontSize = 14.sp)
        }
    }

    @Composable
    private fun SwitchRow(
        icon: Int,
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.White,
                modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = textMain, fontSize = 14.sp, fontFamily = Kaimux2026.Sans)
                Text(subtitle, color = textDim, fontSize = 12.sp, lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Mono, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            GlassSwitch(checked) { onChange(it) }
        }
    }

    /** Design switch: white track + dark knob on, dark bordered track off. */
    @Composable
    private fun GlassSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
        val knobOffset by animateDpAsState(
            targetValue = if (checked) 20.dp else 2.dp,
            animationSpec = tween(180), label = "switchKnob"
        )
        Box(
            Modifier.width(44.dp).height(26.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (checked) Color.White else Color(0xFF201F1F))
                .border(1.dp, Color(0xFF353434), RoundedCornerShape(999.dp))
                .clickable(role = Role.Switch) { onChange(!checked) }
        ) {
            Box(
                Modifier.offset(x = knobOffset, y = 2.dp).size(20.dp)
                    .clip(CircleShape)
                    .background(if (checked) Color(0xFF141313) else Color(0xFFC4C7C7))
            )
        }
    }
}

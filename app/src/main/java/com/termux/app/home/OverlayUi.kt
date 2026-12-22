package com.termux.app.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R

/** One rendered line of the active terminal transcript. */
data class OverlayTerminalLine(val text: String, val prompt: Boolean)

/** A selectable Termux terminal session in the mini terminal panel. */
data class OverlayTerminalSession(val handle: String, val title: String)

/**
 * Observable state shared by the floating overlay window and the preview on
 * the settings screen. All values come from real services in the live window;
 * the preview fills it with clearly labelled sample content.
 */
class OverlayUiState {
    var expanded by mutableStateOf(false)
    var tab by mutableStateOf(0)
    var uptime by mutableStateOf("00:00")

    var terminalAvailable by mutableStateOf(false)
    var terminalLines by mutableStateOf<List<OverlayTerminalLine>>(emptyList())
    var terminalCleared by mutableStateOf(false)
    var terminalInput by mutableStateOf("")
    var terminalSessions by mutableStateOf<List<OverlayTerminalSession>>(emptyList())
    var terminalSessionHandle by mutableStateOf("")
    var terminalSessionPickerOpen by mutableStateOf(false)

    var agnesInput by mutableStateOf("")
    var agnesReply by mutableStateOf("")
    var agnesError by mutableStateOf("")
    var agnesLoading by mutableStateOf(false)
    var agnesConfigured by mutableStateOf(true)
    var agnesCommand by mutableStateOf("")

    var musicHasTrack by mutableStateOf(false)
    var musicTitle by mutableStateOf("")
    var musicArtist by mutableStateOf("")
    var musicPlaying by mutableStateOf(false)
    var musicPositionMs by mutableStateOf(0)
    var musicDurationMs by mutableStateOf(0)
    var musicArtwork by mutableStateOf<Bitmap?>(null)
    var musicArtKey by mutableStateOf("")
}

interface OverlayActions {
    fun onExpand()
    fun onCollapse()
    fun onTab(index: Int)
    fun onDrag(dx: Float, dy: Float)
    fun onDragEnd()
    fun onTerminalCtrlC()
    fun onTerminalClear()
    fun onTerminalOpen()
    fun onTerminalInput(value: String)
    fun onTerminalSend()
    fun onTerminalSessionPicker(open: Boolean)
    fun onTerminalSessionSelect(handle: String)
    fun onAgnesInput(value: String)
    fun onAgnesSend()
    fun onAgnesCancel()
    fun onAgnesPaste()
    fun onAgnesOpen()
    fun onMusicPrev()
    fun onMusicToggle()
    fun onMusicNext()
    fun onMusicOpen()
}

// Reference palette tokens (already mirrored by Kaimux2026).
private val OverlayPrimary = Kaimux2026.Accent
private val OverlayOnPrimary = Color(0xFF141313)
private val OverlaySurfaceContainer = Kaimux2026.SurfaceHigh
private val OverlaySurfaceHighest = Kaimux2026.SurfaceHighest
private val OverlayOutlineVariant = Kaimux2026.Hairline
private val OverlayOnSurface = Kaimux2026.TextMain
private val OverlayOnSurfaceVariant = Kaimux2026.TextDim
private val OverlayDanger = Kaimux2026.Danger
private val OverlayBoxBg = Color(0xFF0E0E0E)
private val OverlayBoxBorder = Color(0xFF353434)

@Composable
fun OverlayPill(
    state: OverlayUiState,
    actions: OverlayActions,
    modifier: Modifier = Modifier
) {
    val desc = stringResource(R.string.kaimux_overlay_pill_desc)
    Row(
        modifier = modifier
            .height(36.dp)
            .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {},
                    onDrag = { change, amount ->
                        change.consume()
                        actions.onDrag(amount.x, amount.y)
                    },
                    onDragEnd = { actions.onDragEnd() },
                    onDragCancel = { actions.onDragEnd() }
                )
            }
            .clickable(role = Role.Button, onClick = actions::onExpand)
            .semantics { contentDescription = desc }
            .padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(OverlayPrimary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_terminal),
                contentDescription = null,
                tint = OverlayOnPrimary,
                modifier = Modifier.size(14.dp)
            )
        }
        Text(
            text = state.uptime,
            color = OverlayOnSurface,
            fontSize = 12.sp,
            fontFamily = Kaimux2026.Mono,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun OverlayMiniWindow(
    state: OverlayUiState,
    actions: OverlayActions,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(256.dp)
            .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OverlayTopBar(state, actions)
        when (state.tab) {
            0 -> TerminalPanel(state, actions)
            1 -> AgnesPanel(state, actions)
            else -> MusicPanel(state, actions)
        }
    }
}

@Composable
private fun OverlayTopBar(state: OverlayUiState, actions: OverlayActions) {
    val tabs = listOf(
        Triple(R.drawable.ic_kaimux_terminal, R.string.kaimux_overlay_mini_terminal, 0),
        Triple(R.drawable.ic_kaimux_smart_toy, R.string.kaimux_overlay_mini_agnes, 1),
        Triple(R.drawable.ic_kaimux_music_note, R.string.kaimux_overlay_mini_music, 2)
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
    ) {
        // Full-header drag surface placed behind the controls. The tab pills and
        // minimize button are later siblings with their own click handling, so
        // they take the touch instead of starting a drag. Keeping the drag area
        // across the whole header (not only the small handle) means the window
        // can still be moved while the terminal input/IME is focused.
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(actions) {
                    detectDragGestures(
                        onDragStart = {},
                        onDrag = { change, amount ->
                            change.consume()
                            actions.onDrag(amount.x, amount.y)
                        },
                        onDragEnd = { actions.onDragEnd() },
                        onDragCancel = { actions.onDragEnd() }
                    )
                }
        )
        // Drag handle
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_drag_indicator),
                contentDescription = stringResource(R.string.kaimux_overlay_drag_window),
                tint = OverlayOnSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }

        // Segmented tab switch
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .clip(RoundedCornerShape(999.dp))
                .background(OverlaySurfaceContainer.copy(alpha = 0.9f))
                .border(1.dp, OverlayOutlineVariant, RoundedCornerShape(999.dp))
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { (iconRes, descRes, index) ->
                val active = state.tab == index
                val desc = stringResource(descRes)
                Box(
                    modifier = Modifier
                        .size(width = 32.dp, height = 28.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) OverlayPrimary else Color.Transparent)
                        .clickable(role = Role.Tab) { actions.onTab(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = desc,
                        tint = if (active) OverlayOnPrimary else OverlayOnSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Minimize to capsule
        val collapseDesc = stringResource(R.string.kaimux_overlay_collapse)
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(28.dp)
                .clip(CircleShape)
                .background(OverlaySurfaceContainer.copy(alpha = 0.9f))
                .border(1.dp, OverlayOutlineVariant, CircleShape)
                .clickable(role = Role.Button, onClick = actions::onCollapse),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_close_fullscreen),
                contentDescription = collapseDesc,
                tint = OverlayOnSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun MiniInnerBox(
    modifier: Modifier = Modifier,
    padding: Dp = 6.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(OverlayBoxBg.copy(alpha = 0.9f))
            .border(1.dp, OverlayBoxBorder.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(padding),
        content = content
    )
}

@Composable
private fun MiniPillButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(OverlaySurfaceContainer.copy(alpha = if (enabled) 0.95f else 0.35f))
            .border(
                1.dp,
                OverlayOutlineVariant.copy(alpha = if (enabled) 1f else 0.4f),
                shape
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            color = if (enabled) OverlayOnSurface else OverlayOnSurfaceVariant.copy(alpha = 0.5f),
            fontSize = 12.sp,
            fontFamily = Kaimux2026.Mono,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun MiniLink(label: String, description: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            color = OverlayPrimary,
            fontSize = 12.sp,
            fontFamily = Kaimux2026.Mono,
            fontWeight = FontWeight.Medium
        )
        Icon(
            painter = painterResource(R.drawable.ic_kaimux_open_in_new),
            contentDescription = description,
            tint = OverlayPrimary,
            modifier = Modifier.size(12.dp)
        )
    }
}

@Composable
private fun TerminalPanel(state: OverlayUiState, actions: OverlayActions) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val sessions = state.terminalSessions
        val selectedIndex = sessions.indexOfFirst { it.handle == state.terminalSessionHandle }
            .let { if (it < 0) 0 else it }
        val selected = sessions.getOrNull(selectedIndex)
        val chipShape = RoundedCornerShape(999.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(chipShape)
                .background(OverlaySurfaceContainer)
                .border(1.dp, OverlayOutlineVariant, chipShape)
                .clickable(
                    enabled = state.terminalAvailable && sessions.isNotEmpty(),
                    role = Role.Button
                ) { actions.onTerminalSessionPicker(!state.terminalSessionPickerOpen) }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            val chipText = if (selected == null || !state.terminalAvailable) {
                stringResource(R.string.kaimux_overlay_no_terminal)
            } else {
                stringResource(
                    R.string.kaimux_overlay_session_chip,
                    selectedIndex + 1,
                    sessions.size,
                    selected.title
                )
            }
            Text(
                text = chipText,
                color = if (state.terminalAvailable) OverlayOnSurface else OverlayOnSurfaceVariant,
                fontSize = 11.sp,
                fontFamily = Kaimux2026.Mono,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (state.terminalSessionPickerOpen && sessions.isNotEmpty()) {
            val pickerShape = RoundedCornerShape(12.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 132.dp)
                    .clip(pickerShape)
                    .background(OverlaySurfaceContainer.copy(alpha = 0.96f))
                    .border(1.dp, OverlayOutlineVariant, pickerShape)
                    .verticalScroll(rememberScrollState())
                    .padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                sessions.forEachIndexed { index, item ->
                    val active = item.handle == state.terminalSessionHandle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (active) OverlayPrimary.copy(alpha = 0.16f)
                                else Color.Transparent
                            )
                            .clickable(role = Role.Button) {
                                actions.onTerminalSessionSelect(item.handle)
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "${index + 1}",
                            color = OverlayOnSurfaceVariant,
                            fontSize = 11.sp,
                            fontFamily = Kaimux2026.Mono
                        )
                        Text(
                            text = item.title,
                            color = if (active) OverlayOnSurface else OverlayOnSurfaceVariant,
                            fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (active) {
                            Text(
                                text = "●",
                                color = OverlayPrimary,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }
        MiniInnerBox(
            modifier = Modifier.heightIn(min = 56.dp),
            padding = 4.dp
        ) {
            val lines = state.terminalLines
            if (lines.isEmpty()) {
                val placeholder = when {
                    !state.terminalAvailable -> stringResource(R.string.kaimux_overlay_no_terminal)
                    state.terminalCleared -> stringResource(R.string.kaimux_overlay_log_cleared)
                    else -> stringResource(R.string.kaimux_overlay_no_output)
                }
                Text(
                    text = placeholder,
                    color = OverlayOnSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Mono,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                lines.takeLast(3).forEach { line ->
                    Text(
                        text = line.text,
                        color = if (line.prompt) OverlayOnSurfaceVariant else OverlayOnSurface,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = Kaimux2026.Mono,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            MiniPillButton("^C", enabled = state.terminalAvailable) { actions.onTerminalCtrlC() }
            MiniPillButton("Clear", enabled = state.terminalAvailable) { actions.onTerminalClear() }
            Spacer(Modifier.weight(1f))
            MiniLink(
                label = "Buka",
                description = stringResource(R.string.kaimux_overlay_open_terminal)
            ) { actions.onTerminalOpen() }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val inputShape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(inputShape)
                    .background(OverlaySurfaceContainer)
                    .border(1.dp, OverlayOutlineVariant, inputShape)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (state.terminalInput.isEmpty()) {
                    Text(
                        text = stringResource(R.string.kaimux_overlay_terminal_input_hint),
                        color = OverlayOnSurfaceVariant,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = state.terminalInput,
                    onValueChange = actions::onTerminalInput,
                    enabled = state.terminalAvailable,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = OverlayOnSurface,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono
                    ),
                    cursorBrush = SolidColor(OverlayPrimary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { actions.onTerminalSend() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { if (it.isFocused) keyboard?.show() }
                )
            }
            val sendDesc = stringResource(R.string.kaimux_overlay_send_command)
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(
                        if (state.terminalAvailable) OverlayPrimary
                        else OverlaySurfaceContainer.copy(alpha = 0.5f)
                    )
                    .clickable(enabled = state.terminalAvailable, role = Role.Button) {
                        actions.onTerminalSend()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_kaimux_arrow_up),
                    contentDescription = sendDesc,
                    tint = if (state.terminalAvailable) OverlayOnPrimary
                    else OverlayOnSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun AgnesPanel(state: OverlayUiState, actions: OverlayActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MiniInnerBox(
            modifier = Modifier.heightIn(min = 64.dp),
            padding = 8.dp
        ) {
            when {
                state.agnesLoading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        color = OverlayPrimary,
                        strokeWidth = 1.5.dp
                    )
                    Text(
                        text = "Mencari jawaban…",
                        color = OverlayOnSurfaceVariant,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Sans
                    )
                }
                state.agnesError.isNotEmpty() -> Text(
                    text = state.agnesError,
                    color = OverlayDanger,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Sans,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
                state.agnesReply.isNotEmpty() -> Text(
                    text = state.agnesReply,
                    color = OverlayOnSurface,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Sans,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
                !state.agnesConfigured -> Text(
                    text = stringResource(R.string.kaimux_overlay_ai_unconfigured),
                    color = OverlayOnSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Sans
                )
                else -> Text(
                    text = stringResource(R.string.kaimux_overlay_ai_empty),
                    color = OverlayOnSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontFamily = Kaimux2026.Sans
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val canPaste = state.agnesCommand.isNotEmpty()
                && state.terminalAvailable
                && !state.agnesLoading
            val pasteShape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .clip(pasteShape)
                    .background(
                        if (canPaste) OverlayPrimary
                        else OverlaySurfaceContainer.copy(alpha = 0.5f)
                    )
                    .border(
                        1.dp,
                        if (canPaste) OverlayPrimary else OverlayOutlineVariant.copy(alpha = 0.5f),
                        pasteShape
                    )
                    .clickable(enabled = canPaste, role = Role.Button) { actions.onAgnesPaste() }
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.kaimux_overlay_paste),
                    color = if (canPaste) OverlayOnPrimary else OverlayOnSurfaceVariant,
                    fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.weight(1f))
            MiniLink(
                label = "Buka",
                description = stringResource(R.string.kaimux_overlay_open_agent)
            ) { actions.onAgnesOpen() }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val inputShape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(inputShape)
                    .background(OverlaySurfaceContainer)
                    .border(1.dp, OverlayOutlineVariant, inputShape)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (state.agnesInput.isEmpty()) {
                    Text(
                        text = "Tanya...",
                        color = OverlayOnSurfaceVariant,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono
                    )
                }
                BasicTextField(
                    value = state.agnesInput,
                    onValueChange = actions::onAgnesInput,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = OverlayOnSurface,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono
                    ),
                    cursorBrush = SolidColor(OverlayPrimary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { actions.onAgnesSend() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val sendDesc = if (state.agnesLoading) {
                stringResource(R.string.kaimux_overlay_stop)
            } else {
                stringResource(R.string.kaimux_overlay_send)
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(OverlayPrimary)
                    .clickable(role = Role.Button) {
                        if (state.agnesLoading) actions.onAgnesCancel() else actions.onAgnesSend()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (state.agnesLoading) R.drawable.ic_kaimux_stop
                        else R.drawable.ic_kaimux_arrow_up
                    ),
                    contentDescription = sendDesc,
                    tint = OverlayOnPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun MusicPanel(state: OverlayUiState, actions: OverlayActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val artShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(artShape)
                    .background(OverlaySurfaceContainer)
                    .border(1.dp, OverlayOutlineVariant, artShape),
                contentAlignment = Alignment.Center
            ) {
                val art = state.musicArtwork
                if (art != null) {
                    Image(
                        bitmap = art.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = ColorFilter.colorMatrix(
                            ColorMatrix().apply { setToSaturation(0f) }
                        ),
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_kaimux_music_note),
                        contentDescription = null,
                        tint = OverlayOnSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                if (state.musicHasTrack) {
                    Text(
                        text = state.musicTitle,
                        color = OverlayOnSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = Kaimux2026.Sans,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = state.musicArtist,
                        color = OverlayOnSurfaceVariant,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Sans,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = stringResource(R.string.kaimux_overlay_no_track),
                        color = OverlayOnSurfaceVariant,
                        fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        val fraction = if (state.musicHasTrack && state.musicDurationMs > 0) {
            (state.musicPositionMs.toFloat() / state.musicDurationMs).coerceIn(0f, 1f)
        } else 0f
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(OverlaySurfaceHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(OverlayPrimary)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 32.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.musicHasTrack) {
                IconAction(
                    iconRes = R.drawable.ic_kaimux_prev,
                    description = "Lagu sebelumnya",
                    size = 20.dp,
                    modifier = Modifier.size(32.dp)
                ) { actions.onMusicPrev() }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(OverlayPrimary)
                        .clickable(role = Role.Button) { actions.onMusicToggle() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(
                            if (state.musicPlaying) R.drawable.ic_kaimux_pause
                            else R.drawable.ic_kaimux_play
                        ),
                        contentDescription = if (state.musicPlaying) "Jeda" else "Putar",
                        tint = OverlayOnPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconAction(
                    iconRes = R.drawable.ic_kaimux_next,
                    description = "Lagu berikutnya",
                    size = 20.dp,
                    modifier = Modifier.size(32.dp)
                ) { actions.onMusicNext() }
            }
            Spacer(Modifier.weight(1f))
            MiniLink(
                label = "Buka",
                description = stringResource(R.string.kaimux_overlay_open_music)
            ) { actions.onMusicOpen() }
        }
    }
}

@Composable
private fun IconAction(
    iconRes: Int,
    description: String,
    size: Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = OverlayOnSurface,
            modifier = Modifier.size(size)
        )
    }
}

package com.termux.app.home

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.termux.R

/**
 * Jetpack Compose implementation of the Kaimux monochrome glass home:
 * editorial header, editable Ruang Kerja launcher, Musik card + Antrean/Saran,
 * folder panel, Menu Lainnya sheet, and floating bottom nav.
 */
object HomePalette {
    val Background = Color(0xFF0E0E0E)
    val Surface = Color(0xFF141313)
    val SurfaceContainerLowest = Color(0xFF0E0E0E)
    val SurfaceContainerLow = Color(0xFF1C1B1B)
    val SurfaceContainer = Color(0xFF201F1F)
    val SurfaceContainerHigh = Color(0xFF2B2A2A)
    val SurfaceContainerHighest = Color(0xFF353434)
    val SurfaceBright = Color(0xFF3A3939)
    val Primary = Color(0xFFFFFFFF)
    val OnPrimary = Color(0xFF141313)
    val Secondary = Color(0xFFC9C6C5)
    val OnSurface = Color(0xFFF4F0EF)
    val OnSurfaceVariant = Color(0xFFC4C7C7)
    val Outline = Color(0xFF8E9192)
    val OutlineVariant = Color(0xFF353434)
}

class HomeUiState {
    var dateText by mutableStateOf("")
    var greetingText by mutableStateOf("Selamat malam Kaii")
    var portraitBitmap by mutableStateOf<Bitmap?>(null)
    var portraitScale by mutableStateOf(1f)
    var portraitOffsetX by mutableStateOf(0f)
    var portraitOffsetY by mutableStateOf(0f)
    var wallpaperBitmap by mutableStateOf<Bitmap?>(null)
    var sessionCount by mutableStateOf(0)
    var activeSessionTitle by mutableStateOf("")
    var activeSessionPid by mutableStateOf("")
    var activeSessionCmd by mutableStateOf("")
    var activeSessionMeta by mutableStateOf("")
    var nextSessionTitle by mutableStateOf("")
    var nextSessionMeta by mutableStateOf("")
    var canCycleSession by mutableStateOf(false)
    var updateAvailableTag by mutableStateOf<String?>(null)
    var isMoreOpen by mutableStateOf(false)

    // Ruang Kerja
    var launcherItems by mutableStateOf<List<HomeLauncher.Item>>(emptyList())
    var editLayout by mutableStateOf(false)
    var openFolderId by mutableStateOf<String?>(null)
    /** Tile whose "Ubah" sheet is open while arranging the layout. */
    var editTileId by mutableStateOf<String?>(null)
    /** Add-app picker target: "home" for the grid, or a folder id. */
    var addPickerFor by mutableStateOf<String?>(null)
    /** Tile being moved into a folder (folder chooser open). */
    var movePickerId by mutableStateOf<String?>(null)

    // Musik
    var musicTrack by mutableStateOf<Track?>(null)
    var musicPlaying by mutableStateOf(false)
    var musicPositionMs by mutableStateOf(0L)
    var musicDurationMs by mutableStateOf(0L)
    var musicUpcoming by mutableStateOf<List<Track>>(emptyList())
    var musicSuggest by mutableStateOf<List<Track>>(emptyList())
}

interface HomeUiCallbacks {
    fun onOpenTerminal()
    fun onCycleSession()
    fun onPickWallpaper()
    fun onOpenPhotoSettings()
    fun onOpenFiles()
    fun onOpenMusic()
    fun onOpenGitHub()
    fun onOpenAi()
    fun onRunPkgUpdate()
    fun onCheckUpdate()
    fun onOpenSftp()
    fun onOpenSsh()
    fun onOpenVault()
    fun onOpenLog()
    fun onOpenSettings()
    fun onLaunchAction(action: String)
    fun onLauncherChanged(items: List<HomeLauncher.Item>)
    fun onMusicToggle()
    fun onMusicPlayTrack(track: Track)
}

object KaimuxHomeCompose {
    @JvmStatic
    fun bind(composeView: ComposeView, state: HomeUiState, callbacks: HomeUiCallbacks) {
        composeView.setContent {
            MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
                KaimuxHomeScreen(state = state, callbacks = callbacks)
            }
        }
    }
}

private fun Modifier.stitchGlassSurface(
    shape: Shape = RoundedCornerShape(24.dp),
    cornerRadius: Dp = 24.dp
): Modifier = this
    .shadow(elevation = 14.dp, shape = shape, ambientColor = Color(0x73000000), spotColor = Color(0x73000000))
    .clip(shape)
    .background(
        brush = Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.11f),
            0.52f to Color.White.copy(alpha = 0.03f),
            1f to Color.White.copy(alpha = 0.08f)
        ),
        shape = shape
    )
    .border(1.dp, Color.White.copy(alpha = 0.20f), shape)
    .drawWithContent {
        drawContent()
        val inset = 1.dp.toPx()
        // Rim radius must match the clip shape so the white line stays even
        // around every corner (16dp tiles, 24dp cards, circles).
        val r = when (shape) {
            CircleShape -> (size.minDimension / 2f - inset).coerceAtLeast(0f)
            else -> (cornerRadius - 1.dp).toPx().coerceAtLeast(0f)
        }
        // Top specular rim (inset 0 1px 1.5px rgba(255,255,255,0.42))
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.42f),
                0.08f to Color.Transparent,
                0.92f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.10f)
            ),
            topLeft = Offset(inset, inset),
            size = size.copy(width = size.width - inset * 2, height = size.height - inset * 2),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = 1.5.dp.toPx())
        )
    }

/** Deeper frosted fill for overlay panels (folder, arrange sheets, more menu) so
 *  bright content behind never bleeds through the glass rim. */
private fun Modifier.frostedPanel(
    shape: RoundedCornerShape = RoundedCornerShape(24.dp)
): Modifier = this
    .background(
        brush = Brush.verticalGradient(
            0f to HomePalette.SurfaceContainerHigh.copy(alpha = 0.86f),
            1f to HomePalette.SurfaceContainerLow.copy(alpha = 0.94f)
        ),
        shape = shape
    )
    .stitchGlassSurface(shape)

private val SectionLabelStyle = TextStyle(
    fontFamily = Kaimux2026.Mono,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.8.sp,
    color = HomePalette.OnSurfaceVariant
)

private val LabelSmStyle = TextStyle(
    fontFamily = Kaimux2026.Mono,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.5.sp,
    color = HomePalette.OnSurfaceVariant
)

private val TitleMdStyle = TextStyle(
    fontFamily = Kaimux2026.Sans,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 22.sp,
    letterSpacing = (-0.1).sp,
    color = HomePalette.OnSurface
)

@Composable
fun KaimuxHomeScreen(state: HomeUiState, callbacks: HomeUiCallbacks) {
    val scrollState = rememberScrollState()
    val folder = state.openFolderId?.let { id ->
        state.launcherItems.firstOrNull { it.id == id }
    }
    val editTile = state.editTileId?.let { id ->
        state.launcherItems.firstOrNull { it.id == id }
    }
    val addTarget = state.addPickerFor
    val addFolder = addTarget?.takeIf { it != "home" }?.let { id ->
        state.launcherItems.firstOrNull { it.id == id }
    }
    val moving = state.movePickerId?.let { id ->
        state.launcherItems.firstOrNull { it.id == id }
    }
    val blurActive = state.isMoreOpen || folder != null || editTile != null ||
        addTarget != null || moving != null
    val dismissTopSheet: () -> Unit = {
        when {
            state.addPickerFor != null -> state.addPickerFor = null
            state.movePickerId != null -> state.movePickerId = null
            state.editTileId != null -> state.editTileId = null
            state.openFolderId != null -> state.openFolderId = null
            state.isMoreOpen -> state.isMoreOpen = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HomePalette.Background)
    ) {
        // Optional user wallpaper behind dark scrim
        state.wallpaperBitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(HomePalette.Background.copy(alpha = 0.72f))
            )
        }

        // Subtle monochrome glass ambient light
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width * 0.5f, 36.dp.toPx()),
                    radius = 180.dp.toPx()
                ),
                center = Offset(size.width * 0.5f, 36.dp.toPx()),
                radius = 180.dp.toPx()
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(HomePalette.Secondary.copy(alpha = 0.05f), Color.Transparent),
                    center = Offset(size.width + 16.dp.toPx(), 340.dp.toPx()),
                    radius = 150.dp.toPx()
                ),
                center = Offset(size.width + 16.dp.toPx(), 340.dp.toPx()),
                radius = 150.dp.toPx()
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .blurFocusBackground(blurActive)
                    .widthIn(max = 448.dp)
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                EditorialHeader(state = state, onPortraitClick = callbacks::onOpenPhotoSettings)
                WorkspaceSection(state = state, callbacks = callbacks)
                MusicSection(state = state, callbacks = callbacks)
            }

            // Scrim: dim the blurred content and swallow taps while a sheet is open
            AnimatedVisibility(
                visible = blurActive,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = dismissTopSheet
                        )
                )
            }

            // Folder panel: open folder apps, rename in edit mode
            AnimatedVisibility(
                visible = folder != null && editTile == null && addTarget == null && moving == null,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, bottom = 96.dp)
                    .widthIn(max = 366.dp)
                    .zIndex(40f)
            ) {
                val open = folder
                if (open != null) {
                    FolderPanel(
                        folder = open,
                        editMode = state.editLayout,
                        onRename = { label ->
                            val next = HomeLauncher.copyAll(state.launcherItems)
                            HomeLauncher.rename(next, open.id, label)
                            callbacks.onLauncherChanged(next)
                        },
                        onLaunch = { action ->
                            state.openFolderId = null
                            callbacks.onLaunchAction(action)
                        },
                        onAddApp = { state.addPickerFor = open.id },
                        onRemoveApp = { index ->
                            val next = HomeLauncher.copyAll(state.launcherItems)
                            HomeLauncher.removeAppFromFolder(next, open.id, index)
                            callbacks.onLauncherChanged(next)
                        },
                        onClose = { state.openFolderId = null }
                    )
                }
            }

            // Glass overflow sheet ("Menu Lainnya") above bottom nav
            AnimatedVisibility(
                visible = state.isMoreOpen && editTile == null && addTarget == null && moving == null,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, bottom = 96.dp)
                    .widthIn(max = 366.dp)
                    .zIndex(40f)
            ) {
                MoreNavSheet(
                    onClose = { state.isMoreOpen = false },
                    callbacks = callbacks
                )
            }

            // Arrange sheets: tile actions, add-app picker, folder chooser
            AnimatedVisibility(
                visible = editTile != null && addTarget == null && moving == null,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
                modifier = sheetModifier()
            ) {
                val item = editTile
                if (item != null) {
                    val index = HomeLauncher.indexOf(state.launcherItems, item.id)
                    TileEditSheet(
                        item = item,
                        canLeft = index > 0,
                        canRight = index >= 0 && index < state.launcherItems.size - 1,
                        hasFolders = state.launcherItems.any { it.isFolder() && it.id != item.id },
                        onMove = { dir ->
                            val next = HomeLauncher.copyAll(state.launcherItems)
                            HomeLauncher.move(next, item.id, dir)
                            callbacks.onLauncherChanged(next)
                        },
                        onMoveToFolder = { state.movePickerId = item.id },
                        onAddApp = { state.addPickerFor = item.id },
                        onDelete = {
                            val next = HomeLauncher.copyAll(state.launcherItems)
                            HomeLauncher.remove(next, item.id)
                            state.editTileId = null
                            callbacks.onLauncherChanged(next)
                        },
                        onClose = { state.editTileId = null }
                    )
                }
            }

            AnimatedVisibility(
                visible = addTarget != null,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
                modifier = sheetModifier()
            ) {
                val target = addFolder
                AddAppSheet(
                    folderName = target?.label,
                    isAdded = { app ->
                        if (target != null) HomeLauncher.folderHas(target, app.action)
                        else HomeLauncher.hasTile(state.launcherItems, app.action)
                    },
                    onPick = { app ->
                        val next = HomeLauncher.copyAll(state.launcherItems)
                        if (target != null) {
                            HomeLauncher.addAppToFolder(next, target.id, app)
                        } else {
                            HomeLauncher.addApp(next, app)
                        }
                        callbacks.onLauncherChanged(next)
                    },
                    onClose = { state.addPickerFor = null }
                )
            }

            AnimatedVisibility(
                visible = moving != null,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
                modifier = sheetModifier()
            ) {
                val item = moving
                if (item != null) {
                    FolderChooserSheet(
                        itemLabel = item.label,
                        folders = state.launcherItems.filter { it.isFolder() },
                        onPick = { folderId ->
                            val next = HomeLauncher.copyAll(state.launcherItems)
                            HomeLauncher.moveToFolder(next, item.id, folderId)
                            state.movePickerId = null
                            state.editTileId = null
                            callbacks.onLauncherChanged(next)
                        },
                        onClose = { state.movePickerId = null }
                    )
                }
            }

            // Floating glass bottom nav (Terminal, Home, Lainnya)
            FloatingGlassBottomNav(
                isMoreOpen = state.isMoreOpen,
                onTerminal = {
                    state.isMoreOpen = false
                    state.openFolderId = null
                    state.editTileId = null
                    state.addPickerFor = null
                    state.movePickerId = null
                    callbacks.onOpenTerminal()
                },
                onHome = {
                    state.isMoreOpen = false
                    state.openFolderId = null
                    state.editTileId = null
                    state.addPickerFor = null
                    state.movePickerId = null
                },
                onToggleMore = {
                    state.openFolderId = null
                    state.editTileId = null
                    state.addPickerFor = null
                    state.movePickerId = null
                    state.isMoreOpen = !state.isMoreOpen
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
                    .zIndex(50f)
            )
        }
    }
}

@Composable
private fun EditorialHeader(state: HomeUiState, onPortraitClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = state.dateText,
            style = TextStyle(
                fontFamily = Kaimux2026.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.8.sp,
                color = HomePalette.OnSurfaceVariant
            )
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = state.greetingText,
                    style = TextStyle(
                        fontFamily = Kaimux2026.Sans,
                        fontWeight = FontWeight.Bold,
                        fontSize = 32.sp,
                        lineHeight = 36.sp,
                        letterSpacing = (-0.75).sp,
                        color = HomePalette.OnSurface
                    )
                )
                Text(
                    text = stringResource(R.string.kaimux_home_shell_ready),
                    style = TextStyle(
                        fontFamily = Kaimux2026.Sans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = HomePalette.OnSurfaceVariant
                    )
                )
            }

            // B&W Portrait with contrast(1.25) + radial fade into #0E0E0E
            Box(
                modifier = Modifier
                    .size(width = 112.dp, height = 128.dp)
                    .clickable(onClick = onPortraitClick)
            ) {
                val bmp = state.portraitBitmap
                if (bmp != null) {
                    val bwContrastMatrix = remember {
                        val sat = ColorMatrix().apply { setToSaturation(0f) }
                        val contrast = 1.25f
                        val translate = (-0.5f * contrast + 0.5f) * 255f
                        val con = ColorMatrix(
                            floatArrayOf(
                                contrast, 0f, 0f, 0f, translate,
                                0f, contrast, 0f, 0f, translate,
                                0f, 0f, contrast, 0f, translate,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                        sat.timesAssign(con)
                        sat
                    }
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.kaimux_home_portrait_cd),
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        colorFilter = ColorFilter.colorMatrix(bwContrastMatrix),
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(x = state.portraitOffsetX.dp, y = state.portraitOffsetY.dp)
                            .graphicsLayer(
                                scaleX = state.portraitScale,
                                scaleY = state.portraitScale,
                                compositingStrategy = CompositingStrategy.Offscreen
                            )
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.radialGradient(
                                        0f to Color.Black,
                                        0.48f to Color.Black,
                                        0.72f to Color.Black.copy(alpha = 0.45f),
                                        0.9f to Color.Transparent,
                                        1f to Color.Transparent,
                                        center = Offset(size.width * 0.5f, size.height * 0.42f),
                                        radius = size.minDimension * 0.64f
                                    ),
                                    blendMode = BlendMode.DstIn
                                )
                            }
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .align(Alignment.Center)
                            .offset(x = state.portraitOffsetX.dp, y = state.portraitOffsetY.dp)
                            .graphicsLayer(
                                scaleX = state.portraitScale,
                                scaleY = state.portraitScale,
                                compositingStrategy = CompositingStrategy.Offscreen
                            )
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.radialGradient(
                                        0f to Color.Black,
                                        0.48f to Color.Black,
                                        0.72f to Color.Black.copy(alpha = 0.45f),
                                        0.9f to Color.Transparent,
                                        1f to Color.Transparent,
                                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                                        radius = size.minDimension * 0.64f
                                    ),
                                    blendMode = BlendMode.DstIn
                                )
                            }
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    0f to Color.White.copy(alpha = 0.11f),
                                    0.52f to Color.White.copy(alpha = 0.03f),
                                    1f to Color.White.copy(alpha = 0.08f)
                                )
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_kaimux_plus),
                            contentDescription = "Tambah foto Home",
                            tint = Color(0xFFC4C7C7),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceSection(state: HomeUiState, callbacks: HomeUiCallbacks) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "RUANG KERJA", style = SectionLabelStyle)
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.editLayout) {
                    PillActionButton(
                        iconRes = R.drawable.ic_kaimux_new_folder,
                        label = "Folder",
                        active = false,
                        onClick = {
                            val next = HomeLauncher.copyAll(state.launcherItems)
                            HomeLauncher.addFolder(next)
                            callbacks.onLauncherChanged(next)
                        }
                    )
                }
                PillActionButton(
                    iconRes = if (state.editLayout) R.drawable.ic_kaimux_check else R.drawable.ic_kaimux_tune,
                    label = if (state.editLayout) "Selesai" else "Atur",
                    active = state.editLayout,
                    onClick = { state.editLayout = !state.editLayout }
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val cells: List<HomeLauncher.Item?> = if (state.editLayout)
                state.launcherItems + listOf<HomeLauncher.Item?>(null)
            else
                state.launcherItems
            cells.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { item ->
                        if (item == null) {
                            AddTileCell(modifier = Modifier.weight(1f)) {
                                state.addPickerFor = "home"
                            }
                        } else {
                            LauncherCell(
                                item = item,
                                editMode = state.editLayout,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (state.editLayout) {
                                        state.openFolderId = null
                                        state.editTileId = item.id
                                    } else if (item.isFolder()) {
                                        state.isMoreOpen = false
                                        state.openFolderId = item.id
                                    } else {
                                        callbacks.onLaunchAction(item.action)
                                    }
                                },
                                onRemove = {
                                    val next = HomeLauncher.copyAll(state.launcherItems)
                                    HomeLauncher.remove(next, item.id)
                                    if (state.openFolderId == item.id) state.openFolderId = null
                                    if (state.editTileId == item.id) state.editTileId = null
                                    callbacks.onLauncherChanged(next)
                                }
                            )
                        }
                    }
                    repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Dashed "+" tile shown at the end of the grid while arranging the layout. */
@Composable
private fun AddTileCell(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier.padding(top = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HomePalette.SurfaceContainer.copy(alpha = 0.35f))
                .border(1.dp, HomePalette.OutlineVariant, RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_add_circle),
                contentDescription = null,
                tint = HomePalette.OnSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = "Tambah",
            style = LabelSmStyle.copy(color = HomePalette.OnSurfaceVariant),
            maxLines = 1
        )
    }
}

@Composable
private fun PillActionButton(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) HomePalette.Primary else HomePalette.SurfaceContainer)
            .border(
                1.dp,
                if (active) HomePalette.Primary else HomePalette.OutlineVariant,
                RoundedCornerShape(999.dp)
            )
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (active) HomePalette.OnPrimary else HomePalette.OnSurface,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = LabelSmStyle.copy(color = if (active) HomePalette.OnPrimary else HomePalette.OnSurface),
            maxLines = 1
        )
    }
}

@Composable
private fun LauncherCell(
    item: HomeLauncher.Item,
    editMode: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.95f else 1f,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "launcherTileScale"
            )
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .stitchGlassSurface(RoundedCornerShape(16.dp), cornerRadius = 16.dp)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (item.isFolder()) {
                    val apps = item.apps ?: emptyList()
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        for (row in 0 until 2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (col in 0 until 2) {
                                    val idx = row * 2 + col
                                    if (idx < apps.size) {
                                        Box(
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(HomePalette.SurfaceContainerHigh.copy(alpha = 0.9f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(launcherIconRes(apps[idx].icon)),
                                                contentDescription = null,
                                                tint = HomePalette.Primary,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    } else {
                                        Spacer(Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Icon(
                        painter = painterResource(launcherIconRes(item.icon)),
                        contentDescription = null,
                        tint = HomePalette.Primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Text(
                text = item.label,
                style = LabelSmStyle.copy(color = HomePalette.OnSurfaceVariant),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 72.dp)
            )
        }

        if (editMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-6).dp)
                    .size(28.dp)
                    .clickable(role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(HomePalette.Primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_kaimux_remove),
                        contentDescription = "Hapus ${item.label}",
                        tint = HomePalette.OnPrimary,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

private fun launcherIconRes(key: String?): Int = when (key) {
    "terminal" -> R.drawable.ic_kaimux_terminal
    "dns" -> R.drawable.ic_kaimux_dns
    "deployed_code" -> R.drawable.ic_kaimux_deployed_code
    "article" -> R.drawable.ic_kaimux_article
    "key" -> R.drawable.ic_kaimux_key
    "folder" -> R.drawable.ic_kaimux_folder
    "cloud_sync" -> R.drawable.ic_kaimux_sync
    "github" -> R.drawable.ic_kaimux_github
    "smart_toy" -> R.drawable.ic_kaimux_smart_toy
    "music_note" -> R.drawable.ic_kaimux_music_note
    "tune" -> R.drawable.ic_kaimux_tune
    else -> R.drawable.ic_kaimux_apps
}

@Composable
private fun FolderPanel(
    folder: HomeLauncher.Item,
    editMode: Boolean,
    onRename: (String) -> Unit,
    onLaunch: (String) -> Unit,
    onAddApp: () -> Unit,
    onRemoveApp: (Int) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .frostedPanel()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (editMode) {
                BasicTextField(
                    value = folder.label,
                    onValueChange = onRename,
                    singleLine = true,
                    textStyle = TitleMdStyle,
                    cursorBrush = SolidColor(HomePalette.Primary),
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = folder.label,
                    style = TitleMdStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            CloseCircleButton(
                contentDescription = "Tutup folder",
                onClick = onClose
            )
        }

        val apps = folder.apps ?: emptyList()
        val slots = (0 until apps.size + if (editMode) 1 else 0).toList()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            slots.chunked(3).forEach { rowSlots ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowSlots.forEach { index ->
                        if (index < apps.size) {
                            val app = apps[index]
                            FolderTile(
                                iconRes = launcherIconRes(app.icon),
                                label = app.label,
                                editMode = editMode,
                                modifier = Modifier.weight(1f),
                                onRemove = { onRemoveApp(index) }
                            ) {
                                if (!editMode) onLaunch(app.action)
                            }
                        } else {
                            AddFolderTile(modifier = Modifier.weight(1f), onClick = onAddApp)
                        }
                    }
                    repeat(3 - rowSlots.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Dashed "+ Tambah" tile inside the folder panel while arranging. */
@Composable
private fun AddFolderTile(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(HomePalette.SurfaceContainer.copy(alpha = 0.35f))
            .border(1.dp, HomePalette.OutlineVariant, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_kaimux_add_circle),
            contentDescription = null,
            tint = HomePalette.OnSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = "Tambah",
            maxLines = 1,
            style = LabelSmStyle.copy(color = HomePalette.OnSurfaceVariant)
        )
    }
}

@Composable
private fun FolderTile(
    iconRes: Int,
    label: String,
    editMode: Boolean,
    modifier: Modifier = Modifier,
    onRemove: () -> Unit,
    onClick: () -> Unit
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(HomePalette.SurfaceContainer.copy(alpha = 0.75f))
                .border(1.dp, HomePalette.OutlineVariant, RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 64.dp)
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = HomePalette.Primary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LabelSmStyle.copy(color = HomePalette.OnSurface)
            )
        }
        if (editMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-6).dp)
                    .size(28.dp)
                    .clickable(role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(HomePalette.Primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_kaimux_remove),
                        contentDescription = "Hapus $label dari folder",
                        tint = HomePalette.OnPrimary,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CloseCircleButton(contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(HomePalette.SurfaceContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_close),
                contentDescription = contentDescription,
                tint = HomePalette.OnSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** Bottom sheet placement shared by the arrange sheets (above the nav bar). */
private fun BoxScope.sheetModifier(): Modifier = Modifier
    .align(Alignment.BottomCenter)
    .padding(start = 12.dp, end = 12.dp, bottom = 96.dp)
    .widthIn(max = 366.dp)
    .zIndex(40f)

/** Glass container for the arrange sheets: title, close button, scrollable body. */
@Composable
private fun LauncherSheet(
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .frostedPanel()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = TitleMdStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = LabelSmStyle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            CloseCircleButton(contentDescription = "Tutup", onClick = onClose)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            content()
        }
    }
}

/** Labelled action row (icon + title + optional hint), 48dp tall target. */
@Composable
private fun SheetActionRow(
    iconRes: Int,
    label: String,
    hint: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (enabled) HomePalette.Primary else HomePalette.Outline,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = LabelSmStyle.copy(color = if (enabled) HomePalette.OnSurface else HomePalette.Outline),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (hint != null) {
                Text(
                    text = hint,
                    style = LabelSmStyle.copy(color = HomePalette.Outline, fontSize = 11.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Arrange actions for one launcher cell. */
@Composable
private fun TileEditSheet(
    item: HomeLauncher.Item,
    canLeft: Boolean,
    canRight: Boolean,
    hasFolders: Boolean,
    onMove: (Int) -> Unit,
    onMoveToFolder: () -> Unit,
    onAddApp: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    LauncherSheet(
        title = item.label,
        subtitle = if (item.isFolder()) "Folder" else "Aplikasi",
        onClose = onClose
    ) {
        SheetActionRow(
            iconRes = R.drawable.ic_kaimux_arrow_back,
            label = "Geser ke kiri",
            enabled = canLeft,
            onClick = { onMove(-1) }
        )
        SheetActionRow(
            iconRes = R.drawable.ic_kaimux_arrow_forward,
            label = "Geser ke kanan",
            enabled = canRight,
            onClick = { onMove(1) }
        )
        if (item.isFolder()) {
            SheetActionRow(
                iconRes = R.drawable.ic_kaimux_add_circle,
                label = "Tambah aplikasi",
                hint = "Isi folder ini dengan app lain",
                onClick = onAddApp
            )
        } else if (hasFolders) {
            SheetActionRow(
                iconRes = R.drawable.ic_kaimux_folder,
                label = "Pindah ke folder",
                hint = "Masukkan tile ini ke folder",
                onClick = onMoveToFolder
            )
        }
        SheetActionRow(
            iconRes = R.drawable.ic_kaimux_delete,
            label = "Hapus tile",
            hint = "Tidak menghapus aplikasinya",
            onClick = onDelete
        )
    }
}

/** App catalog picker: fills the grid or one folder. */
@Composable
private fun AddAppSheet(
    folderName: String?,
    isAdded: (HomeLauncher.App) -> Boolean,
    onPick: (HomeLauncher.App) -> Unit,
    onClose: () -> Unit
) {
    val catalog = remember { HomeLauncher.catalog() }
    LauncherSheet(
        title = if (folderName == null) "Tambah aplikasi" else "Tambah ke $folderName",
        subtitle = "Tap untuk menaruh di ${if (folderName == null) "Ruang Kerja" else "folder ini"}",
        onClose = onClose
    ) {
        catalog.forEach { app ->
            val added = isAdded(app)
            SheetActionRow(
                iconRes = launcherIconRes(app.icon),
                label = app.label,
                hint = if (added) "Sudah ada" else null,
                enabled = !added,
                onClick = { onPick(app) }
            )
        }
    }
}

/** Folder target chooser when moving one app tile into a folder. */
@Composable
private fun FolderChooserSheet(
    itemLabel: String,
    folders: List<HomeLauncher.Item>,
    onPick: (String) -> Unit,
    onClose: () -> Unit
) {
    LauncherSheet(
        title = "Pindah \"$itemLabel\"",
        subtitle = "Pilih folder tujuan",
        onClose = onClose
    ) {
        if (folders.isEmpty()) {
            SheetActionRow(
                iconRes = R.drawable.ic_kaimux_new_folder,
                label = "Belum ada folder",
                hint = "Buat folder lewat tombol Folder",
                enabled = false,
                onClick = {}
            )
        }
        folders.forEach { folder ->
            val count = folder.apps?.size ?: 0
            SheetActionRow(
                iconRes = R.drawable.ic_kaimux_folder,
                label = folder.label,
                hint = "$count aplikasi",
                onClick = { onPick(folder.id) }
            )
        }
    }
}

@Composable
private fun MusicSection(state: HomeUiState, callbacks: HomeUiCallbacks) {
    var tab by remember { mutableStateOf("queue") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "MUSIK", style = SectionLabelStyle)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button, onClick = callbacks::onOpenMusic)
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = "Buka Musik", style = LabelSmStyle)
                Icon(
                    painter = painterResource(R.drawable.ic_kaimux_arrow_forward),
                    contentDescription = null,
                    tint = HomePalette.OnSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        val track = state.musicTrack
        if (track == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .stitchGlassSurface(RoundedCornerShape(24.dp))
                    .padding(16.dp)
            ) {
                Text(
                    text = "Belum ada lagu diputar. Buka Musik untuk mulai.",
                    style = TextStyle(
                        fontFamily = Kaimux2026.Sans,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = HomePalette.OnSurfaceVariant
                    )
                )
            }
        } else {
            NowPlayedCard(state = state, track = track, callbacks = callbacks)
        }

        // Antrean / Saran segmented control + caption
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(HomePalette.SurfaceContainer)
                    .border(1.dp, HomePalette.OutlineVariant, RoundedCornerShape(999.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                MusicTabButton("Antrean", active = tab == "queue") { tab = "queue" }
                MusicTabButton("Saran", active = tab == "suggest") { tab = "suggest" }
            }
            Text(
                text = if (tab == "queue") "Antrean Berikutnya" else "Sesuai Mood",
                style = LabelSmStyle
            )
        }

        val list = if (tab == "queue") state.musicUpcoming else state.musicSuggest
        if (list.isEmpty()) {
            Text(
                text = if (tab == "queue") {
                    "Belum ada antrean berikutnya."
                } else {
                    "Belum ada saran. Sukai atau putar beberapa lagu dulu."
                },
                style = TextStyle(
                    fontFamily = Kaimux2026.Sans,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = HomePalette.OnSurfaceVariant
                )
            )
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                list.forEachIndexed { index, item ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(HomePalette.OutlineVariant.copy(alpha = 0.4f))
                        )
                    }
                    MusicRow(track = item) { callbacks.onMusicPlayTrack(item) }
                }
            }
        }
    }
}

@Composable
private fun NowPlayedCard(
    state: HomeUiState,
    track: Track,
    callbacks: HomeUiCallbacks
) {
    val durationMs = if (state.musicDurationMs > 0) state.musicDurationMs else track.durationMs
    val fraction = if (durationMs > 0) {
        (state.musicPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val artistLine = buildString {
        val artist = track.displayArtist()
        if (artist.isNotEmpty()) append(artist)
        if (durationMs > 0) {
            if (isNotEmpty()) append(" \u2022 ")
            append(MusicLibrary.formatDuration(durationMs))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .stitchGlassSurface(RoundedCornerShape(24.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HomeCover(
                track = track,
                size = 48.dp,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.clickable(role = Role.Button, onClick = callbacks::onOpenMusic)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.musicPlaying) "SEDANG DIPUTAR" else "HABIS DIPUTAR",
                    style = LabelSmStyle.copy(letterSpacing = 0.8.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.displayTitle(),
                    style = TitleMdStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(role = Role.Button, onClick = callbacks::onOpenMusic)
                )
                Text(
                    text = artistLine,
                    style = LabelSmStyle.copy(
                        fontFamily = Kaimux2026.Sans,
                        fontWeight = FontWeight.Normal
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(HomePalette.Primary)
                    .clickable(role = Role.Button, onClick = callbacks::onMusicToggle),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (state.musicPlaying) R.drawable.ic_kaimux_pause else R.drawable.ic_kaimux_play_arrow
                    ),
                    contentDescription = if (state.musicPlaying) "Jeda" else "Putar",
                    tint = HomePalette.OnPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(HomePalette.SurfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .clip(RoundedCornerShape(999.dp))
                    .background(HomePalette.Primary)
            )
        }
    }
}

@Composable
private fun MusicTabButton(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) HomePalette.Primary else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = LabelSmStyle.copy(
                color = if (active) HomePalette.OnPrimary else HomePalette.OnSurfaceVariant
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun MusicRow(track: Track, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HomeCover(track = track, size = 40.dp, shape = RoundedCornerShape(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.displayTitle(),
                style = TextStyle(
                    fontFamily = Kaimux2026.Sans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.3.sp,
                    color = HomePalette.OnSurface
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.displayArtist(),
                style = LabelSmStyle.copy(
                    fontFamily = Kaimux2026.Sans,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (track.durationMs > 0) {
            Text(
                text = MusicLibrary.formatDuration(track.durationMs),
                style = LabelSmStyle.copy(fontFamily = Kaimux2026.Mono),
                maxLines = 1
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_kaimux_play_arrow),
            contentDescription = null,
            tint = HomePalette.OnSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun HomeCover(
    track: Track,
    size: Dp,
    shape: Shape,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var bitmap by remember(track.stableKey()) {
        mutableStateOf(ArtworkLoader.getCached(track))
    }
    LaunchedEffect(track.stableKey()) {
        if (bitmap == null) {
            ArtworkLoader.load(context, track) { loaded ->
                if (loaded != null) bitmap = loaded
            }
        }
    }
    val grayscale = remember { ColorMatrix().apply { setToSaturation(0f) } }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(listOf(HomePalette.SurfaceContainerHigh, Color(0xFF121214))))
            .border(1.dp, HomePalette.OutlineVariant, shape),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(grayscale),
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_art_note),
                contentDescription = null,
                tint = HomePalette.OnSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun MoreNavSheet(
    onClose: () -> Unit,
    callbacks: HomeUiCallbacks
) {
    val context = LocalContext.current
    val tiles = listOf(
        Triple(R.drawable.ic_kaimux_folder, stringResource(R.string.kaimux_files_title)) { callbacks.onOpenFiles() },
        Triple(R.drawable.ic_kaimux_music_note, stringResource(R.string.kaimux_tile_music_title)) { callbacks.onOpenMusic() },
        Triple(R.drawable.ic_kaimux_github, stringResource(R.string.kaimux_github_title)) { callbacks.onOpenGitHub() },
        Triple(R.drawable.ic_kaimux_smart_toy, AgentSettings.agentName(context)) { callbacks.onOpenAi() },
        Triple(R.drawable.ic_kaimux_dns, "SSH") { callbacks.onOpenSsh() },
        Triple(R.drawable.ic_kaimux_extension, "Paket") { callbacks.onRunPkgUpdate() },
        Triple(R.drawable.ic_kaimux_article, "Log") { callbacks.onOpenLog() },
        Triple(R.drawable.ic_kaimux_tune, "Setelan") { callbacks.onOpenSettings() }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .frostedPanel()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.kaimux_more_menu),
                style = SectionLabelStyle
            )
            CloseCircleButton(
                contentDescription = stringResource(R.string.kaimux_more_close),
                onClick = onClose
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(4).forEach { rowTiles ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowTiles.forEach { (iconRes, label, action) ->
                        MoreGridTile(
                            iconRes = iconRes,
                            label = label,
                            modifier = Modifier.weight(1f)
                        ) {
                            onClose()
                            action()
                        }
                    }
                    repeat(4 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MoreGridTile(
    iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(HomePalette.SurfaceContainer.copy(alpha = 0.75f))
            .border(1.dp, HomePalette.OutlineVariant, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = HomePalette.Primary,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = LabelSmStyle.copy(color = HomePalette.OnSurface)
        )
    }
}

@Composable
private fun FloatingGlassBottomNav(
    isMoreOpen: Boolean,
    onTerminal: () -> Unit,
    onHome: () -> Unit,
    onToggleMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .width(240.dp)
            .stitchGlassSurface(CircleShape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onTerminal),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_terminal),
                contentDescription = stringResource(R.string.kaimux_quick_terminal),
                tint = HomePalette.OnSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(CircleShape)
                .background(HomePalette.Primary)
                .clickable(role = Role.Button, onClick = onHome),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_home),
                contentDescription = stringResource(R.string.kaimux_nav_home),
                tint = HomePalette.OnPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(CircleShape)
                .background(if (isMoreOpen) HomePalette.SurfaceBright else Color.Transparent)
                .clickable(role = Role.Button, onClick = onToggleMore),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_kaimux_apps),
                contentDescription = stringResource(R.string.kaimux_more_menu),
                tint = if (isMoreOpen) HomePalette.Primary else HomePalette.OnSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

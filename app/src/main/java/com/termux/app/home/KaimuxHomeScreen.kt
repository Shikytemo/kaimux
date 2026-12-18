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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.termux.R

/**
 * Exact Jetpack Compose implementation of the Stitch Monochrome Glass Home HTML.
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

private fun Modifier.stitchGlassSurface(shape: Shape = RoundedCornerShape(24.dp)): Modifier = this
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
        val r = when (shape) {
            CircleShape -> size.minDimension / 2f
            else -> 24.dp.toPx()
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

@Composable
fun KaimuxHomeScreen(state: HomeUiState, callbacks: HomeUiCallbacks) {
    val scrollState = rememberScrollState()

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

        // Subtle monochrome glass ambient light (exact HTML glows)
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

        // Main content column (max-w-md centered, px-20.dp pt-20.dp pb-112.dp, gap-24.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier.blurFocusBackground(state.isMoreOpen)
                    .widthIn(max = 448.dp)
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // 1. Editorial Header: Mono Date + Greeting + Faded B&W Portrait
                EditorialHeader(state = state, onPortraitClick = callbacks::onOpenPhotoSettings)

                // 2. Circular Glass Orb Button: Buka Terminal
                TerminalOrbLauncher(
                    sessionCount = state.sessionCount,
                    onClick = callbacks::onOpenTerminal
                )

                // 3. Stacked Session Sheets
                StackedSessionSheets(
                    state = state,
                    onCycle = callbacks::onCycleSession,
                    onOpenTerminal = callbacks::onOpenTerminal
                )
            }

            // 4. Glass Overflow Sheet ("Menu Lainnya") above bottom nav
            AnimatedVisibility(
                visible = state.isMoreOpen,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, bottom = 96.dp)
                    .widthIn(max = 366.dp)
                    .zIndex(40f)
            ) {
                MoreNavSheet(
                    updateTag = state.updateAvailableTag,
                    onClose = { state.isMoreOpen = false },
                    callbacks = callbacks
                )
            }

            // 5. Floating Glass Bottom Nav (3 icon-only items: Terminal, Home, Lainnya)
            FloatingGlassBottomNav(
                isMoreOpen = state.isMoreOpen,
                onTerminal = {
                    state.isMoreOpen = false
                    callbacks.onOpenTerminal()
                },
                onHome = { state.isMoreOpen = false },
                onToggleMore = { state.isMoreOpen = !state.isMoreOpen },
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

            // B&W Portrait with contrast(1.25) + 4-edge & radial fade into #0E0E0E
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
                                // Circular blurred alpha mask: face solid, edges melt into bg, no box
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
                            .background(Brush.linearGradient(
                                0f to Color.White.copy(alpha = 0.11f),
                                0.52f to Color.White.copy(alpha = 0.03f),
                                1f to Color.White.copy(alpha = 0.08f)))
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
private fun TerminalOrbLauncher(sessionCount: Int, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "orbScale"
    )

    val countLabel = if (sessionCount == 0) {
        stringResource(R.string.kaimux_sessions_none_count)
    } else {
        "$sessionCount sesi aktif"
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        // Outer halo ring (scale 1.10 -> ~194dp)
        Box(
            modifier = Modifier
                .size(194.dp)
                .clip(CircleShape)
                .background(HomePalette.SurfaceContainer.copy(alpha = 0.30f))
                .border(1.dp, HomePalette.Primary.copy(alpha = 0.10f), CircleShape)
        )

        // Inner circular glass orb (176dp / w-44 h-44)
        Box(
            modifier = Modifier
                .size(176.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(18.dp, CircleShape, ambientColor = Color(0x8C000000), spotColor = Color(0x8C000000))
                .clip(CircleShape)
                .background(
                    brush = Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.20f),
                        0.48f to Color.White.copy(alpha = 0.06f),
                        1f to Color.White.copy(alpha = 0.12f)
                    ),
                    shape = CircleShape
                )
                .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape)
                .drawWithContent {
                    drawContent()
                    drawCircle(
                        brush = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.52f),
                            0.18f to Color.Transparent,
                            0.82f to Color.Transparent,
                            1f to Color.White.copy(alpha = 0.12f)
                        ),
                        radius = size.minDimension / 2f - 1.5.dp.toPx(),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_kaimux_terminal),
                    contentDescription = null,
                    tint = HomePalette.Primary,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = stringResource(R.string.kaimux_open_terminal),
                    style = TextStyle(
                        fontFamily = Kaimux2026.Sans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        letterSpacing = (-0.1).sp,
                        color = HomePalette.Primary
                    )
                )
                Text(
                    text = countLabel,
                    style = TextStyle(
                        fontFamily = Kaimux2026.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        letterSpacing = 0.3.sp,
                        color = HomePalette.OnSurfaceVariant
                    )
                )
            }
        }
    }
}

@Composable
private fun StackedSessionSheets(
    state: HomeUiState,
    onCycle: () -> Unit,
    onOpenTerminal: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.kaimux_sessions_active_label),
                style = TextStyle(
                    fontFamily = Kaimux2026.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.3.sp,
                    color = HomePalette.OnSurfaceVariant
                )
            )
            if (state.canCycleSession) {
                Text(
                    text = stringResource(R.string.kaimux_sessions_cycle),
                    style = TextStyle(
                        fontFamily = Kaimux2026.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        letterSpacing = 0.5.sp,
                        color = HomePalette.OnSurfaceVariant
                    ),
                    modifier = Modifier
                        .clickable(onClick = onCycle)
                        .padding(vertical = 4.dp, horizontal = 4.dp)
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            val sheetTopShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

            // Back Sheet 2 (deepest)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .height(20.dp)
                    .clip(sheetTopShape)
                    .background(HomePalette.SurfaceContainerLow.copy(alpha = 0.60f))
                    .border(1.dp, HomePalette.OutlineVariant.copy(alpha = 0.60f), sheetTopShape)
            )

            // Back Sheet 1 (middle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = (-8).dp)
                    .padding(horizontal = 12.dp)
                    .height(36.dp)
                    .clip(sheetTopShape)
                    .background(HomePalette.SurfaceContainer.copy(alpha = 0.75f))
                    .border(1.dp, HomePalette.OutlineVariant.copy(alpha = 0.80f), sheetTopShape)
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = state.nextSessionTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = Kaimux2026.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        color = HomePalette.Outline
                    ),
                    modifier = Modifier.weight(1f)
                )
                if (state.nextSessionMeta.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.nextSessionMeta,
                        style = TextStyle(
                            fontFamily = Kaimux2026.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            color = HomePalette.Outline
                        )
                    )
                }
            }

            // Front Active Session Sheet
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = (-16).dp)
                    .zIndex(1f)
                    .stitchGlassSurface(RoundedCornerShape(24.dp))
                    .clickable(onClick = onOpenTerminal)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(HomePalette.Primary)
                        )
                        Text(
                            text = state.activeSessionTitle.ifEmpty {
                                stringResource(R.string.kaimux_sessions_none_title)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = Kaimux2026.Sans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                                letterSpacing = (-0.1).sp,
                                color = HomePalette.OnSurface
                            )
                        )
                    }
                    if (state.activeSessionPid.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = state.activeSessionPid,
                            style = TextStyle(
                                fontFamily = Kaimux2026.Mono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                color = HomePalette.OnSurfaceVariant
                            )
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(HomePalette.SurfaceContainerLowest.copy(alpha = 0.80f))
                        .border(1.dp, HomePalette.OutlineVariant, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = state.activeSessionCmd.ifEmpty {
                            stringResource(R.string.kaimux_sessions_cmd_empty)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            fontFamily = Kaimux2026.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = HomePalette.OnSurfaceVariant
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.activeSessionMeta.ifEmpty {
                            stringResource(R.string.kaimux_sessions_none_footer)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            fontFamily = Kaimux2026.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            color = HomePalette.Outline
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.kaimux_sessions_enter),
                        style = TextStyle(
                            fontFamily = Kaimux2026.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = HomePalette.Primary
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreNavSheet(
    updateTag: String?,
    onClose: () -> Unit,
    callbacks: HomeUiCallbacks
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
            .stitchGlassSurface(RoundedCornerShape(24.dp))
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
                style = TextStyle(
                    fontFamily = Kaimux2026.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.3.sp,
                    color = HomePalette.OnSurfaceVariant
                )
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(HomePalette.SurfaceContainer)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_kaimux_close),
                    contentDescription = stringResource(R.string.kaimux_more_close),
                    tint = HomePalette.OnSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        // 3+2 grid: Wallpaper/Paket/Unduh removed from sheet (features stay in Settings/terminal)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MoreGridTile(R.drawable.ic_kaimux_folder, stringResource(R.string.kaimux_files_title), Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenFiles()
                }
                MoreGridTile(R.drawable.ic_kaimux_music_note, stringResource(R.string.kaimux_tile_music_title), Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenMusic()
                }
                MoreGridTile(R.drawable.ic_kaimux_github, stringResource(R.string.kaimux_github_title), Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenGitHub()
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MoreGridTile(R.drawable.ic_kaimux_smart_toy, AgentSettings.agentName(androidx.compose.ui.platform.LocalContext.current), Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenAi()
                }
                MoreGridTile(R.drawable.ic_kaimux_dns, "SFTP", Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenSftp()
                }
                MoreGridTile(R.drawable.ic_kaimux_terminal, "SSH", Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenSsh()
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MoreGridTile(R.drawable.ic_kaimux_key, "Brankas", Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenVault()
                }
                MoreGridTile(R.drawable.ic_kaimux_article, "Log", Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenLog()
                }
                MoreGridTile(R.drawable.ic_settings, "Setelan", Modifier.weight(1f)) {
                    onClose(); callbacks.onOpenSettings()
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
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = HomePalette.Primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFamily = Kaimux2026.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = HomePalette.OnSurface
            )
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
                .clickable(onClick = onTerminal),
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
                .clickable(onClick = onHome),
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
                .clickable(onClick = onToggleMore),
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

package com.termux.app.home

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R

/**
 * Kaimux 2026 Design System:
 * - Bundled Plus Jakarta Sans & JetBrains Mono typography
 * - Obsidian + Emerald Phosphor 60/30/10 color tokens
 * - Layered specular glass surfaces + ambient mesh glow
 * - Spring micro-interactions
 */
object Kaimux2026 {

    val Sans = FontFamily(
        Font(R.font.jakarta_regular, FontWeight.Normal),
        Font(R.font.jakarta_medium, FontWeight.Medium),
        Font(R.font.jakarta_semibold, FontWeight.SemiBold),
        Font(R.font.jakarta_bold, FontWeight.Bold)
    )

    val Mono = FontFamily(
        Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
        Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold)
    )

    // 60% Obsidian base, 30% Layered glass surfaces, 10% Emerald phosphor accent
    val Bg = Color(0xFF080B09)
    val Surface = Color(0xFF121714)
    val SurfaceHigh = Color(0xFF1A221D)
    val SurfaceGlassTop = Color(0x28FFFFFF)
    val SurfaceGlassBottom = Color(0x0CFFFFFF)
    val SpecularBorder = Color(0x2EFFFFFF)
    val Hairline = Color(0x1CFFFFFF)
    val Accent = Color(0xFF96D5AF)
    val AccentDeep = Color(0xFF2E6B4F)
    val AccentGlow = Color(0x4096D5AF)
    val TextMain = Color(0xFFF3F6F3)
    val TextDim = Color(0xFF9CA8A0)
    val Danger = Color(0xFFFCA5A5)
    val DangerBg = Color(0x2AEF4444)

    val ColorScheme = darkColorScheme(
        primary = Accent,
        onPrimary = Color(0xFF042114),
        primaryContainer = AccentDeep,
        onPrimaryContainer = Color(0xFFB2F2CE),
        secondary = Color(0xFFB5CCBA),
        background = Bg,
        onBackground = TextMain,
        surface = Surface,
        onSurface = TextMain,
        surfaceVariant = SurfaceHigh,
        onSurfaceVariant = TextDim,
        outline = Hairline
    )

    val Typography = Typography(
        headlineMedium = TextStyle(
            fontFamily = Sans, fontWeight = FontWeight.Bold,
            fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.5).sp
        ),
        titleLarge = TextStyle(
            fontFamily = Sans, fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.3).sp
        ),
        titleMedium = TextStyle(
            fontFamily = Sans, fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp, lineHeight = 22.sp
        ),
        bodyLarge = TextStyle(
            fontFamily = Sans, fontWeight = FontWeight.Normal,
            fontSize = 15.sp, lineHeight = 22.sp
        ),
        bodyMedium = TextStyle(
            fontFamily = Sans, fontWeight = FontWeight.Normal,
            fontSize = 13.sp, lineHeight = 19.sp
        ),
        labelMedium = TextStyle(
            fontFamily = Mono, fontWeight = FontWeight.Medium,
            fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.4.sp
        )
    )

    fun glassBrush(accented: Boolean = false): Brush = Brush.verticalGradient(
        if (accented) listOf(Color(0x3396D5AF), Color(0x141A221D))
        else listOf(Color(0x1EFFFFFF), Color(0x0AFFFFFF))
    )

    @Composable
    fun AmbientBackdrop(
        primaryGlow: Color = AccentDeep,
        secondaryGlow: Color = Color(0xFF1A3A40),
        modifier: Modifier = Modifier
    ) {
        Canvas(modifier.fillMaxSize()) {
            drawRect(Bg)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryGlow.copy(alpha = 0.34f), Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.08f),
                    radius = size.width * 0.85f
                ),
                center = Offset(size.width * 0.85f, size.height * 0.08f),
                radius = size.width * 0.85f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(secondaryGlow.copy(alpha = 0.24f), Color.Transparent),
                    center = Offset(size.width * 0.15f, size.height * 0.72f),
                    radius = size.width * 0.75f
                ),
                center = Offset(size.width * 0.15f, size.height * 0.72f),
                radius = size.width * 0.75f
            )
        }
    }
}

fun Modifier.kaimuxGlass(
    shape: Shape = RoundedCornerShape(20.dp),
    accented: Boolean = false
): Modifier = this
    .background(Kaimux2026.glassBrush(accented), shape)
    .border(
        1.dp,
        Brush.verticalGradient(
            listOf(
                if (accented) Kaimux2026.AccentGlow else Kaimux2026.SpecularBorder,
                Kaimux2026.Hairline
            )
        ),
        shape
    )

fun Modifier.springPress(): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "springPress"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

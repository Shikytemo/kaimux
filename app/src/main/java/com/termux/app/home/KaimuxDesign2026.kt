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

    /** Theme choice: false = default emerald, true = full glass (no green). */
    @Volatile var glassTheme: Boolean = false

    fun init(context: android.content.Context) {
        glassTheme = context.getSharedPreferences("kaimux_theme", 0)
            .getBoolean("glass", false)
    }

    /** Apply the full-glass overlay before setContentView when chosen. */
    fun applyGlassOverlay(activity: android.app.Activity) {
        init(activity)
        if (glassTheme) {
            activity.theme.applyStyle(R.style.ThemeOverlay_Kaimux_Glass, true)
        }
    }

    fun setGlassTheme(context: android.content.Context, glass: Boolean) {
        glassTheme = glass
        context.getSharedPreferences("kaimux_theme", 0).edit()
            .putBoolean("glass", glass).apply()
    }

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

    // Google Stitch 2026 Dark Emerald Obsidian design tokens
    val SurfaceLowest get() = if (glassTheme) Color(0xFF0B0B0D) else Color(0xFF0C0F0D)
    val SurfaceLow get() = if (glassTheme) Color(0xFF17171A) else Color(0xFF191C1A)
    val Bg get() = if (glassTheme) Color(0xFF101012) else Color(0xFF111412)
    val Surface get() = if (glassTheme) Color(0xFF1C1C1F) else Color(0xFF1D201E)
    val SurfaceHigh get() = if (glassTheme) Color(0xFF28282C) else Color(0xFF282B28)
    val SurfaceHighest get() = if (glassTheme) Color(0xFF333338) else Color(0xFF323533)
    val SurfaceGlassTop = Color(0xB31D201E)
    val SurfaceGlassBottom = Color(0x88111412)
    val SpecularBorder get() = if (glassTheme) Color(0x40FFFFFF) else Color(0x40B1F2CA)
    val Hairline get() = if (glassTheme) Color(0xFF3A3A40) else Color(0xFF404942)
    val Outline get() = if (glassTheme) Color(0xFF8E8E93) else Color(0xFF8A938B)
    val Accent get() = if (glassTheme) Color(0xFFF2F2F2) else Color(0xFFB1F2CA)
    val AccentContainer get() = if (glassTheme) Color(0xFFD9D9D9) else Color(0xFF96D5AF)
    val AccentDeep get() = if (glassTheme) Color(0xFF3A3A3C) else Color(0xFF0E5137)
    val OnAccentDeep get() = if (glassTheme) Color(0xFFE8E8E8) else Color(0xFF84C2A1)
    val AccentGlow get() = if (glassTheme) Color(0x38FFFFFF) else Color(0x38B1F2CA)
    val TextMain get() = if (glassTheme) Color(0xFFF2F2F2) else Color(0xFFE1E3DF)
    val TextDim get() = if (glassTheme) Color(0xFFAEAEB2) else Color(0xFFC0C9C0)
    val Danger = Color(0xFFFFB4AB)
    val DangerBg = Color(0xFF93000A)

    val ColorScheme get() = darkColorScheme(
        primary = Accent,
        onPrimary = Color(0xFF003923),
        primaryContainer = AccentDeep,
        onPrimaryContainer = Accent,
        secondary = OnAccentDeep,
        secondaryContainer = AccentDeep,
        onSecondaryContainer = OnAccentDeep,
        background = Bg,
        onBackground = TextMain,
        surface = Bg,
        onSurface = TextMain,
        surfaceVariant = SurfaceHigh,
        onSurfaceVariant = TextDim,
        outline = Hairline,
        error = Danger,
        errorContainer = DangerBg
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

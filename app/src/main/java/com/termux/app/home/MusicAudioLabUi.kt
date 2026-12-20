package com.termux.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * AudioLab DSP controls: on/off, presets, 10-band EQ, bass boost, spatial
 * stage, loudness and crossfade. Rendered as plain rows so both the player
 * sheet and Music settings can mount the exact same panel; every change is
 * saved immediately and pushed to the running player through the service.
 */
@Composable
fun AudioLabPanel(
    service: MusicPlayerService?,
    tick: Int,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    tick // read the tick so stored changes recompose the sliders
    val fx = service?.audioFx ?: MusicAudioFx()
    val bandCount = fx.bandCount()
    val range = fx.bandRange()
    val bands = MusicAudioFx.readBands(context, bandCount)
    val enabled = MusicAudioFx.isEnabled(context)
    val preset = MusicAudioFx.preset(context)
    val bassVal = MusicAudioFx.bass(context)
    val stageVal = MusicAudioFx.stage(context)
    val loudVal = MusicAudioFx.loudness(context)
    val cfSec = MusicAudioFx.crossfadeSeconds(context)

    fun apply() {
        service?.refreshAudioFx()
        onChanged()
    }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "AudioLab DSP", color = Kaimux2026.TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
            )
            Box(
                Modifier
                    .background(
                        if (enabled) Kaimux2026.TextMain else Kaimux2026.SurfaceHighest,
                        RoundedCornerShape(999.dp)
                    )
                    .clickable(role = Role.Switch) {
                        MusicAudioFx.setEnabled(context, !enabled)
                        apply()
                    }
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (enabled) "AKTIF" else "MATI",
                    color = if (enabled) Color.Black else Kaimux2026.TextMain,
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            MusicAudioFx.PRESETS.filter { it != "Custom" }.forEach { name ->
                val active = preset == name
                Box(
                    Modifier.padding(end = 8.dp)
                        .background(
                            if (active) Kaimux2026.TextMain else Kaimux2026.SurfaceHigh,
                            RoundedCornerShape(999.dp)
                        )
                        .clickable(role = Role.Button) {
                            MusicAudioFx.setEnabled(context, true)
                            MusicAudioFx.applyPreset(context, name, bandCount)
                            apply()
                        }
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        name, color = if (active) Color.Black else Color(0xFFC4C7C7),
                        fontSize = 12.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        for (i in 0 until bandCount) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    fx.bandLabel(i), color = Color(0xFFC4C7C7), fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace, modifier = Modifier.size(48.dp, 20.dp)
                )
                Slider(
                    value = bands[i].toFloat(),
                    onValueChange = { v ->
                        MusicAudioFx.setEnabled(context, true)
                        MusicAudioFx.setBand(context, bandCount, i, v.roundToInt())
                        apply()
                    },
                    valueRange = range[0].toFloat()..range[1].toFloat(),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Text("Bass Boost (${bassVal / 10}%)", color = Color(0xFFC4C7C7), fontSize = 12.sp)
        Slider(
            value = bassVal.toFloat(),
            onValueChange = { v ->
                MusicAudioFx.setEnabled(context, true)
                MusicAudioFx.setBass(context, v.roundToInt())
                apply()
            },
            valueRange = 0f..1000f
        )
        Text("Spatial Stage (${stageVal / 10}%)", color = Color(0xFFC4C7C7), fontSize = 12.sp)
        Slider(
            value = stageVal.toFloat(),
            onValueChange = { v ->
                MusicAudioFx.setEnabled(context, true)
                MusicAudioFx.setStage(context, v.roundToInt())
                apply()
            },
            valueRange = 0f..1000f
        )
        Text("Loudness Gain (+${loudVal / 100} dB)", color = Color(0xFFC4C7C7), fontSize = 12.sp)
        Slider(
            value = loudVal.toFloat(),
            onValueChange = { v ->
                MusicAudioFx.setEnabled(context, true)
                MusicAudioFx.setLoudness(context, v.roundToInt())
                apply()
            },
            valueRange = 0f..1000f
        )
        Spacer(Modifier.height(6.dp))
        Text("Crossfade Transisi", color = Color(0xFFC4C7C7), fontSize = 12.sp)
        Row(
            Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0, 2, 4, 6).forEach { sec ->
                val active = cfSec == sec
                Box(
                    Modifier
                        .background(
                            if (active) Kaimux2026.TextMain else Kaimux2026.SurfaceHigh,
                            RoundedCornerShape(999.dp)
                        )
                        .clickable(role = Role.Button) {
                            MusicAudioFx.setCrossfadeSeconds(context, sec)
                            apply()
                        }
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (sec == 0) "Off" else "${sec}s",
                        color = if (active) Color.Black else Color(0xFFC4C7C7),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
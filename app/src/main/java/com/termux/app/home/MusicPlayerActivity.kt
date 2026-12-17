package com.termux.app.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.palette.graphics.Palette
import com.termux.R
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full now-playing surface in Jetpack Compose, following Mochy Music's flagship
 * player language: ambient color from the artwork, blurred cover backdrop with
 * a controls shade, adaptive square cover, Material3 slider, and lyrics shown
 * inline in place of the cover. Playback itself stays in MusicPlayerService.
 * Mochy Music is GPL-3.0 (https://github.com/realidkroo/Mochy-Music).
 */
class MusicPlayerActivity : AppCompatActivity() {

    private val mHandler = Handler(Looper.getMainLooper())

    // a failed Monochrome stream means the session expired; the check trades a new one
    private val mMonochromeCheck = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) mService?.refreshMonochromeSession()
    }

    private var mService: MusicPlayerService? = null
    private var mBound = false
    private var mUserSeeking = false
    private var mFinishedForEmpty = false
    private var mArtworkKey = ""

    // compose state (written from service callbacks / ticker, read by the UI)
    private var mTitle by mutableStateOf("")
    private var mArtistLine by mutableStateOf("")
    private var mCover by mutableStateOf<Bitmap?>(null)
    private var mAmbient by mutableStateOf(Color(0xFF2A2A2E))
    private var mPlaying by mutableStateOf(false)
    private var mShuffle by mutableStateOf(false)
    private var mRepeat by mutableStateOf(MusicPlayerService.REPEAT_OFF)
    private var mDurationMs by mutableStateOf(0)
    private var mPositionMs by mutableStateOf(0)
    private var mSeekValue by mutableStateOf(0f)
    private var mLyricsOpen by mutableStateOf(false)
    private var mShowQueue by mutableStateOf(false)
    private var mQueueTracks by mutableStateOf<List<Track>>(emptyList())
    private var mQueueCurrent by mutableStateOf(-1)
    private var mLastError by mutableStateOf("")
    private var mLoveTick by mutableStateOf(0)
    private var mPlaybackSpeed by mutableStateOf(1.0f)
    private var mSleepRemainingMs by mutableStateOf(0L)
    private var mShowSleepSheet by mutableStateOf(false)
    private var mFormatBadge by mutableStateOf("")
    private var mShowAudioLab by mutableStateOf(false)
    private var mFxTick by mutableStateOf(0)
    private var mTranslatedLyrics by mutableStateOf<List<String>>(emptyList())
    private var mTranslatingLyrics by mutableStateOf(false)
    private var mShowLyricCard by mutableStateOf(false)

    // lyrics state
    private var mLyricsLines by mutableStateOf<List<LyricsParser.Line>>(emptyList())
    private var mLyricsSynced by mutableStateOf(false)
    private var mLyricsStatus by mutableStateOf<String?>(null)
    private var mLyricsRetry by mutableStateOf(false)
    private var mLyricsSource by mutableStateOf<String?>(null)
    private var mActiveLine by mutableStateOf(-1)
    private var mLyricsKey = ""
    private var mLyricsGen = 0
    private var mLyricsHoldUntil = 0L
    private var mLyricsResult: LyricsLoader.Result? = null

    // the queue arrives over startService, so a bind that lands first must not close the player
    private val mFinishIfEmpty = Runnable {
        if (mFinishedForEmpty || isFinishing) return@Runnable
        if (mService?.currentTrack != null) return@Runnable
        mFinishedForEmpty = true
        Toast.makeText(this, R.string.kaimux_music_no_track, Toast.LENGTH_SHORT).show()
        finish()
    }

    private val mListener = MusicPlayerService.Listener { render() }

    private val mTicker: Runnable = object : Runnable {
        override fun run() {
            updateProgress()
            if (mLyricsOpen) updateLyricsLine()
            mHandler.postDelayed(this, if (mLyricsOpen) 250L else 500L)
        }
    }

    private val mConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!mBound) {
                // the activity stopped before the async bind completed; do not
                // attach a listener that would retain it inside the service
                return
            }
            mService = (binder as MusicPlayerService.LocalBinder).service
            mService?.addListener(mListener)
            render()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            mService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PlayerScreen() }
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, MusicPlayerService::class.java), mConnection, Context.BIND_AUTO_CREATE)
        mBound = true
        // a load invalidated by onStop never restarts on its own; re-arm it
        if (mLyricsOpen && mLyricsLines.isEmpty() && mLyricsResult == null) mLyricsKey = ""
        mHandler.removeCallbacks(mTicker)
        mHandler.post(mTicker)
    }

    override fun onStop() {
        mHandler.removeCallbacks(mTicker)
        mHandler.removeCallbacks(mFinishIfEmpty)
        mUserSeeking = false
        mLyricsGen++
        if (mBound) {
            try {
                mService?.removeListener(mListener)
                unbindService(mConnection)
            } catch (ignored: Exception) {
            }
            mBound = false
            mService = null
        }
        super.onStop()
    }

    override fun onDestroy() {
        mHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun render() {
        val service = mService ?: return
        val track = service.currentTrack
        if (track == null) {
            if (!mFinishedForEmpty && !isFinishing) {
                mHandler.removeCallbacks(mFinishIfEmpty)
                mHandler.postDelayed(mFinishIfEmpty, 1500L)
            }
            return
        }
        mHandler.removeCallbacks(mFinishIfEmpty)

        mTitle = track.displayTitle()
        val artist = track.displayArtist()
        val album = track.displayAlbum()
        var artistLine = if (TextUtils.isEmpty(artist)) {
            getString(R.string.kaimux_music_unknown_artist)
        } else {
            artist
        }
        if (!TextUtils.isEmpty(album)) artistLine += " \u00B7 " + album
        mLastError = service.lastError
        mArtistLine = artistLine

        mPlaying = service.isPlaying
        mShuffle = service.isShuffle
        mRepeat = service.repeat
        mPlaybackSpeed = service.playbackSpeed
        mSleepRemainingMs = service.sleepTimerRemainingMs
        mFormatBadge = service.formatBadge.orEmpty()
        if (mShowQueue) {
            mQueueTracks = service.tracks
            mQueueCurrent = service.currentIndex
        }
        mDurationMs = service.getDuration()
        updateProgress()

        if (track.stableKey() != mArtworkKey) {
            mArtworkKey = track.stableKey()
            mCover = null
            mAmbient = Color(0xFF2A2A2E)
            val expected = mArtworkKey
            ArtworkLoader.load(this, track) { bitmap ->
                if (bitmap == null || expected != mArtworkKey) return@load
                mCover = bitmap
                extractAmbient(bitmap)
            }
        }

        if (mLyricsOpen && track.stableKey() != mLyricsKey) {
            mActiveLine = -1
            mLyricsLines = emptyList()
            loadLyrics(track, false)
        }
    }

    private fun extractAmbient(bitmap: Bitmap) {
        Thread {
            try {
                val palette = Palette.from(bitmap).maximumColorCount(16).generate()
                val rgb = palette.dominantSwatch?.rgb ?: return@Thread
                val softened = softenedForPlayer(rgb)
                runOnUiThread { if (mCover == bitmap) mAmbient = softened }
            } catch (ignored: Exception) {
            }
        }.start()
    }

    // Mochy's softening: saturation halved and clamped, value clamped to a mid-dark band
    private fun softenedForPlayer(rgb: Int): Color {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(rgb, hsv)
        hsv[1] = (hsv[1] * 0.52f).coerceIn(0.04f, 0.42f)
        hsv[2] = hsv[2].coerceIn(0.52f, 0.70f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }

    private fun updateProgress() {
        val service = mService ?: return
        val duration = service.getDuration()
        mDurationMs = duration
        mPositionMs = service.position
        mSleepRemainingMs = service.sleepTimerRemainingMs
        if (duration > 0 && !mUserSeeking) {
            mSeekValue = min(duration, mPositionMs).toFloat()
        }
        if (duration <= 0) {
            mSeekValue = mPositionMs.toFloat()
        }
    }

    private fun toggleLyrics() {
        setLyricsOpen(!mLyricsOpen)
    }

    private fun setLyricsOpen(open: Boolean) {
        mLyricsOpen = open
        if (!open) return
        val track = mService?.currentTrack ?: return
        if (track.stableKey() == mLyricsKey && mLyricsResult != null) {
            applyLyricsResult(mLyricsResult!!)
        } else {
            loadLyrics(track, false)
        }
        mActiveLine = -1
        updateLyricsLine()
    }

    private fun loadLyrics(track: Track, clearNegativeCache: Boolean) {
        val key = track.stableKey()
        mLyricsKey = key
        val generation = ++mLyricsGen
        mLyricsResult = null
        mActiveLine = -1
        mLyricsLines = emptyList()
        mLyricsSynced = false
        mLyricsStatus = getString(R.string.kaimux_music_lyrics_loading)
        mLyricsRetry = false
        mLyricsSource = null
        val hint = mService?.getDuration() ?: 0
        if (clearNegativeCache) {
            LyricsLoader.clearNegativeCache(this, track, hint)
        }
        LyricsLoader.load(this, track, hint) { result ->
            if (generation != mLyricsGen || isFinishing || isDestroyed) return@load
            val current = mService?.currentTrack ?: return@load
            if (!key.equals(current.stableKey())) return@load
            mLyricsResult = result
            if (mLyricsOpen) applyLyricsResult(result)
        }
    }

    private fun applyLyricsResult(result: LyricsLoader.Result) {
        when (result.kind) {
            LyricsLoader.Kind.SYNCED, LyricsLoader.Kind.PLAIN -> {
                mActiveLine = -1
                mLyricsLines = result.lines
                mLyricsSynced = result.kind == LyricsLoader.Kind.SYNCED
                mLyricsStatus = null
                mLyricsRetry = false
                mLyricsSource = when {
                    result.source == "lrclib" -> getString(R.string.kaimux_music_lyrics_source_online)
                    result.kind == LyricsLoader.Kind.PLAIN ->
                        getString(R.string.kaimux_music_lyrics_unsynced)
                    else -> null
                }
                updateLyricsLine()
            }
            LyricsLoader.Kind.INSTRUMENTAL -> {
                mLyricsStatus = getString(R.string.kaimux_music_lyrics_instrumental)
                mLyricsRetry = false
                mLyricsSource = null
            }
            LyricsLoader.Kind.ERROR -> {
                mLyricsStatus = getString(R.string.kaimux_music_lyrics_error)
                mLyricsRetry = true
                mLyricsSource = null
            }
            else -> {
                mLyricsStatus = getString(R.string.kaimux_music_lyrics_none)
                mLyricsRetry = true
                mLyricsSource = null
            }
        }
    }

    private fun updateLyricsLine() {
        val service = mService ?: return
        if (!mLyricsOpen || !mLyricsSynced || mLyricsLines.isEmpty()) return
        val active = findActive(service.position)
        if (active == mActiveLine) return
        mActiveLine = active
    }

    private fun findActive(positionMs: Int): Int {
        if (!mLyricsSynced || mLyricsLines.isEmpty()) return -1
        var low = 0
        var high = mLyricsLines.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val time = mLyricsLines[mid].timeMs
            if (time < 0) return -1
            if (time <= positionMs) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found
    }

    private fun showQueue() {
        val service = mService ?: return
        val tracks = service.tracks
        if (tracks.isEmpty()) {
            Toast.makeText(this, R.string.kaimux_music_no_track, Toast.LENGTH_SHORT).show()
            return
        }
        mQueueTracks = ArrayList(tracks)
        mQueueCurrent = service.currentIndex
        mShowQueue = true
    }

    private fun shareTrack() {
        val track = mService?.currentTrack
        if (track == null) {
            Toast.makeText(this, R.string.kaimux_music_no_track, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_SEND)
            val path = track.path
            if (!path.isNullOrEmpty() && File(path).isFile) {
                intent.type = "audio/*"
                val shareUri = FileProvider.getUriForFile(
                    this, packageName + ".fileprovider", File(path))
                intent.putExtra(Intent.EXTRA_STREAM, shareUri)
                intent.clipData = android.content.ClipData.newRawUri(track.displayTitle(), shareUri)
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else if (track.uri != null && track.uri.startsWith("content:")) {
                intent.type = "audio/*"
                val shareUri = Uri.parse(track.uri)
                intent.putExtra(Intent.EXTRA_STREAM, shareUri)
                intent.clipData = android.content.ClipData.newRawUri(track.displayTitle(), shareUri)
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                // streamed track: there is no local file to hand over, so share the link
                intent.type = "text/plain"
                val url = (track.uri ?: "").split("?").first()
                intent.putExtra(
                    Intent.EXTRA_TEXT,
                    track.displayTitle() + " - " + track.displayArtist() + "\n" + url
                )
            }
            intent.putExtra(Intent.EXTRA_TITLE, track.displayTitle())
            startActivity(Intent.createChooser(intent, getString(R.string.kaimux_music_share)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.kaimux_music_share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------ UI

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun PlayerScreen() {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Color.White,
                onPrimary = Color.Black,
                secondary = Color(0xFFA1A1AA),
                onSecondary = Color.Black,
                background = Color(0xFF070708),
                onBackground = Color(0xFFF4F4F5),
                surface = Color(0xFF111113),
                onSurface = Color(0xFFF4F4F5),
                surfaceVariant = Color(0xFF1A1A1D),
                onSurfaceVariant = Color(0xFFA1A1AA),
                outline = Color(0xFFA1A1AA)
            ),
            typography = Kaimux2026.Typography
        ) {
            Box(Modifier.fillMaxSize().background(Color(0xFF070708))) {
                // ambient backdrop: the artwork itself, blurred where the platform allows
                val bitmap = mCover
                if (bitmap != null) {
                    var backdropModifier = Modifier.fillMaxSize()
                    if (Build.VERSION.SDK_INT >= 31) {
                        backdropModifier = backdropModifier.blur(28.dp)
                    }
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = backdropModifier.fillMaxSize()
                    )
                }
                // controls shade: ambient-tinted veil into the near-black base
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                // dark top scrim keeps SEDANG DIPUTAR readable on bright covers
                                Color.Black.copy(alpha = 0.72f),
                                mAmbient.copy(alpha = 0.35f),
                                Color.Black.copy(alpha = 0.62f),
                                Color(0xFF070708)
                            )
                        )
                    )
                )

                Column(
                    Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(48.dp),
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
                        Text(
                            text = getString(R.string.kaimux_music_now_playing_label).uppercase(),
                            color = Color(0xFFF4F4F5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.8.sp,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center
                        )
                        IconButton(onClick = { showQueue() }) {
                            Icon(
                                painterResource(R.drawable.ic_kaimux_queue),
                                contentDescription = getString(R.string.kaimux_music_queue),
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    // stage: adaptive square cover, or the inline lyrics panel in its place
                    Box(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) {
                        if (mLyricsOpen) {
                            LyricsPanel()
                        } else {
                            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val side = minOf(maxWidth, maxHeight, 340.dp)
                                CoverArt(side)
                            }
                        }
                    }

                    Text(
                        text = mTitle,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 27.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                    )
                    Text(
                        text = mArtistLine,
                        color = Color(0xFFA1A1AA),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp)
                    )
                    if (mFormatBadge.isNotEmpty()) {
                        Box(
                            Modifier.padding(top = 6.dp).align(Alignment.CenterHorizontally)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color(0xFF2A2A2E), RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = mFormatBadge,
                                color = Color(0xFFD4D4D8),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.6.sp
                            )
                        }
                    }

                    val live = mDurationMs <= 0
                    if (!live) {
                        Slider(
                            value = mSeekValue,
                            onValueChange = { value ->
                                mUserSeeking = true
                                mSeekValue = value
                            },
                            onValueChangeFinished = {
                                mUserSeeking = false
                                mService?.seekTo(mSeekValue.roundToInt())
                            },
                            valueRange = 0f..mDurationMs.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = mAmbient,
                                inactiveTrackColor = Color.White.copy(alpha = 0.4f)
                            ),
                            thumb = {
                                Box(
                                    Modifier.size(18.dp).clip(CircleShape)
                                        .background(Color.White)
                                )
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                        )
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            text = MusicLibrary.formatDuration(
                                (if (mUserSeeking) mSeekValue.roundToInt() else mPositionMs).toLong()
                            ),
                            color = Color(0xFFA1A1AA),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (live) getString(R.string.kaimux_music_live)
                            else MusicLibrary.formatDuration(mDurationMs.toLong()),
                            color = Color(0xFFA1A1AA),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    TransportRow()

                    if (mLastError.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x33EF4444))
                                .border(1.dp, Color(0x66EF4444), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = mLastError,
                                color = Color(0xFFFCA5A5),
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            if (MusicProviders.MONOCHROME.equals(mService?.currentTrack?.provider)) {
                                TextButton(
                                    onClick = {
                                        mMonochromeCheck.launch(
                                            Intent(
                                                this@MusicPlayerActivity,
                                                MonochromeCheckActivity::class.java
                                            )
                                        )
                                    }
                                ) {
                                    Text(
                                        getString(R.string.kaimux_music_renew_session),
                                        color = Color.White,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val speedLabel = when {
                            mPlaybackSpeed < 0.9f -> "0.75x"
                            mPlaybackSpeed < 1.1f -> "1x"
                            mPlaybackSpeed < 1.4f -> "1.25x"
                            else -> "1.5x"
                        }
                        Box(
                            Modifier.height(34.dp).clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (mPlaybackSpeed != 1.0f) Color.White
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    1.dp,
                                    if (mPlaybackSpeed != 1.0f) Color.Transparent else Color(0xFF2A2A2E),
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable { mService?.cyclePlaybackSpeed() }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = speedLabel,
                                color = if (mPlaybackSpeed != 1.0f) Color(0xFF070708) else Color(0xFFD4D4D8),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.size(10.dp))
                        val timerActive = mSleepRemainingMs > 0L
                        val timerLabel = if (timerActive) {
                            MusicLibrary.formatDuration(mSleepRemainingMs)
                        } else {
                            "Sleep"
                        }
                        Box(
                            Modifier.height(34.dp).clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (timerActive) Color.White
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    1.dp,
                                    if (timerActive) Color.Transparent else Color(0xFF2A2A2E),
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable { mShowSleepSheet = true }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = timerLabel,
                                color = if (timerActive) Color(0xFF070708) else Color(0xFFD4D4D8),
                                fontSize = 12.sp,
                                fontFamily = if (timerActive) FontFamily.Monospace else FontFamily.Default,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Spacer(Modifier.size(10.dp))
                        val fxOn = MusicAudioFx.isEnabled(this@MusicPlayerActivity)
                        Box(
                            Modifier.height(34.dp).clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (fxOn) Color.White
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    1.dp,
                                    if (fxOn) Color.Transparent else Color(0xFF2A2A2E),
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable { mShowAudioLab = true }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "AudioLab",
                                color = if (fxOn) Color(0xFF070708) else Color(0xFFD4D4D8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircleAction(
                            icon = R.drawable.ic_kaimux_lyrics_lines,
                            description = getString(
                                if (mLyricsOpen) R.string.kaimux_music_hide_lyrics
                                else R.string.kaimux_music_lyrics
                            ),
                            active = mLyricsOpen,
                            onClick = { toggleLyrics() }
                        )
                        Spacer(Modifier.size(16.dp))
                        mLoveTick
                        val track = mService?.currentTrack
                        val loved = track != null && MusicFavorites.isLoved(this@MusicPlayerActivity, track)
                        CircleAction(
                            icon = if (loved) R.drawable.ic_kaimux_heart_filled
                            else R.drawable.ic_kaimux_heart,
                            description = getString(
                                if (loved) R.string.kaimux_music_unlove else R.string.kaimux_music_love
                            ),
                            active = loved,
                            onClick = {
                                if (track != null) {
                                    MusicFavorites.toggle(this@MusicPlayerActivity, track)
                                    mLoveTick++
                                }
                            }
                        )
                        Spacer(Modifier.size(16.dp))
                        CircleAction(
                            icon = R.drawable.ic_kaimux_download,
                            description = getString(R.string.kaimux_music_download),
                            active = false,
                            onClick = {
                                if (track != null) {
                                    MusicDownloads.download(this@MusicPlayerActivity, track)
                                }
                            }
                        )
                        Spacer(Modifier.size(16.dp))
                        CircleAction(
                            icon = R.drawable.ic_kaimux_share,
                            description = getString(R.string.kaimux_music_share),
                            active = false,
                            onClick = { shareTrack() }
                        )
                    }
                }
            }

            if (mShowQueue) {
                QueueSheet()
            }
            if (mShowSleepSheet) {
                SleepTimerSheet()
            }
            if (mShowAudioLab) {
                AudioLabSheet()
            }
            if (mShowLyricCard) {
                LyricCardDialog()
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AudioLabSheet() {
        mFxTick
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val fx = mService?.audioFx ?: MusicAudioFx()
        val bandCount = fx.bandCount()
        val range = fx.bandRange()
        val bands = MusicAudioFx.readBands(this@MusicPlayerActivity, bandCount)
        val enabled = MusicAudioFx.isEnabled(this@MusicPlayerActivity)
        val preset = MusicAudioFx.preset(this@MusicPlayerActivity)
        val bassVal = MusicAudioFx.bass(this@MusicPlayerActivity)
        val stageVal = MusicAudioFx.stage(this@MusicPlayerActivity)
        val loudVal = MusicAudioFx.loudness(this@MusicPlayerActivity)
        val cfSec = MusicAudioFx.crossfadeSeconds(this@MusicPlayerActivity)

        ModalBottomSheet(
            onDismissRequest = { mShowAudioLab = false },
            sheetState = sheetState,
            containerColor = Color(0xFF111113)
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "AudioLab DSP", color = Color.White, fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(if (enabled) Color.White else Color(0xFF27272A))
                            .clickable {
                                MusicAudioFx.setEnabled(this@MusicPlayerActivity, !enabled)
                                mService?.refreshAudioFx()
                                mFxTick++
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            if (enabled) "AKTIF" else "MATI",
                            color = if (enabled) Color.Black else Color.White,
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
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Color.White else Color(0xFF1E1E22))
                                .clickable {
                                    MusicAudioFx.setEnabled(this@MusicPlayerActivity, true)
                                    MusicAudioFx.applyPreset(this@MusicPlayerActivity, name, bandCount)
                                    mService?.refreshAudioFx()
                                    mFxTick++
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                name, color = if (active) Color.Black else Color(0xFFD4D4D8),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                for (i in 0 until bandCount) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            fx.bandLabel(i), color = Color(0xFFA1A1AA), fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace, modifier = Modifier.size(48.dp, 20.dp)
                        )
                        Slider(
                            value = bands[i].toFloat(),
                            onValueChange = { v ->
                                MusicAudioFx.setEnabled(this@MusicPlayerActivity, true)
                                MusicAudioFx.setBand(this@MusicPlayerActivity, bandCount, i, v.roundToInt())
                                mService?.refreshAudioFx()
                                mFxTick++
                            },
                            valueRange = range[0].toFloat()..range[1].toFloat(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text("Bass Boost (${bassVal / 10}%)", color = Color(0xFFD4D4D8), fontSize = 12.sp)
                Slider(
                    value = bassVal.toFloat(),
                    onValueChange = { v ->
                        MusicAudioFx.setEnabled(this@MusicPlayerActivity, true)
                        MusicAudioFx.setBass(this@MusicPlayerActivity, v.roundToInt())
                        mService?.refreshAudioFx()
                        mFxTick++
                    },
                    valueRange = 0f..1000f
                )
                Text("Spatial Stage (${stageVal / 10}%)", color = Color(0xFFD4D4D8), fontSize = 12.sp)
                Slider(
                    value = stageVal.toFloat(),
                    onValueChange = { v ->
                        MusicAudioFx.setEnabled(this@MusicPlayerActivity, true)
                        MusicAudioFx.setStage(this@MusicPlayerActivity, v.roundToInt())
                        mService?.refreshAudioFx()
                        mFxTick++
                    },
                    valueRange = 0f..1000f
                )
                Text("Loudness Gain (+${loudVal / 100} dB)", color = Color(0xFFD4D4D8), fontSize = 12.sp)
                Slider(
                    value = loudVal.toFloat(),
                    onValueChange = { v ->
                        MusicAudioFx.setEnabled(this@MusicPlayerActivity, true)
                        MusicAudioFx.setLoudness(this@MusicPlayerActivity, v.roundToInt())
                        mService?.refreshAudioFx()
                        mFxTick++
                    },
                    valueRange = 0f..1000f
                )
                Spacer(Modifier.height(6.dp))
                Text("Crossfade Transisi", color = Color(0xFFD4D4D8), fontSize = 12.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 2, 4, 6).forEach { sec ->
                        val active = cfSec == sec
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(if (active) Color.White else Color(0xFF1E1E22))
                                .clickable {
                                    MusicAudioFx.setCrossfadeSeconds(this@MusicPlayerActivity, sec)
                                    mFxTick++
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (sec == 0) "Off" else "${sec}s",
                                color = if (active) Color.Black else Color(0xFFD4D4D8),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LyricCardDialog() {
        val sampleLines = mLyricsLines.filter { !it.text.isNullOrBlank() }
            .drop((mActiveLine - 1).coerceAtLeast(0))
            .take(4)
            .joinToString("\n") { it.text }
            .ifBlank { mTitle }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { mShowLyricCard = false },
            containerColor = Color(0xFF111113),
            title = { Text("Kartu Lirik", color = Color.White) },
            text = {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.verticalGradient(listOf(mAmbient, Color(0xFF0A0A0C))))
                        .padding(18.dp)
                ) {
                    Text(sampleLines, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp)
                    Spacer(Modifier.height(14.dp))
                    Text("$mTitle — $mArtistLine", color = Color(0xFFD4D4D8), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    mShowLyricCard = false
                    shareLyricCardBitmap(sampleLines)
                }) { Text("Bagikan Gambar", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { mShowLyricCard = false }) { Text("Tutup", color = Color(0xFFA1A1AA)) }
            }
        )
    }

    private fun shareLyricCardBitmap(lyricsText: String) {
        try {
            val w = 1080
            val h = 1350
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val bgPaint = android.graphics.Paint()
            bgPaint.shader = android.graphics.LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(android.graphics.Color.rgb(38, 56, 46), android.graphics.Color.rgb(10, 11, 12)),
                null, android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
            mCover?.let { cover ->
                val dst = android.graphics.Rect(90, 90, 330, 330)
                canvas.drawBitmap(cover, null, dst, null)
            }
            val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 44f
                isFakeBoldText = true
            }
            canvas.drawText(mTitle.take(28), 360f, 190f, titlePaint)
            val subPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.LTGRAY
                textSize = 32f
            }
            canvas.drawText(mArtistLine.take(36), 360f, 250f, subPaint)

            val lyricPaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 54f
                isFakeBoldText = true
            }
            val layout = android.text.StaticLayout.Builder.obtain(
                lyricsText, 0, lyricsText.length, lyricPaint, w - 180
            ).build()
            canvas.save()
            canvas.translate(90f, 440f)
            layout.draw(canvas)
            canvas.restore()

            val dir = File(cacheDir, "lyric_cards")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, "kaimux-lyric-" + System.currentTimeMillis() + ".png")
            java.io.FileOutputStream(out).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 95, fos) }
            val uri = FileProvider.getUriForFile(this, packageName + ".fileprovider", out)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Bagikan Kartu Lirik"))
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuat kartu lirik", Toast.LENGTH_SHORT).show()
        }
    }

    private fun translateLyrics() {
        if (mTranslatingLyrics || mLyricsLines.isEmpty()) return
        if (!AgnesAi.isConfigured(this)) {
            Toast.makeText(this, "Atur AI provider di menu AI dulu untuk terjemah lirik", Toast.LENGTH_SHORT).show()
            return
        }
        mTranslatingLyrics = true
        val linesText = mLyricsLines.take(40).joinToString("\n") { it.text.orEmpty() }
        Thread {
            val res = try {
                AgnesAi.chat(
                    applicationContext,
                    "Translate each line of these song lyrics into natural Indonesian. Keep the exact same number of lines and order. Output only the translated lines.",
                    emptyList(),
                    linesText
                )
            } catch (e: Exception) { "" }
            runOnUiThread {
                mTranslatingLyrics = false
                if (res.isNotBlank()) mTranslatedLyrics = res.split("\n")
                else Toast.makeText(this, "Gagal menerjemahkan lirik", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SleepTimerSheet() {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { mShowSleepSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF111113)
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                Text(
                    text = "Sleep Timer",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                listOf(
                    0 to "Matikan timer",
                    15 to "15 menit",
                    30 to "30 menit",
                    45 to "45 menit",
                    60 to "60 menit"
                ).forEach { (mins, label) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                mService?.setSleepTimerMinutes(mins)
                                mShowSleepSheet = false
                            }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    @Composable
    private fun CoverArt(side: androidx.compose.ui.unit.Dp) {
        val bitmap = mCover
        Box(
            Modifier.size(side).clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF3A3A40), Color(0xFF121214)))),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = getString(R.string.kaimux_music_artwork),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    painterResource(R.drawable.ic_kaimux_art_note),
                    contentDescription = null,
                    tint = Color(0xFF77777F),
                    modifier = Modifier.size(64.dp)
                )
            }
        }
    }

    @Composable
    private fun CircleAction(icon: Int, description: String, active: Boolean, onClick: () -> Unit) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(if (active) Color.White else Color.White.copy(alpha = 0.08f))
                .border(
                    1.dp,
                    if (active) Color.Transparent else Color(0xFF2A2A2E),
                    CircleShape
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(icon),
                contentDescription = description,
                tint = if (active) Color(0xFF070708) else Color(0xFFA1A1AA),
                modifier = Modifier.size(24.dp).padding(1.dp)
            )
        }
    }

    @Composable
    private fun TransportRow() {
        val muted = Color(0xFFA1A1AA)
        val activeTint = Color.White
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { mService?.toggleShuffle() },
                modifier = Modifier.weight(1f).height(48.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_shuffle),
                    contentDescription = getString(R.string.kaimux_music_shuffle),
                    tint = if (mShuffle) activeTint else muted,
                    modifier = Modifier.size(26.dp)
                )
            }
            IconButton(
                onClick = { mService?.playPrevious() },
                modifier = Modifier.weight(1f).height(56.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_prev),
                    contentDescription = getString(R.string.kaimux_music_previous),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
            Box(
                Modifier.padding(horizontal = 4.dp).size(68.dp).clip(CircleShape)
                    .background(Color.White)
                    .clickable { mService?.toggle() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(
                        if (mPlaying) R.drawable.ic_kaimux_pause else R.drawable.ic_kaimux_play
                    ),
                    contentDescription = getString(
                        if (mPlaying) R.string.kaimux_music_pause else R.string.kaimux_music_play
                    ),
                    tint = Color(0xFF070708),
                    modifier = Modifier.size(26.dp)
                )
            }
            IconButton(
                onClick = { mService?.playNext(true) },
                modifier = Modifier.weight(1f).height(56.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_next),
                    contentDescription = getString(R.string.kaimux_music_next),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
            IconButton(
                onClick = { mService?.cycleRepeat() },
                modifier = Modifier.weight(1f).height(48.dp)
            ) {
                Icon(
                    painterResource(
                        if (mRepeat == MusicPlayerService.REPEAT_ONE) {
                            R.drawable.ic_kaimux_repeat_one
                        } else {
                            R.drawable.ic_kaimux_repeat
                        }
                    ),
                    contentDescription = getString(
                        when (mRepeat) {
                            MusicPlayerService.REPEAT_ONE -> R.string.kaimux_music_repeat_one
                            MusicPlayerService.REPEAT_ALL -> R.string.kaimux_music_repeat_all
                            else -> R.string.kaimux_music_repeat_off
                        }
                    ),
                    tint = if (mRepeat == MusicPlayerService.REPEAT_OFF) muted else activeTint,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }

    @Composable
    private fun LyricsPanel() {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.82f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(top = 14.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = getString(R.string.kaimux_music_lyrics_title),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (mLyricsLines.isNotEmpty()) {
                    Text(
                        text = if (mTranslatingLyrics) "Menerjemah…" else "Terjemah",
                        color = Color(0xFF96D5AF),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(end = 12.dp).clickable { translateLyrics() }
                    )
                    Text(
                        text = "Kartu",
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(end = 10.dp).clickable { mShowLyricCard = true }
                    )
                }
                val source = mLyricsSource
                if (source != null) {
                    Text(
                        text = source,
                        color = Color(0xFFD4D4D8),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            val status = mLyricsStatus
            if (status != null || mLyricsLines.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().weight(1f).padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_lyrics_lines),
                        contentDescription = null,
                        tint = Color(0xFFA1A1AA),
                        modifier = Modifier.size(36.dp).padding(bottom = 12.dp)
                    )
                    Text(
                        text = status ?: getString(R.string.kaimux_music_lyrics_loading),
                        color = Color(0xFFD4D4D8),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center
                    )
                    if (mLyricsRetry) {
                        Button(
                            onClick = {
                                val track = mService?.currentTrack
                                if (track != null) loadLyrics(track, true)
                            },
                            modifier = Modifier.padding(top = 16.dp)
                        ) {
                            Text(getString(R.string.kaimux_music_retry))
                        }
                    }
                }
            } else {
                val listState = rememberLazyListState()
                val active = mActiveLine
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val halfPadding = maxHeight / 2
                    val halfPaddingPx = with(LocalDensity.current) { halfPadding.roundToPx() }
                LaunchedEffect(active, mLyricsOpen, mLyricsLines) {
                    if (!mLyricsOpen || active < 0) return@LaunchedEffect
                    if (SystemClock.uptimeMillis() < mLyricsHoldUntil) return@LaunchedEffect
                    // item.offset excludes the content padding while the viewport span
                    // includes it, so center against (span - both paddings), measured
                    // from the laid-out row in a second pass after bringing it on screen
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == active }) {
                        listState.scrollToItem(active, 0)
                    }
                    delay(48)
                    if (!mLyricsOpen || SystemClock.uptimeMillis() < mLyricsHoldUntil) {
                        return@LaunchedEffect
                    }
                    // scrollOffset: positive scrolls the item further upward from its
                    // padded start, so center it at viewportSize/2 - itemHalf
                    val info = listState.layoutInfo
                    val item = info.visibleItemsInfo.firstOrNull { it.index == active }
                        ?: return@LaunchedEffect
                    val scrollOffset = info.beforeContentPadding -
                        info.viewportSize.height / 2 + item.size / 2
                    listState.animateScrollToItem(active, scrollOffset)
                }
                LaunchedEffect(listState.isScrollInProgress) {
                    if (listState.isScrollInProgress) {
                        // reading ahead: do not yank the list back to the active line
                        mLyricsHoldUntil = SystemClock.uptimeMillis() + 4000L
                    }
                }
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(top = halfPadding, bottom = halfPadding),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(mLyricsLines) { index, line ->
                            val isActive = index == active
                            val near = active >= 0 && kotlin.math.abs(index - active) == 1
                            val empty = line.text.isNullOrEmpty()
                            val lineColor = when {
                                isActive -> Color.White
                                near -> Color(0xFFD4D4D8).copy(alpha = 0.92f)
                                else -> Color(0xFFD4D4D8).copy(alpha = 0.82f)
                            }
                            val translated = mTranslatedLyrics.getOrNull(index)
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .defaultMinSize(minHeight = 42.dp)
                                    .clickable {
                                        if (line.timeMs >= 0) {
                                            mLyricsHoldUntil = SystemClock.uptimeMillis() + 4000L
                                            mActiveLine = -1
                                            mService?.seekTo(line.timeMs.toInt())
                                        }
                                    }
                                    .padding(horizontal = 28.dp, vertical = 9.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = if (empty) " " else line.text,
                                    color = lineColor,
                                    fontSize = if (empty) 6.sp else if (isActive) 18.sp else 15.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    lineHeight = if (isActive) 24.sp else 21.sp,
                                    textAlign = TextAlign.Center
                                )
                                if (!empty && !translated.isNullOrBlank()) {
                                    Text(
                                        text = translated,
                                        color = Color(0xFF96D5AF).copy(alpha = if (isActive) 0.95f else 0.65f),
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun QueueSheet() {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { mShowQueue = false },
            sheetState = sheetState,
            containerColor = Color(0xFF111113)
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = resources.getQuantityString(
                            R.plurals.kaimux_music_queue_title, mQueueTracks.size, IdFormat.number(mQueueTracks.size.toLong())
                        ),
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (mQueueTracks.size > 1) {
                        TextButton(onClick = {
                            mService?.clearQueueExceptCurrent()
                            mQueueTracks = mService?.tracks ?: emptyList()
                            mQueueCurrent = mService?.currentIndex ?: -1
                        }) {
                            Text("Bersihkan", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                        }
                    }
                }
                if (mQueueTracks.isEmpty()) {
                    Text(
                        text = getString(R.string.kaimux_music_queue_empty),
                        color = Color(0xFFA1A1AA),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp)
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    itemsIndexed(mQueueTracks) { index, track ->
                        val isCurrent = index == mQueueCurrent
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                mService?.playIndex(index)
                                mShowQueue = false
                            }.padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            var cached by remember(track.stableKey()) {
                                mutableStateOf(ArtworkLoader.getCached(track))
                            }
                            LaunchedEffect(track.stableKey()) {
                                if (cached == null) {
                                    ArtworkLoader.load(this@MusicPlayerActivity, track) { loaded ->
                                        if (loaded != null) cached = loaded
                                    }
                                }
                            }
                            Box(
                                Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF1A1A1D)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (cached != null) {
                                    Image(
                                        bitmap = cached.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        painterResource(R.drawable.ic_kaimux_art_note),
                                        contentDescription = null,
                                        tint = Color(0xFF77777F),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(
                                    text = track.displayTitle(),
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val artist = track.displayArtist()
                                Text(
                                    text = if (TextUtils.isEmpty(artist)) {
                                        MusicLibrary.formatDuration(track.durationMs)
                                    } else {
                                        artist
                                    },
                                    color = Color(0xFFA1A1AA),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isCurrent) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_equalizer),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            if (index > 0) {
                                TextButton(onClick = {
                                    mService?.moveQueueItem(index, index - 1)
                                    mQueueTracks = mService?.tracks ?: emptyList()
                                    mQueueCurrent = mService?.currentIndex ?: -1
                                }, modifier = Modifier.size(44.dp)) {
                                    Text("↑", color = Color(0xFFA1A1AA), fontSize = 14.sp)
                                }
                            }
                            if (index < mQueueTracks.size - 1) {
                                TextButton(onClick = {
                                    mService?.moveQueueItem(index, index + 1)
                                    mQueueTracks = mService?.tracks ?: emptyList()
                                    mQueueCurrent = mService?.currentIndex ?: -1
                                }, modifier = Modifier.size(44.dp)) {
                                    Text("↓", color = Color(0xFFA1A1AA), fontSize = 14.sp)
                                }
                            }
                            TextButton(onClick = {
                                mService?.removeQueueItem(index)
                                mQueueTracks = mService?.tracks ?: emptyList()
                                mQueueCurrent = mService?.currentIndex ?: -1
                            }, modifier = Modifier.size(44.dp)) {
                                Text("×", color = Color(0xFFFCA5A5), fontSize = 15.sp)
                            }
                            Text(
                                text = MusicLibrary.formatDuration(track.durationMs),
                                color = Color(0xFFA1A1AA),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

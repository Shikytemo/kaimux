package com.termux.app.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import com.termux.R
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full now-playing surface in Jetpack Compose, Kaii's Stitch monochrome glass
 * design: source header, square glass artwork, white transport, utility row,
 * and a synced-lyrics glass card below. Playback stays in MusicPlayerService.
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
    private var mPlaying by mutableStateOf(false)
    private var mShuffle by mutableStateOf(false)
    private var mRepeat by mutableStateOf(MusicPlayerService.REPEAT_OFF)
    private var mDurationMs by mutableStateOf(0)
    private var mPositionMs by mutableStateOf(0)
    private var mSeekValue by mutableStateOf(0f)
    private var mLyricsOpen by mutableStateOf(true)
    private var mSourceLine by mutableStateOf("")
    private var mResumeHint by mutableStateOf("")
    private var mShowOptions by mutableStateOf(false)
    private var mShowAddPlaylist by mutableStateOf(false)
    private var mPlaylistTick by mutableStateOf(0)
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
    private var mShowLyricsSheet by mutableStateOf(false)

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
            updateLyricsLine()
            mHandler.postDelayed(this, 250L)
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
        BlurFocus.enter(this)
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

    private fun providerLabel(provider: String?): String = when (provider) {
        MusicProviders.SOUNDCLOUD -> "SoundCloud"
        MusicProviders.MONOCHROME -> "Monochrome"
        MusicProviders.NAVIDROME -> "Navidrome"
        MusicProviders.RADIO -> "Radio"
        MusicProviders.JIOSAAVN -> "JioSaavn"
        MusicProviders.AUDIUS -> "Audius"
        MusicProviders.OPENVERSE -> "Openverse"
        MusicProviders.KAIMUX -> "Kaimux"
        else -> "Perangkat ini"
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
        mSourceLine = when {
            !TextUtils.isEmpty(album) -> album
            else -> providerLabel(track.provider)
        }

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
        // restored session after the app closed / process was killed: tell the
        // listener which minute play will continue from
        val savedAt = if (!service.isPrepared && !service.isPlaying) service.position else 0
        mResumeHint = if (savedAt > 3000) {
            "Lanjut dari " + MusicLibrary.formatDuration(savedAt.toLong())
        } else ""
        updateProgress()

        if (track.stableKey() != mArtworkKey) {
            mArtworkKey = track.stableKey()
            mCover = null
            val expected = mArtworkKey
            ArtworkLoader.load(this, track) { bitmap ->
                if (bitmap == null || expected != mArtworkKey) return@load
                mCover = bitmap
            }
        }

        if (track.stableKey() != mLyricsKey) {
            mActiveLine = -1
            mLyricsLines = emptyList()
            loadLyrics(track, false)
        }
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
            applyLyricsResult(result)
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
        if (!mLyricsSynced || mLyricsLines.isEmpty()) return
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
        Kaimux2026.init(this)
        MaterialTheme(
            colorScheme = Kaimux2026.ColorScheme,
            typography = Kaimux2026.Typography
        ) {
            val onSurface = Color(0xFFF4F0EF)
            val variant = Color(0xFFC4C7C7)
            val outlineVariant = Color(0xFF353434)
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                KaimuxWallpaperLayer()
                // monochrome ambient glow: top-center white, bottom-right secondary
                Box(
                    Modifier.align(Alignment.TopCenter).offset(y = (-96).dp)
                        .size(320.dp).clip(CircleShape)
                        .background(Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.10f), Color.Transparent)))
                )
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 64.dp, y = (-128).dp)
                        .size(256.dp).clip(CircleShape)
                        .background(Brush.radialGradient(
                            listOf(Color(0xFFC9C6C5).copy(alpha = 0.05f), Color.Transparent)))
                )

                // Header, artwork, transport and utility row share one
                // viewport; the artwork shrinks to fit so play/pause/next are
                // always visible without scrolling on 360x640dp phones.
                Column(
                    Modifier.fillMaxSize()
                        .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // header: chevron-down glass, source center, more_vert glass
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassCircle(36.dp, R.drawable.ic_kaimux_collapse,
                            getString(R.string.kaimux_back), 22.dp) { finish() }
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "MEMUTAR DARI DAFTAR PUTAR",
                                color = variant, fontSize = 12.sp, lineHeight = 14.sp,
                                fontFamily = Kaimux2026.Mono, fontWeight = FontWeight.Medium,
                                letterSpacing = 0.5.sp, maxLines = 1
                            )
                            Text(
                                text = mSourceLine.ifEmpty { mArtistLine },
                                color = onSurface, fontSize = 12.sp, lineHeight = 16.sp,
                                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        GlassCircle(36.dp, R.drawable.ic_kaimux_more, "Opsi lagu", 20.dp) {
                            mShowOptions = true
                        }
                    }

                    // artwork square, glass radius 24, sized to the space
                    // left after the fixed controls below it.
                    BoxWithConstraints(
                        Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        val artSize = min(maxWidth.value, maxHeight.value).coerceAtLeast(96f).dp
                        Box(
                            Modifier.size(artSize)
                                .glassSurface(RoundedCornerShape(24.dp), 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val bitmap = mCover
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
                                    tint = variant,
                                    modifier = Modifier.size(72.dp)
                                )
                            }
                        }
                    }

                    // title / artist / favorite
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = mTitle, color = onSurface, fontSize = 22.sp,
                                lineHeight = 28.sp, fontFamily = Kaimux2026.Sans,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.3).sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = mArtistLine, color = variant, fontSize = 14.sp,
                                lineHeight = 20.sp, fontFamily = Kaimux2026.Sans,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp)
                                    .clickable(role = Role.Button) {
                                        val artist = mService?.currentTrack
                                            ?.displayArtist().orEmpty()
                                        ArtistProfileActivity.open(
                                            this@MusicPlayerActivity, artist)
                                    }
                            )
                            if (mResumeHint.isNotEmpty()) {
                                Text(
                                    text = mResumeHint, color = variant, fontSize = 11.sp,
                                    lineHeight = 15.sp, fontFamily = Kaimux2026.Mono,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                        mLoveTick
                        val track = mService?.currentTrack
                        val loved = track != null &&
                            MusicFavorites.isLoved(this@MusicPlayerActivity, track)
                        GlassCircle(
                            40.dp,
                            if (loved) R.drawable.ic_kaimux_heart_filled
                            else R.drawable.ic_kaimux_heart,
                            getString(if (loved) R.string.kaimux_music_unlove
                                else R.string.kaimux_music_love),
                            22.dp,
                            tint = if (loved) Color.White else variant
                        ) {
                            if (track != null) {
                                MusicFavorites.toggle(this@MusicPlayerActivity, track)
                                mLoveTick++
                            }
                        }
                    }

                    // progress: 6dp rounded, white fill, scrub seeks
                    val live = mDurationMs <= 0
                    Column(Modifier.fillMaxWidth()) {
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
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = outlineVariant
                                ),
                                thumb = {
                                    Box(Modifier.size(14.dp).clip(CircleShape)
                                        .background(Color.White))
                                },
                                track = { state ->
                                    val fraction = if (state.valueRange.endInclusive > 0f) {
                                        (state.value / state.valueRange.endInclusive)
                                            .coerceIn(0f, 1f)
                                    } else 0f
                                    Box(
                                        Modifier.fillMaxWidth().height(6.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(outlineVariant)
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth(fraction).height(6.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color.White)
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Box(
                                Modifier.fillMaxWidth().height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(outlineVariant)
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = MusicLibrary.formatDuration(
                                    (if (mUserSeeking) mSeekValue.roundToInt()
                                    else mPositionMs).toLong()
                                ),
                                color = variant, fontSize = 12.sp, lineHeight = 14.sp,
                                fontFamily = Kaimux2026.Mono
                            )
                            Text(
                                text = if (live) getString(R.string.kaimux_music_live)
                                    else MusicLibrary.formatDuration(mDurationMs.toLong()),
                                color = variant, fontSize = 12.sp, lineHeight = 14.sp,
                                fontFamily = Kaimux2026.Mono
                            )
                        }
                    }

                    TransportRow()

                    if (mLastError.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x33FFB4AB))
                                .border(1.dp, Color(0x66FFB4AB), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = mLastError, color = Color(0xFFFFB4AB),
                                fontSize = 12.sp, modifier = Modifier.weight(1f)
                            )
                            if (MusicProviders.MONOCHROME.equals(
                                    mService?.currentTrack?.provider)) {
                                TextButton(onClick = {
                                    mMonochromeCheck.launch(Intent(
                                        this@MusicPlayerActivity,
                                        MonochromeCheckActivity::class.java))
                                }) {
                                    Text(getString(R.string.kaimux_music_renew_session),
                                        color = onSurface, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // utility row: real format/provider left, share + queue right
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_kaimux_device),
                            contentDescription = null, tint = variant,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = mFormatBadge.ifEmpty {
                                providerLabel(mService?.currentTrack?.provider)
                            },
                            color = variant, fontSize = 12.sp, lineHeight = 14.sp,
                            fontFamily = Kaimux2026.Mono,
                            modifier = Modifier.padding(start = 4.dp).weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        IconButton(onClick = { mShowLyricsSheet = true },
                            modifier = Modifier.size(40.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_kaimux_lyrics),
                                contentDescription = getString(R.string.kaimux_music_lyrics_title),
                                tint = variant, modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = { shareTrack() }, modifier = Modifier.size(40.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_kaimux_share),
                                contentDescription = getString(R.string.kaimux_music_share),
                                tint = variant, modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        IconButton(onClick = { showQueue() }, modifier = Modifier.size(40.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_kaimux_queue),
                                contentDescription = getString(R.string.kaimux_music_queue),
                                tint = variant, modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            if (mShowOptions) OptionsSheet()
            if (mShowAddPlaylist) AddToPlaylistDialog()
            if (mShowQueue) QueueSheet()
            if (mShowSleepSheet) SleepTimerSheet()
            if (mShowAudioLab) AudioLabSheet()
            if (mShowLyricsSheet) LyricsSheet()
            if (mShowLyricCard) LyricCardDialog()
        }
    }

    @Composable
    private fun GlassCircle(
        size: androidx.compose.ui.unit.Dp, icon: Int, description: String,
        iconSize: androidx.compose.ui.unit.Dp,
        tint: Color = Color(0xFFF4F0EF), onClick: () -> Unit
    ) {
        Box(
            Modifier.size(size).glassSurface(CircleShape, size / 2).clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(icon), contentDescription = description,
                tint = tint, modifier = Modifier.size(iconSize))
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun OptionsSheet() {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val track = mService?.currentTrack
        val speedLabel = when {
            mPlaybackSpeed < 0.9f -> "0.75x"
            mPlaybackSpeed < 1.1f -> "1x"
            mPlaybackSpeed < 1.4f -> "1.25x"
            else -> "1.5x"
        }
        ModalBottomSheet(
            onDismissRequest = { mShowOptions = false },
            sheetState = sheetState,
            containerColor = Color(0xFF141313)
        ) {
            BlurBehindWindow()
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = mTitle, color = Color(0xFFF4F0EF), fontSize = 16.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                OptionRow("AudioLab / FX",
                    if (MusicAudioFx.isEnabled(this@MusicPlayerActivity)) "Aktif" else "") {
                    mShowOptions = false; mShowAudioLab = true
                }
                OptionRow("Sleep timer",
                    if (mSleepRemainingMs > 0L)
                        MusicLibrary.formatDuration(mSleepRemainingMs) else "") {
                    mShowOptions = false; mShowSleepSheet = true
                }
                OptionRow("Kecepatan putar", speedLabel) { mService?.cyclePlaybackSpeed() }
                OptionRow(getString(R.string.kaimux_music_download), "") {
                    mShowOptions = false
                    if (track != null) MusicDownloads.download(this@MusicPlayerActivity, track)
                }
                if (mLyricsLines.isNotEmpty()) {
                    OptionRow(if (mTranslatingLyrics) "Menerjemah…" else "Terjemah lirik", "") {
                        mShowOptions = false; translateLyrics()
                    }
                    OptionRow("Kartu lirik", "") {
                        mShowOptions = false; mShowLyricCard = true
                    }
                }
                OptionRow("Tambah ke Playlist",
                    if (track != null) "pilih atau buat baru" else "") {
                    mShowOptions = false
                    if (track != null) mShowAddPlaylist = true
                }
                OptionRow(getString(R.string.kaimux_music_queue), "") {
                    mShowOptions = false; showQueue()
                }
                OptionRow(getString(R.string.kaimux_music_share), "") {
                    mShowOptions = false; shareTrack()
                }
            }
        }
    }

    @Composable
    private fun AddToPlaylistDialog() {
        mPlaylistTick
        val track = mService?.currentTrack
        val playlists = MusicPlaylists.all(this@MusicPlayerActivity)
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { mShowAddPlaylist = false },
            containerColor = Color(0xFF1B1A1A),
            title = {
                Column {
                    Text("TAMBAH KE PLAYLIST", color = Color(0xFFA1A1AA), fontSize = 11.sp,
                        fontFamily = Kaimux2026.Mono)
                    Text(mTitle, color = Color(0xFFF4F0EF), fontSize = 15.sp,
                        fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            text = {
                if (track == null) {
                    Text("Belum ada lagu yang diputar.", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                } else {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        if (playlists.isEmpty()) {
                            Text(
                                "Belum ada playlist. Buat yang pertama di kolom bawah.",
                                color = Color(0xFFA1A1AA), fontSize = 12.sp,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        playlists.forEach { pl ->
                            val inPlaylist = pl.tracks.any { it.stableKey() == track.stableKey() }
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button) {
                                        if (inPlaylist) {
                                            MusicPlaylists.removeTrack(this@MusicPlayerActivity, pl.id, track.stableKey())
                                            Toast.makeText(this@MusicPlayerActivity, "Dihapus dari ${pl.name}", Toast.LENGTH_SHORT).show()
                                        } else {
                                            MusicPlaylists.addTrack(this@MusicPlayerActivity, pl.id, track)
                                            Toast.makeText(this@MusicPlayerActivity, "Ditambahkan ke ${pl.name}", Toast.LENGTH_SHORT).show()
                                        }
                                        mPlaylistTick++
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painterResource(
                                        if (inPlaylist) R.drawable.ic_kaimux_check_circle
                                        else R.drawable.ic_kaimux_add_circle
                                    ),
                                    contentDescription = if (inPlaylist) "Hapus dari ${pl.name}" else "Tambah ke ${pl.name}",
                                    tint = if (inPlaylist) Color(0xFFF4F0EF) else Color(0xFFA1A1AA),
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(pl.name, color = Color(0xFFF4F0EF), fontSize = 14.sp,
                                        fontFamily = Kaimux2026.Sans)
                                    Text(
                                        if (inPlaylist) "Sudah ada \u00b7 tap untuk hapus" else "${pl.tracks.size} lagu \u00b7 tap untuk tambah",
                                        color = Color(0xFFA1A1AA), fontSize = 11.sp
                                    )
                                }
                            }
                        }
                        Text("BUAT PLAYLIST BARU", color = Color(0xFFA1A1AA), fontSize = 11.sp,
                            fontFamily = Kaimux2026.Mono,
                            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                        OutlinedTextField(
                            value = newName, onValueChange = { newName = it },
                            label = { Text("Nama playlist") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(
                            onClick = {
                                val pl = MusicPlaylists.create(this@MusicPlayerActivity, newName)
                                MusicPlaylists.addTrack(this@MusicPlayerActivity, pl.id, track)
                                newName = ""
                                mPlaylistTick++
                                Toast.makeText(this@MusicPlayerActivity, "Ditambahkan ke ${pl.name}", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            Text("+ Buat & Tambahkan", color = Color(0xFFD0BCFF), fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mShowAddPlaylist = false }) {
                    Text("Selesai", color = Color(0xFFF4F0EF))
                }
            }
        )
    }

    @Composable
    private fun OptionRow(label: String, value: String, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = Color(0xFFF4F0EF), fontSize = 15.sp,
                fontFamily = Kaimux2026.Sans, modifier = Modifier.weight(1f))
            if (value.isNotEmpty()) {
                Text(value, color = Color(0xFFC4C7C7), fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono)
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AudioLabSheet() {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { mShowAudioLab = false },
            sheetState = sheetState,
            containerColor = Kaimux2026.Surface
        ) {
            BlurBehindWindow()
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp)
            ) {
                AudioLabPanel(mService, mFxTick) { mFxTick++ }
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
            containerColor = Kaimux2026.Surface,
            title = { Text("Kartu Lirik", color = Kaimux2026.TextMain) },
            text = {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF2B2A2A), Color(0xFF0E0E0E))))
                        .padding(18.dp)
                ) {
                    Text(sampleLines, color = Kaimux2026.TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp)
                    Spacer(Modifier.height(14.dp))
                    Text("$mTitle — $mArtistLine", color = Color(0xFFC4C7C7), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    mShowLyricCard = false
                    shareLyricCardBitmap(sampleLines)
                }) { Text("Bagikan Gambar", color = Kaimux2026.TextMain) }
            },
            dismissButton = {
                TextButton(onClick = { mShowLyricCard = false }) { Text("Tutup", color = Color(0xFFC4C7C7)) }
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
                intArrayOf(android.graphics.Color.rgb(43, 42, 42), android.graphics.Color.rgb(14, 14, 14)),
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
            containerColor = Kaimux2026.Surface
        ) {
            BlurBehindWindow()
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                Text(
                    text = "Sleep Timer",
                    color = Kaimux2026.TextMain,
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
                        Text(label, color = Kaimux2026.TextMain, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    @Composable
    private fun TransportRow() {
        val variant = Color(0xFFC4C7C7)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { mService?.toggleShuffle() },
                    modifier = Modifier.size(40.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_shuffle),
                        contentDescription = getString(R.string.kaimux_music_shuffle),
                        tint = if (mShuffle) Color.White else variant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (mShuffle) Box(Modifier.size(4.dp).clip(CircleShape)
                    .background(Color.White))
            }
            IconButton(onClick = { mService?.playPrevious() },
                modifier = Modifier.size(40.dp)) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_prev),
                    contentDescription = getString(R.string.kaimux_music_previous),
                    tint = Color(0xFFF4F0EF), modifier = Modifier.size(28.dp)
                )
            }
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(Color.White)
                    .clickable { mService?.toggle() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(
                        if (mPlaying) R.drawable.ic_kaimux_pause else R.drawable.ic_kaimux_play
                    ),
                    contentDescription = getString(
                        if (mPlaying) R.string.kaimux_music_pause
                        else R.string.kaimux_music_play
                    ),
                    tint = Color(0xFF141313), modifier = Modifier.size(28.dp)
                )
            }
            IconButton(onClick = { mService?.playNext(true) },
                modifier = Modifier.size(40.dp)) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_next),
                    contentDescription = getString(R.string.kaimux_music_next),
                    tint = Color(0xFFF4F0EF), modifier = Modifier.size(28.dp)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { mService?.cycleRepeat() },
                    modifier = Modifier.size(40.dp)) {
                    Icon(
                        painterResource(
                            if (mRepeat == MusicPlayerService.REPEAT_ONE)
                                R.drawable.ic_kaimux_repeat_one
                            else R.drawable.ic_kaimux_repeat
                        ),
                        contentDescription = getString(
                            when (mRepeat) {
                                MusicPlayerService.REPEAT_ONE ->
                                    R.string.kaimux_music_repeat_one
                                MusicPlayerService.REPEAT_ALL ->
                                    R.string.kaimux_music_repeat_all
                                else -> R.string.kaimux_music_repeat_off
                            }
                        ),
                        tint = if (mRepeat == MusicPlayerService.REPEAT_OFF) variant
                            else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (mRepeat != MusicPlayerService.REPEAT_OFF) Box(
                    Modifier.size(4.dp).clip(CircleShape).background(Color.White))
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LyricsSheet() {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { mShowLyricsSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF141313)
        ) {
            BlurBehindWindow()
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 24.dp)
            ) {
                LyricsPanel()
            }
        }
    }

    @Composable
    private fun LyricsPanel() {
        val onSurface = Color(0xFFF4F0EF)
        val variant = Color(0xFFC4C7C7)
        Column(
            Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(24.dp), 24.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = getString(R.string.kaimux_music_lyrics_title),
                    color = onSurface, fontSize = 16.sp, lineHeight = 22.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (mLyricsLines.isNotEmpty() && mLyricsSynced) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF201F1F))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("Sinkron", color = variant, fontSize = 12.sp,
                            lineHeight = 14.sp, fontFamily = Kaimux2026.Mono)
                    }
                } else if (mLyricsLines.isNotEmpty()) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF201F1F))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            getString(R.string.kaimux_music_lyrics_unsynced),
                            color = variant, fontSize = 12.sp, lineHeight = 14.sp,
                            fontFamily = Kaimux2026.Mono
                        )
                    }
                }
            }

            val status = mLyricsStatus
            if (status != null || mLyricsLines.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = status ?: getString(R.string.kaimux_music_lyrics_loading),
                        color = variant, fontSize = 14.sp, lineHeight = 20.sp,
                        fontFamily = Kaimux2026.Sans, textAlign = TextAlign.Center
                    )
                    if (mLyricsRetry) {
                        TextButton(
                            onClick = {
                                val track = mService?.currentTrack
                                if (track != null) loadLyrics(track, true)
                            },
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text(getString(R.string.kaimux_music_retry), color = Color.White)
                        }
                    }
                }
            } else {
                val listState = rememberLazyListState()
                val active = mActiveLine
                LaunchedEffect(active, mLyricsLines) {
                    if (!mLyricsSynced || active < 0) return@LaunchedEffect
                    if (SystemClock.uptimeMillis() < mLyricsHoldUntil) return@LaunchedEffect
                    listState.animateScrollToItem(active.coerceAtLeast(0))
                }
                LaunchedEffect(listState.isScrollInProgress) {
                    if (listState.isScrollInProgress) {
                        mLyricsHoldUntil = SystemClock.uptimeMillis() + 4000L
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(mLyricsLines) { index, line ->
                        val isActive = mLyricsSynced && index == active
                        val empty = line.text.isNullOrEmpty()
                        val translated = mTranslatedLyrics.getOrNull(index)
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = mLyricsSynced && line.timeMs >= 0) {
                                    mLyricsHoldUntil = SystemClock.uptimeMillis() + 4000L
                                    mActiveLine = -1
                                    mService?.seekTo(line.timeMs.toInt())
                                }
                        ) {
                            Text(
                                text = if (empty) " " else line.text,
                                color = if (isActive) Color.White else variant,
                                fontSize = if (empty) 6.sp else if (isActive) 22.sp else 16.sp,
                                lineHeight = if (isActive) 28.sp else 22.sp,
                                fontFamily = Kaimux2026.Sans,
                                fontWeight = if (isActive) FontWeight.SemiBold
                                    else FontWeight.Normal
                            )
                            if (!empty && !translated.isNullOrBlank()) {
                                Text(
                                    text = translated,
                                    color = variant.copy(alpha = if (isActive) 0.95f else 0.65f),
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Sans,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }
                }
                val source = mLyricsSource
                if (source != null && !mLyricsSynced) {
                    Text(source, color = variant, fontSize = 11.sp,
                        fontFamily = Kaimux2026.Mono)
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
            containerColor = Kaimux2026.Surface
        ) {
            BlurBehindWindow()
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = resources.getQuantityString(
                            R.plurals.kaimux_music_queue_title, mQueueTracks.size, IdFormat.number(mQueueTracks.size.toLong())
                        ),
                        color = Kaimux2026.TextMain,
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
                            Text("Bersihkan", color = Color(0xFFC4C7C7), fontSize = 12.sp)
                        }
                    }
                }
                if (mQueueTracks.isEmpty()) {
                    Text(
                        text = getString(R.string.kaimux_music_queue_empty),
                        color = Color(0xFFC4C7C7),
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
                                    .background(Color(0xFF201F1F)),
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
                                        tint = Color(0xFF8E9192),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(
                                    text = track.displayTitle(),
                                    color = Kaimux2026.TextMain,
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
                                    color = Color(0xFFC4C7C7),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isCurrent) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_equalizer),
                                    contentDescription = null,
                                    tint = Kaimux2026.TextMain,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            if (index > 0) {
                                TextButton(onClick = {
                                    mService?.moveQueueItem(index, index - 1)
                                    mQueueTracks = mService?.tracks ?: emptyList()
                                    mQueueCurrent = mService?.currentIndex ?: -1
                                }, modifier = Modifier.size(44.dp)) {
                                    Text("↑", color = Color(0xFFC4C7C7), fontSize = 14.sp)
                                }
                            }
                            if (index < mQueueTracks.size - 1) {
                                TextButton(onClick = {
                                    mService?.moveQueueItem(index, index + 1)
                                    mQueueTracks = mService?.tracks ?: emptyList()
                                    mQueueCurrent = mService?.currentIndex ?: -1
                                }, modifier = Modifier.size(44.dp)) {
                                    Text("↓", color = Color(0xFFC4C7C7), fontSize = 14.sp)
                                }
                            }
                            TextButton(onClick = {
                                mService?.removeQueueItem(index)
                                mQueueTracks = mService?.tracks ?: emptyList()
                                mQueueCurrent = mService?.currentIndex ?: -1
                            }, modifier = Modifier.size(44.dp)) {
                                Text("×", color = Color(0xFFFFB4AB), fontSize = 15.sp)
                            }
                            Text(
                                text = MusicLibrary.formatDuration(track.durationMs),
                                color = Color(0xFFC4C7C7),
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

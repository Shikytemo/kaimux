package com.termux.app.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import java.util.concurrent.Executors

/**
 * Profil Artis (Stitch design, Kaii 2026-12-18). Real catalog data only:
 * popular tracks are this artist's tracks from the merged
 * Monochrome+SoundCloud search, similar songs/artists come from the
 * radio/related graph. No verified badge or monthly listeners are shown
 * because the catalog does not provide them.
 */
class ArtistProfileActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ARTIST = "com.termux.app.home.EXTRA_ARTIST"
        fun open(context: Context, artist: String) {
            if (artist.isBlank()) return
            context.startActivity(Intent(context, ArtistProfileActivity::class.java)
                .putExtra(EXTRA_ARTIST, artist))
        }
    }

    private val mExecutor = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private var mArtist by mutableStateOf("")
    private var mLoading by mutableStateOf(true)
    private var mError by mutableStateOf<String?>(null)
    private var mPopular by mutableStateOf<List<Track>>(emptyList())
    private var mSimilarSongs by mutableStateOf<List<Track>>(emptyList())
    private var mSimilarArtists by mutableStateOf<List<Pair<String, Track>>>(emptyList())
    private var mFollowing by mutableStateOf(false)
    private var mQueuedKeys by mutableStateOf<Set<String>>(emptySet())
    private var mMoreOpen by mutableStateOf(false)
    private var mService: MusicPlayerService? = null
    @Volatile private var mDestroyed = false

    private val mConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (mDestroyed || isFinishing || isDestroyed) return
            mService = (binder as? MusicPlayerService.LocalBinder)?.service
            refreshQueue()
        }
        override fun onServiceDisconnected(name: ComponentName?) { mService = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mArtist = intent?.getStringExtra(EXTRA_ARTIST).orEmpty()
        mFollowing = isFollowing(mArtist)
        bindService(Intent(this, MusicPlayerService::class.java),
            mConnection, Context.BIND_AUTO_CREATE)
        setContent { Screen() }
        BlurFocus.enter(this)
        load()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
        if (artist.isNotEmpty() && artist != mArtist) {
            mArtist = artist
            mFollowing = isFollowing(artist)
            load()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshQueue()
    }

    override fun onDestroy() {
        mDestroyed = true
        mMain.removeCallbacksAndMessages(null)
        mExecutor.shutdownNow()
        runCatching { unbindService(mConnection) }
        super.onDestroy()
    }

    private fun followPrefs() = getSharedPreferences("kaimux_artist_follows", MODE_PRIVATE)

    private fun isFollowing(artist: String): Boolean =
        followPrefs().getStringSet("artists", emptySet())
            ?.contains(artist.lowercase()) == true

    private fun toggleFollow() {
        val set = HashSet(followPrefs().getStringSet("artists", emptySet()) ?: emptySet())
        val key = mArtist.lowercase()
        if (set.contains(key)) set.remove(key) else set.add(key)
        followPrefs().edit().putStringSet("artists", set).apply()
        mFollowing = set.contains(key)
    }

    private fun refreshQueue() {
        mQueuedKeys = mService?.tracks?.map { it.stableKey() }?.toSet() ?: emptySet()
    }

    private fun load() {
        if (mDestroyed || isFinishing || isDestroyed || mExecutor.isShutdown) return
        mLoading = true
        mError = null
        val artist = mArtist
        try {
            mExecutor.execute {
                try {
                val provider = UnifiedMusicProvider()
                val results = provider.mergedSearch(applicationContext, artist)
                val needle = MusicVibe.normalize(artist)
                val seenTitles = HashSet<String>()
                val popular = results.filter {
                    val a = MusicVibe.normalize(it.displayArtist())
                    if (needle.isEmpty() || a.isEmpty()) return@filter false
                    a == needle || a.startsWith("$needle ") || a.startsWith(needle)
                        || a.contains(" $needle ")
                }.filter { seenTitles.add(MusicVibe.normalize(it.displayTitle())) }
                    .take(60)
                val seed = popular.firstOrNull() ?: results.firstOrNull()
                val similar = if (seed != null) {
                    runCatching {
                        provider.radio(applicationContext, seed,
                            popular.map { it.stableKey() }.toSet(), artist)
                    }.getOrDefault(emptyList())
                } else emptyList()
                val similarSongs = similar
                    .filter { MusicVibe.normalize(it.displayArtist()) != needle }
                    .take(8)
                val seen = HashSet<String>()
                val similarArtists = ArrayList<Pair<String, Track>>()
                for (track in similarSongs + results) {
                    val name = track.displayArtist()
                    val key = MusicVibe.normalize(name)
                    if (name.isEmpty() || key == needle || !seen.add(key)) continue
                    similarArtists.add(name to track)
                    if (similarArtists.size >= 6) break
                }
                mMain.post {
                    if (mDestroyed || isFinishing || isDestroyed) return@post
                    if (artist != mArtist) return@post
                    mPopular = popular
                    mSimilarSongs = similarSongs
                    mSimilarArtists = similarArtists
                    mLoading = false
                    if (popular.isEmpty()) {
                        mError = "Tidak ada lagu $artist di katalog."
                    }
                }
                } catch (e: Exception) {
                    mMain.post {
                        if (mDestroyed || isFinishing || isDestroyed) return@post
                        if (artist != mArtist) return@post
                        mLoading = false
                        mError = "Katalog tidak bisa dimuat. Coba lagi."
                    }
                }
            }
        } catch (_: Exception) {
            mLoading = false
        }
    }

    private fun play(queue: List<Track>, index: Int) {
        if (queue.isEmpty()) return
        val tapped = queue.getOrNull(index) ?: return
        if (MusicProviders.MONOCHROME.equals(tapped.provider)
            && MusicProviders.monochromeSession(this).isEmpty()) {
            Toast.makeText(this,
                "Sesi Monochrome perlu dicek dulu di Musik", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MusicActivity::class.java))
            return
        }
        MusicPlayerService.playQueue(this, queue, index, mArtist)
        startActivity(Intent(this, MusicPlayerActivity::class.java))
    }

    private fun toggleQueue(track: Track) {
        val service = mService
        if (service == null) {
            Toast.makeText(this, "Player belum siap", Toast.LENGTH_SHORT).show()
            return
        }
        val key = track.stableKey()
        if (mQueuedKeys.contains(key)) {
            val idx = service.tracks.indexOfFirst { it.stableKey() == key }
            if (idx >= 0 && idx == service.currentIndex) {
                Toast.makeText(this, "Lagu ini sedang diputar", Toast.LENGTH_SHORT).show()
                return
            }
            if (idx >= 0) service.removeQueueItem(idx)
            Toast.makeText(this, "Dihapus dari antrean", Toast.LENGTH_SHORT).show()
        } else {
            service.addToQueue(track)
            Toast.makeText(this, "Ditambahkan ke antrean", Toast.LENGTH_SHORT).show()
        }
        refreshQueue()
    }

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    @Composable
    private fun Screen() {
        MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    Modifier.fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header: back, ARTIS, more_vert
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
                        Text("ARTIS", color = textDim, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono,
                            modifier = Modifier.weight(1f).padding(start = 12.dp))
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .glassSurface(CircleShape, cornerRadius = 999.dp)
                                .clickable(role = Role.Button) { mMoreOpen = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_more_vert),
                                contentDescription = "Opsi artis", tint = textMain,
                                modifier = Modifier.size(16.dp))
                        }
                    }

                    // Identity: real avatar from the artist's catalog art
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val cover = mPopular.firstOrNull()
                        if (cover != null) {
                            TrackArt(cover, Modifier.size(88.dp), CircleShape, 32.dp)
                        } else {
                            Box(
                                Modifier.size(88.dp).clip(CircleShape)
                                    .glassSurface(CircleShape, cornerRadius = 999.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(mArtist.trim().firstOrNull()?.uppercase() ?: "?",
                                    color = textMain, fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(mArtist, color = textMain, fontSize = 28.sp, lineHeight = 34.sp,
                                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                when {
                                    mLoading -> "Memuat katalog…"
                                    mPopular.isEmpty() -> "Belum ada lagu di katalog"
                                    else -> "${mPopular.size} lagu di katalog"
                                },
                                color = textDim, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                modifier = Modifier.padding(top = 4.dp))
                        }
                    }

                    // Actions: Putar, Ikuti/Mengikuti, shuffle
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(role = Role.Button) { play(mPopular, 0) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_play),
                                contentDescription = null, tint = Color(0xFF141313),
                                modifier = Modifier.size(16.dp))
                            Text("Putar", color = Color(0xFF141313), fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 6.dp))
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .then(
                                    if (mFollowing) Modifier.background(Color(0xFF2B2A2A))
                                    else Modifier.glassSurface(
                                        RoundedCornerShape(999.dp), cornerRadius = 999.dp))
                                .clickable(role = Role.Button) { toggleFollow() }
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text(if (mFollowing) "Mengikuti" else "Ikuti",
                                color = textMain, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .glassSurface(CircleShape, cornerRadius = 999.dp)
                                .clickable(role = Role.Button) {
                                    if (mPopular.isNotEmpty()) {
                                        play(mPopular.shuffled(), 0)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_shuffle),
                                contentDescription = "Putar acak lagu artis", tint = textMain,
                                modifier = Modifier.size(18.dp))
                        }
                    }

                    if (mLoading) {
                        Text("Memuat lagu $mArtist…", color = textDim, fontSize = 14.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                    mError?.let { error ->
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(16.dp)
                        ) {
                            Text(error, color = textMain, fontSize = 14.sp)
                            Text("Coba lagi", color = Color.White, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 8.dp)
                                    .clickable(role = Role.Button) { load() })
                        }
                    }

                    if (mPopular.isNotEmpty()) {
                        SectionLabel("Semua Lagu")
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            mPopular.forEachIndexed { index, track ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) { play(mPopular, index) }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${index + 1}", color = textDim, fontSize = 12.sp,
                                        fontFamily = Kaimux2026.Mono,
                                        modifier = Modifier.width(24.dp))
                                    TrackArt(track, Modifier.size(48.dp),
                                        RoundedCornerShape(12.dp))
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(track.displayTitle(), color = textMain,
                                            fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            track.displayAlbum().ifEmpty {
                                                if (MusicProviders.MONOCHROME.equals(track.provider))
                                                    "Monochrome" else "SoundCloud"
                                            },
                                            color = textDim, fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                                    }
                                    Text(MusicLibrary.formatDuration(track.durationMs),
                                        color = textDim, fontSize = 12.sp,
                                        fontFamily = Kaimux2026.Mono)
                                }
                            }
                        }
                    }

                    if (mSimilarArtists.isNotEmpty()) {
                        SectionLabel("Saran Artis Serupa")
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            mSimilarArtists.forEach { (name, track) ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            open(this@ArtistProfileActivity, name)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TrackArt(track, Modifier.size(48.dp), CircleShape)
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(name, color = textMain, fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                        Text(track.displayTitle(), color = textDim,
                                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text("›", color = textDim, fontSize = 14.sp)
                                }
                            }
                        }
                    }

                    if (mSimilarSongs.isNotEmpty()) {
                        SectionLabel("Saran Lagu Serupa")
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            mSimilarSongs.forEachIndexed { index, track ->
                                val queued = mQueuedKeys.contains(track.stableKey())
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            play(mSimilarSongs, index)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TrackArt(track, Modifier.size(48.dp),
                                        RoundedCornerShape(12.dp))
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(track.displayTitle(), color = textMain,
                                            fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(track.displayArtist(), color = textDim,
                                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Box(
                                        Modifier.size(40.dp).clip(CircleShape)
                                            .clickable(role = Role.Button) { toggleQueue(track) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painterResource(
                                                if (queued) R.drawable.ic_kaimux_check_circle
                                                else R.drawable.ic_kaimux_add_circle),
                                            contentDescription = if (queued)
                                                "Hapus dari antrean" else "Tambah ke antrean",
                                            tint = if (queued) Color.White else textDim,
                                            modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (mMoreOpen) {
                AlertDialog(
                    onDismissRequest = { mMoreOpen = false },
                    containerColor = Kaimux2026.Surface,
                    title = { Text(mArtist, color = textMain) },
                    text = {
                        Column {
                            Text("Bagikan artis", color = textMain, fontSize = 15.sp,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT,
                                                "$mArtist di Kaimux")
                                        }
                                        startActivity(Intent.createChooser(share, "Bagikan artis"))
                                    }
                                    .padding(vertical = 12.dp))
                            Text("Salin nama artis", color = textMain, fontSize = 15.sp,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        val cm = getSystemService(Context.CLIPBOARD_SERVICE)
                                            as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("artis", mArtist))
                                        Toast.makeText(this@ArtistProfileActivity,
                                            "Nama artis disalin", Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(vertical = 12.dp))
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { mMoreOpen = false }) {
                            Text("Tutup", color = textDim)
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun SectionLabel(text: String) {
        Text(text, color = textMain, fontSize = 16.sp, fontFamily = Kaimux2026.Sans,
            fontWeight = FontWeight.SemiBold)
    }

    @Composable
    private fun TrackArt(
        track: Track,
        modifier: Modifier,
        shape: RoundedCornerShape,
        iconSize: androidx.compose.ui.unit.Dp = 20.dp
    ) {
        var bitmap by remember(track.stableKey()) {
            mutableStateOf<Bitmap?>(ArtworkLoader.getCached(track))
        }
        LaunchedEffect(track.stableKey()) {
            if (bitmap == null) {
                ArtworkLoader.load(this@ArtistProfileActivity, track) { loaded ->
                    if (loaded != null && !mDestroyed && !isFinishing && !isDestroyed) {
                        bitmap = loaded
                    }
                }
            }
        }
        Box(
            modifier.clip(shape)
                .background(Brush.linearGradient(
                    listOf(Kaimux2026.Hairline, Color(0xFF121214)))),
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(bitmap = bmp.asImageBitmap(), contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(painterResource(R.drawable.ic_kaimux_art_note),
                    contentDescription = null, tint = textDim,
                    modifier = Modifier.size(iconSize))
            }
        }
    }
}

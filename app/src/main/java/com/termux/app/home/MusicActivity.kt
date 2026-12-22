package com.termux.app.home

import androidx.activity.OnBackPressedCallback
import android.Manifest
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
import android.provider.Settings
import android.text.TextUtils
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.R
import org.json.JSONArray
import java.util.ArrayList
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Music home in Jetpack Compose, following Mochy Music's home/search language:
 * black base, greeting header, pinned search bar with recent/popular chips,
 * quick-pick cards, and the song list below. All data/provider/playback logic
 * stays in the existing Java classes (MusicProviders, MusicLibrary,
 * MusicPlayerService, LyricsLoader); this screen only renders and calls them.
 * Mochy Music is GPL-3.0 (https://github.com/realidkroo/Mochy-Music).
 */
class MusicActivity : AppCompatActivity() {

    private companion object {
        const val ACTION_PERMISSION = 0
        const val ACTION_RESCAN = 1
        const val ACTION_NAVIDROME = 2
        const val ACTION_RETRY = 3
        const val ACTION_MONOCHROME = 4
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        // browse/search replies kept per provider+query so reopening Music and
        // retyping a query does not hit the network again within the TTL
        val browseCache = HashMap<String, Pair<Long, List<Track>>>()
    }

    private val mExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mMain = Handler(Looper.getMainLooper())
    private var mService: MusicPlayerService? = null
    private var mBound = false
    private var mLoaded = false
    private var mDenied = false
    private var mLoading by mutableStateOf(false)
    private var mForceRefresh = false
    private var mStateActionMode = ACTION_PERMISSION
    private var mLoadedProvider = ""
    private var mSearchSeq = 0
    private var mPendingQueue: List<Track>? = null
    private var mPendingIndex = 0
    private var mPendingTheme = ""
    private var mPrewarmed = false

    private val mAll = ArrayList<Track>()

    // compose state
    private var mShown by mutableStateOf<List<Track>>(emptyList())
    private var mCardTracks by mutableStateOf<List<Track>>(emptyList())
    private var mSearchValue by mutableStateOf(TextFieldValue(""))
    private var mGreeting by mutableStateOf("")
    private var mProviderId by mutableStateOf(MusicProviders.LOCAL)
    private var mSearchLoading by mutableStateOf(false)
    private var mEmptyHint by mutableStateOf<String?>(null)
    private var mStateVisible by mutableStateOf(false)
    private var mStateTitle by mutableStateOf("")
    private var mStateBody by mutableStateOf("")
    private var mStateActionText by mutableStateOf<String?>(null)
    private var mMiniTrack by mutableStateOf<Track?>(null)
    private var mMiniPlaying by mutableStateOf(false)
    private var mPlaybackTick by mutableStateOf(0)
    private var mRecentChips by mutableStateOf<List<String>>(emptyList())
    private var mPopularChips by mutableStateOf<List<String>>(emptyList())
    private var mShowSources by mutableStateOf(false)
    private var mSettingsTick by mutableStateOf(0)
    private var mShowNavidrome by mutableStateOf(false)
    private var mLoveTick by mutableStateOf(0)
    private var mCollection by mutableStateOf("")
    private var mUserName by mutableStateOf("")
    private var mNameDraft by mutableStateOf("")
    private var mShowNameDialog by mutableStateOf(false)
    private var mNavUrl by mutableStateOf("")
    private var mNavUser by mutableStateOf("")
    private var mNavPass by mutableStateOf("")
    private var mShowAi by mutableStateOf(false)
    private var mAiKey by mutableStateOf("")
    private var mAiModel by mutableStateOf("")
    private var mAiBaseUrl by mutableStateOf("")
    private var mTastes by mutableStateOf<Set<String>>(emptySet())
    private var mSelectedPlaylist by mutableStateOf<MusicPlaylists.Playlist?>(null)
    private var mAddToPlaylistTrack by mutableStateOf<Track?>(null)
    private var mAddTracksPlaylistId by mutableStateOf<String?>(null)
    private var mRenamePlaylist by mutableStateOf<MusicPlaylists.Playlist?>(null)
    private var mShowNewPlaylist by mutableStateOf(false)
    private var mPlaylistTick by mutableStateOf(0)
    private var mOptionTrack by mutableStateOf<Track?>(null)
    private var mMoreOpen by mutableStateOf(false)
    private var mSourceFilter by mutableStateOf("")
    private var mAvatar by mutableStateOf<Bitmap?>(null)

    private val mRemoteSearch = Runnable { loadRemote(currentQuery()) }

    private val mPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        mDenied = !granted
        loadLibrary()
    }

    private val mMonochromeCheck = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            mLoaded = false
            mLoading = false
            val session = MusicProviders.monochromeSession(this)
            val pending = mPendingQueue
            if (pending != null && pending.isNotEmpty() && session.isNotEmpty()) {
                for (track in pending) {
                    val base = if (track.uri == null) "" else track.uri.split("\\?")[0]
                    track.uri = base + "?s=" + MusicProviders.encode(session)
                }
                val index = mPendingIndex.coerceIn(0, pending.size - 1)
                val theme = mPendingTheme
                mPendingQueue = null
                mPendingTheme = ""
                MusicPlayerService.playQueue(this, pending, index, theme)
                openPlayer()
            }
            loadRemote(currentQuery())
        } else {
            mPendingQueue = null
        }
    }

    private val mListener = MusicPlayerService.Listener {
        refreshMini()
        mPlaybackTick++
    }

    private val mConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            mService = (binder as MusicPlayerService.LocalBinder).service
            mService?.addListener(mListener)
            refreshMini()
            mPlaybackTick++
        }

        override fun onServiceDisconnected(name: ComponentName) {
            mService = null
            refreshMini()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("search", mSearchValue.text)
        outState.putString("collection", mCollection)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            val q = it.getString("search").orEmpty()
            if (q.isNotEmpty()) mSearchValue = TextFieldValue(q)
            mCollection = it.getString("collection").orEmpty()
        }
        mUserName = MusicProviders.profileName(this)
        loadAvatar()
        mGreeting = greetingForHour()
        setContent { MusicScreen() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back peels one layer: collection, then search, then leave.
                when {
                    mMoreOpen -> mMoreOpen = false
                    mCollection.isNotEmpty() -> {
                        mCollection = ""
                        applyFilter(currentQuery())
                    }
                    currentQuery().isNotEmpty() -> clearSearch()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
        BlurFocus.enter(this)
        showState(getString(R.string.kaimux_music_loading), "", false)
        loadLibrary()
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, MusicPlayerService::class.java), mConnection, Context.BIND_AUTO_CREATE)
        mBound = true
        if (!mPrewarmed) {
            mPrewarmed = true
            if (MusicProviders.MONOCHROME.equals(MusicProviders.activeId(this))
                && MusicProviders.monochromeSession(this).isEmpty()
            ) {
                launchMonochromeCheck(true)
            }
        }
    }

    override fun onStop() {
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

    override fun onResume() {
        super.onResume()
        loadAvatar()
        if (mBound) refreshMini()
        // Files may have been deleted from the Music folder while away;
        // re-read the open collection so no stale download stays listed.
        if (mCollection.isNotEmpty()) showCollection()
        val active = MusicProviders.activeId(this)
        if (!active.equals(mLoadedProvider) && !mLoading) {
            mLoaded = false
            loadLibrary()
        } else if (mLoaded && mAll.isEmpty() && !permissionGranted()
            && MusicProviders.LOCAL.equals(active)
        ) {
            loadLibrary()
        }
    }

    override fun onDestroy() {
        mMain.removeCallbacks(mRemoteSearch)
        mExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun loadAvatar() {
        val uriText = getSharedPreferences("kaimux_home", MODE_PRIVATE)
            .getString("portrait_uri", null)
        if (uriText.isNullOrEmpty()) { mAvatar = null; return }
        mExecutor.execute {
            var bmp: Bitmap? = null
            try {
                val uri = Uri.parse(uriText)
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                while (bounds.outWidth / sample > 128 || bounds.outHeight / sample > 128) sample *= 2
                val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                contentResolver.openInputStream(uri)?.use {
                    bmp = android.graphics.BitmapFactory.decodeStream(it, null, opts)
                }
            } catch (ignored: Exception) { }
            val result = bmp
            mMain.post { mAvatar = result }
        }
    }

    // ------------------------------------------------------------ data flow

    private fun permissionGranted(): Boolean = MusicLibrary.hasAudioPermission(this)

    private fun currentQuery(): String = mSearchValue.text

    private fun greetingForHour(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            hour < 5 -> getString(R.string.kaimux_music_greeting_night)
            hour < 12 -> getString(R.string.kaimux_music_greeting_morning)
            hour < 18 -> getString(R.string.kaimux_music_greeting_afternoon)
            else -> getString(R.string.kaimux_music_greeting_evening)
        }
    }

    private fun greetingLine(): String {
        val name = mUserName.trim()
        return if (name.isEmpty()) mGreeting else "$mGreeting, $name"
    }

    private fun saveName() {
        mUserName = MusicProviders.sanitizeProfileName(mNameDraft)
        MusicProviders.saveProfileName(this, mUserName)
        mShowNameDialog = false
    }

    // cached Monochrome tracks carry the session they were parsed with; re-attach
    // the current one (or strip it) so playback never uses an expired token
    private fun rehydrate(tracks: List<Track>): List<Track> {
        val session = MusicProviders.monochromeSession(this)
        for (track in tracks) {
            if (!MusicProviders.MONOCHROME.equals(track.provider)) continue
            val base = if (track.uri == null) "" else track.uri.split("\\?")[0]
            track.uri = if (session.isEmpty()) base
                else base + "?s=" + MusicProviders.encode(session)
        }
        return tracks
    }

    private fun loadLibrary() {
        if (mLoading) return
        mMain.removeCallbacks(mRemoteSearch)
        val providerId = MusicProviders.activeId(this)
        mLoadedProvider = providerId
        mProviderId = providerId
        if (!MusicProviders.LOCAL.equals(providerId)) {
            // Restored search must re-run, not browse under a stale query.
            loadRemote(currentQuery())
            return
        }
        mLoading = true
        mExecutor.execute {
            val tracks = MusicLibrary.load(applicationContext)
            mMain.post { applyLibrary(tracks) }
        }
    }

    private fun loadRemote(query: String) {
        val providerId = MusicProviders.activeId(this)
        val seq = ++mSearchSeq
        val requestQuery = query.trim()
        if (MusicProviders.LOCAL.equals(providerId)) {
            applyFilter(requestQuery)
            return
        }
        val provider = MusicProviders.get(providerId)
        if (!provider.isConfigured(this)) {
            mLoaded = true
            mLoading = false
            mSearchLoading = false
            mAll.clear()
            mShown = emptyList()
            mCardTracks = emptyList()
            mEmptyHint = null
            showState(provider.label(this), getString(R.string.kaimux_music_navidrome_missing), true)
            mStateActionText = getString(R.string.kaimux_music_provider_open_settings)
            mStateActionMode = ACTION_NAVIDROME
            return
        }
        if (requestQuery.isEmpty() && !provider.supportsBrowse()) {
            mLoaded = true
            mLoading = false
            mSearchLoading = false
            mAll.clear()
            mShown = emptyList()
            mCardTracks = emptyList()
            mStateVisible = false
            mEmptyHint = getString(R.string.kaimux_music_search_hint)
            return
        }
        if (requestQuery.isNotEmpty() && requestQuery.length < 2) {
            mLoading = false
            mSearchLoading = false
            mEmptyHint = getString(R.string.kaimux_music_search_min_chars)
            return
        }
        val cacheKey = providerId + "\u0000" + requestQuery
        val force = mForceRefresh
        mForceRefresh = false
        if (!force) {
            val hit = browseCache[cacheKey]
            if (hit != null && System.currentTimeMillis() - hit.first < CACHE_TTL_MS) {
                applyLibrary(rehydrate(hit.second))
                return
            }
        }
        mLoading = true
        mSearchLoading = true
        val keepPrevious = mAll.isNotEmpty() && requestQuery.isNotEmpty()
        // Anti spinner abadi: copy jujur saat lambat, timeout state + retry.
        mMain.postDelayed({
            if (mLoading && seq == mSearchSeq) {
                if (keepPrevious) mEmptyHint = getString(R.string.kaimux_music_loading_slow)
                else showState(getString(R.string.kaimux_music_loading_slow), "", false)
            }
        }, 20000L)
        mMain.postDelayed({
            if (mLoading && seq == mSearchSeq) {
                mSearchSeq++
                mLoading = false
                mSearchLoading = false
                mLoaded = true
                showState(
                    getString(R.string.kaimux_music_catalog_error_title),
                    getString(R.string.kaimux_music_loading_timeout), true
                )
                mStateActionText = getString(R.string.kaimux_music_retry)
                mStateActionMode = ACTION_RETRY
            }
        }, 45000L)
        if (!keepPrevious) {
            showState(getString(R.string.kaimux_music_loading_remote), "", false)
        }
        mExecutor.execute {
            provider.search(applicationContext, requestQuery) { tracks, error ->
                if (!providerId.equals(MusicProviders.activeId(this))
                    || seq != mSearchSeq
                    || !requestQuery.equals(currentQuery().trim())
                ) {
                    return@search
                }
                mMain.post {
                    mLoading = false
                    mSearchLoading = false
                    if (error != null) {
                        if (mAll.isNotEmpty() && requestQuery.isNotEmpty()) {
                            // keep the previous results; show the error above them
                            mEmptyHint = error
                            mStateVisible = false
                            return@post
                        }
                        mLoaded = true
                        mAll.clear()
                        mShown = emptyList()
                        mCardTracks = emptyList()
                        val navidrome = MusicProviders.NAVIDROME.equals(providerId)
                        showState(
                            if (navidrome) provider.label(this)
                            else getString(R.string.kaimux_music_catalog_error_title),
                            error, true
                        )
                        mStateActionText = getString(
                            if (navidrome) R.string.kaimux_music_provider_open_settings
                            else R.string.kaimux_music_retry
                        )
                        mStateActionMode = if (navidrome) ACTION_NAVIDROME else ACTION_RETRY
                    } else {
                        val tracks = tracks ?: ArrayList()
                        browseCache[cacheKey] = System.currentTimeMillis() to ArrayList(tracks)
                        if (browseCache.size > 40) {
                            val oldest = browseCache.minByOrNull { it.value.first }?.key
                            if (oldest != null) browseCache.remove(oldest)
                        }
                        applyLibrary(tracks)
                    }
                }
            }
        }
    }

    private fun applyLibrary(tracks: List<Track>) {
        mLoading = false
        mLoaded = true
        mSearchLoading = false
        mEmptyHint = null
        mAll.clear()
        mAll.addAll(tracks)
        mCardTracks = ArrayList(mAll.subList(0, min(10, mAll.size)))
        applyFilter(currentQuery())
        if (mCollection.isNotEmpty()) showCollection()
        if (mAll.isEmpty() && mCollection.isEmpty()) {
            if (MusicProviders.LOCAL.equals(MusicProviders.activeId(this)) && !permissionGranted()) {
                showState(
                    getString(R.string.kaimux_music_permission_title),
                    getString(R.string.kaimux_music_permission_body), true
                )
                mStateActionText = getString(R.string.kaimux_music_permission_button)
                mStateActionMode = ACTION_PERMISSION
            } else {
                val local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this))
                val radio = MusicProviders.RADIO.equals(MusicProviders.activeId(this))
                showState(
                    getString(R.string.kaimux_music_songs),
                    getString(
                        when {
                            local -> R.string.kaimux_music_empty
                            radio -> R.string.kaimux_music_empty_radio
                            else -> R.string.kaimux_music_empty_remote
                        }
                    ), true
                )
                mStateActionText = getString(
                    if (local) R.string.kaimux_music_rescan else R.string.kaimux_music_retry
                )
                mStateActionMode = if (local) ACTION_RESCAN else ACTION_RETRY
            }
        } else {
            mStateVisible = false
        }
        rebuildChips()
    }

    private fun applyFilter(query: String) {
        val rawQuery = query
        val needle = rawQuery.trim().lowercase(Locale.US)
        val local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this))
        val shown = ArrayList<Track>()
        if (needle.isEmpty()) {
            if (local) {
                val sorted = ArrayList(mAll)
                sorted.sortWith(compareBy(
                    { it.displayTitle().lowercase(Locale.US) },
                    { it.displayArtist().lowercase(Locale.US) }
                ))
                shown.addAll(sorted)
            } else if (mAll.size >= 12) {
                shown.addAll(mAll.subList(10, mAll.size))
            } else {
                shown.addAll(mAll)
            }
        } else {
            val tokens = needle.split("\\s+".toRegex())
            val titleMatches = ArrayList<Track>()
            val otherMatches = ArrayList<Track>()
            for (track in mAll) {
                val title = track.displayTitle().lowercase(Locale.US)
                val artist = track.displayArtist().lowercase(Locale.US)
                val album = track.displayAlbum().lowercase(Locale.US)
                var titleHit = true
                var anyHit = true
                for (token in tokens) {
                    if (!title.contains(token)) titleHit = false
                    if (!title.contains(token) && !artist.contains(token) && !album.contains(token)) {
                        anyHit = false
                    }
                }
                if (titleHit) titleMatches.add(track) else if (anyHit) otherMatches.add(track)
            }
            shown.addAll(titleMatches)
            shown.addAll(otherMatches)
        }
        if (mSourceFilter.isNotEmpty()) {
            shown.retainAll { mSourceFilter.equals(it.provider) }
        }
        mShown = shown
        val searching = needle.isNotEmpty()
        if (searching && shown.isNotEmpty()) {
            mEmptyHint = null
        }
        if (mLoaded && mAll.isEmpty()) return
        if (searching && shown.isEmpty() && mAll.isNotEmpty()) {
            mStateVisible = false
            mEmptyHint = getString(R.string.kaimux_music_no_results_body)
        } else if (mAll.isNotEmpty()) {
            if (!searching) mEmptyHint = if (mSourceFilter.isNotEmpty() && shown.isEmpty())
                "Tidak ada lagu " + sourceFilterLabel() + " di katalog saat ini. Coba cari judul atau artis."
            else null
            mStateVisible = false
        }
    }

    private fun rescan() {
        mForceRefresh = true
        mDenied = false
        mLoading = false
        showState(getString(R.string.kaimux_music_loading), "", false)
        if (MusicProviders.LOCAL.equals(MusicProviders.activeId(this))) {
            loadLibrary()
        } else {
            loadRemote(currentQuery())
        }
    }

    private fun onStateAction() {
        when (mStateActionMode) {
            ACTION_NAVIDROME -> {
                openNavidrome()
                return
            }
            ACTION_RETRY -> {
                rescan()
                return
            }
            ACTION_MONOCHROME -> {
                launchMonochromeCheck(false)
                return
            }
        }
        if (!permissionGranted()) {
            if (mDenied) {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + packageName)
                    )
                )
            } else {
                val permission = if (Build.VERSION.SDK_INT >= 33) {
                    Manifest.permission.READ_MEDIA_AUDIO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
                mPermission.launch(permission)
            }
        } else {
            rescan()
        }
    }

    private fun showState(title: String, body: String, actionVisible: Boolean) {
        mStateVisible = true
        mEmptyHint = null
        mStateTitle = title
        mStateBody = body
        mStateActionText = if (actionVisible) mStateActionText else null
    }

    private fun play(queue: List<Track>, index: Int, keepOrder: Boolean = false) {
        if (queue.isEmpty()) return
        val safe = index.coerceIn(0, queue.size - 1)
        // Search results carry the typed query as their theme: the queue and
        // autoplay radio then stay on that search instead of drifting off it.
        val theme = if (queue === mShown) currentQuery().trim() else ""
        val ordered = if (keepOrder) {
            // Playlists keep their authored order, starting at the tapped row.
            val rotated = ArrayList<Track>(queue.size)
            rotated.addAll(queue.subList(safe, queue.size))
            rotated.addAll(queue.subList(0, safe))
            rotated
        } else {
            // Search/home rows are mixed lanes: queue the same vibe right
            // after the tapped track instead of shuffling in random pop.
            MusicVibe.orderQueue(queue, safe, theme)
        }
        playQueue(ordered, 0, theme)
    }

    private fun playQueue(queue: List<Track>, index: Int, theme: String = "") {
        val tapped = queue.getOrNull(index)
        val queueHasMonochrome = queue.any {
            MusicProviders.MONOCHROME.equals(it.provider)
        }
        if (tapped != null && MusicProviders.MONOCHROME.equals(tapped.provider)) {
            // browsing is public, but Monochrome streams need a session: the check
            // runs invisibly first and only shows its screen if Cloudflare wants a tap
            if (MusicProviders.monochromeSession(this).isEmpty()) {
                mPendingQueue = ArrayList(queue)
                mPendingIndex = index
                mPendingTheme = theme
                launchMonochromeCheck(false)
                return
            }
            val expiresAt = MusicProviders.monochromeSessionExpiresAt(this)
            val now = System.currentTimeMillis() / 1000L
            if (expiresAt > now && expiresAt - now < 30L * 60L) {
                // renew quietly in the background while this song starts on the held session
                launchMonochromeCheck(true)
            }
        }
        if (queueHasMonochrome && MusicProviders.monochromeSession(this).isEmpty()) {
            launchMonochromeCheck(true)
        }
        MusicPlayerService.playQueue(this, queue, index, theme)
        openPlayer()
    }

    private fun openPlayer() {
        startActivity(Intent(this, MusicPlayerActivity::class.java))
    }

    private fun launchMonochromeCheck(silent: Boolean) {
        if (MonochromeCheckActivity.isRunning()) return
        val intent = Intent(this, MonochromeCheckActivity::class.java)
        intent.putExtra(MonochromeCheckActivity.EXTRA_SILENT, silent)
        mMonochromeCheck.launch(intent)
    }

    private fun refreshMini() {
        mMiniTrack = mService?.currentTrack
        mMiniPlaying = mService?.isPlaying ?: false
    }

    // --------------------------------------------------------------- search

    private fun onQueryChanged(value: TextFieldValue) {
        mSearchValue = value
        if (mCollection.isNotEmpty()) mCollection = ""
        val query = value.text
        val trimmed = query.trim()
        if (MusicProviders.LOCAL.equals(MusicProviders.activeId(this))) {
            applyFilter(query)
        } else {
            // keep previous results while typing; sequence drops stale replies
            mSearchSeq++
            mMain.removeCallbacks(mRemoteSearch)
            when {
                trimmed.isEmpty() -> loadRemote("")
                trimmed.length >= 2 -> {
                    // the 1-char hint must not linger over previous results
                    if (mEmptyHint == getString(R.string.kaimux_music_search_min_chars)) {
                        mEmptyHint = null
                    }
                    mSearchLoading = true
                    mMain.postDelayed(mRemoteSearch, 400L)
                }
                else -> {
                    mLoading = false
                    mSearchLoading = false
                    mEmptyHint = getString(R.string.kaimux_music_search_min_chars)
                }
            }
        }
    }

    private fun clearSearch() {
        mMain.removeCallbacks(mRemoteSearch)
        mSearchSeq++
        mSearchValue = TextFieldValue("")
        // the query watcher logic reloads browse for the empty query
        if (MusicProviders.LOCAL.equals(MusicProviders.activeId(this))) {
            applyFilter("")
        } else {
            loadRemote("")
        }
    }

    private fun commitSearch() {
        val query = currentQuery().trim()
        val local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this))
        if (!local && query.length == 1) {
            mEmptyHint = getString(R.string.kaimux_music_search_min_chars)
            return
        }
        mMain.removeCallbacks(mRemoteSearch)
        if (query.isNotEmpty()) saveRecentSearch(query)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imm != null) {
            imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        }
        if (local) applyFilter(query) else loadRemote(query)
    }

    private fun loadRecentSearches(): List<String> {
        val raw = ArrayList<String>()
        try {
            val array = JSONArray(
                MusicProviders.prefs(this)
                    .getString("search_history_" + MusicProviders.activeId(this), "[]")
            )
            for (i in 0 until array.length()) raw.add(array.optString(i))
        } catch (ignored: Exception) {
        }
        val out = ArrayList(MusicProviders.cleanSearchHistory(raw))
        if (out != raw) {
            try {
                MusicProviders.prefs(this).edit()
                    .putString(
                        "search_history_" + MusicProviders.activeId(this),
                        JSONArray(out).toString()
                    )
                    .apply()
            } catch (ignored: Exception) {
            }
        }
        return out
    }

    private fun clearRecentSearches() {
        try {
            MusicProviders.prefs(this).edit()
                .remove("search_history_" + MusicProviders.activeId(this))
                .apply()
        } catch (ignored: Exception) {
        }
        rebuildChips()
    }

    private fun saveRecentSearch(query: String) {
        val value = query.trim()
        if (value.length < 2) return
        val recent = ArrayList<String>()
        for (item in loadRecentSearches()) {
            if (!item.equals(value, ignoreCase = true)) recent.add(item)
        }
        recent.add(0, value)
        while (recent.size > 8) recent.removeAt(recent.size - 1)
        try {
            MusicProviders.prefs(this).edit()
                .putString(
                    "search_history_" + MusicProviders.activeId(this),
                    JSONArray(recent).toString()
                )
                .apply()
        } catch (ignored: Exception) {
        }
        rebuildChips()
    }

    private fun popularSuggestions(): List<String> {
        val counts = HashMap<String, Int>()
        for (track in mAll) {
            val artist = track.displayArtist()
            if (TextUtils.isEmpty(artist)) continue
            counts[artist] = (counts[artist] ?: 0) + 1
        }
        val entries = ArrayList(counts.entries)
        entries.sortWith(compareByDescending<Map.Entry<String, Int>> { it.value }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.key })
        val out = ArrayList<String>()
        for (entry in entries) {
            if (out.size >= 5) break
            out.add(entry.key)
        }
        if (out.size >= 3) return out
        val providerId = MusicProviders.activeId(this)
        val fallback: List<String> = when (providerId) {
            MusicProviders.JIOSAAVN -> listOf("Arijit Singh", "Shreya Ghoshal", "Atif Aslam", "Romantic")
            MusicProviders.AUDIUS -> listOf("Electronic", "Lo-fi", "Hip-hop", "Rock")
            MusicProviders.MONOCHROME -> listOf("Rock", "Electronic", "Jazz", "Pop")
            MusicProviders.OPENVERSE -> listOf("Jazz", "Classical", "Ambient", "Folk")
            MusicProviders.RADIO -> listOf("Jazz", "Chill", "News", "Talk")
            else -> emptyList()
        }
        for (item in fallback) {
            if (out.size >= 5) break
            if (out.none { it.equals(item, ignoreCase = true) }) out.add(item)
        }
        return out
    }

    private fun rebuildChips() {
        mRecentChips = loadRecentSearches()
        mPopularChips = popularSuggestions()
    }

    private fun switchProvider(providerId: String) {
        MusicProviders.setActiveId(this, providerId)
        mShowSources = false
        mProviderId = providerId
        mCollection = ""
        mSearchValue = TextFieldValue("")
        mAll.clear()
        mShown = emptyList()
        mCardTracks = emptyList()
        mLoaded = false
        mLoading = false
        showState(getString(R.string.kaimux_music_loading), "", false)
        rebuildChips()
        loadLibrary()
    }

    private fun openNavidrome() {
        mNavUrl = MusicProviders.navidromeUrl(this)
        mNavUser = MusicProviders.navidromeUser(this)
        mNavPass = MusicProviders.navidromePassword(this)
        mShowNavidrome = true
    }

    private fun saveNavidrome() {
        MusicProviders.saveNavidrome(this, mNavUrl, mNavUser, mNavPass)
        MusicProviders.setActiveId(this, MusicProviders.NAVIDROME)
        mProviderId = MusicProviders.NAVIDROME
        mSearchValue = TextFieldValue("")
        mLoaded = false
        mLoading = false
        mShowNavidrome = false
        loadLibrary()
    }

    // ------------------------------------------------------------ derived UI

    private fun providerLabel(): String =
        MusicProviders.get(MusicProviders.activeId(this)).label(this)

    private fun subtitleText(): String =
        getString(R.string.kaimux_music_subtitle_streaming)

    private fun recentHeadingText(): String {
        // Cold start has no personal signal yet; do not promise "Made for
        // you" over neutral starter picks.
        val starter = getString(R.string.kaimux_music_picks_honest)
        val personal = visibleCardTracks().any { track ->
            val reason = track.reason?.trim().orEmpty()
            reason.isNotEmpty() && reason != starter
        }
        return if (personal) getString(R.string.kaimux_music_made_for_you)
        else starter
    }

    private fun songsHeadingText(): String {
        if (mCollection.isNotEmpty()) return collectionTitle()
        val query = currentQuery().trim()
        if (query.isNotEmpty()) return getString(R.string.kaimux_music_results_for, query)
        return if (mAll.size >= 12) getString(R.string.kaimux_music_more_songs)
        else getString(R.string.kaimux_music_songs)
    }

    private fun toggleCollection(id: String) {
        mSelectedPlaylist = null
        mCollection = if (mCollection == id) "" else id
        if (mCollection.isEmpty()) {
            applyFilter(currentQuery())
        } else {
            showCollection()
        }
    }

    private fun sourceFilterLabel(): String = when (mSourceFilter) {
        MusicProviders.MONOCHROME -> "Monochrome"
        MusicProviders.SOUNDCLOUD -> "SoundCloud"
        else -> "Semua"
    }

    private fun selectPill(id: String) {
        when (id) {
            "loved" -> {
                mSourceFilter = ""
                if (mCollection != "loved") toggleCollection("loved")
            }
            "" -> {
                mSourceFilter = ""
                mCollection = ""
                mSelectedPlaylist = null
                applyFilter(currentQuery())
            }
            else -> {
                mSourceFilter = id
                mCollection = ""
                mSelectedPlaylist = null
                applyFilter(currentQuery())
            }
        }
    }

    private fun showCollection() {
        if (mCollection == "playlists" || mCollection == "stats") {
            mShown = ArrayList()
            mStateVisible = false
            mEmptyHint = null
            return
        }
        val tracks = when (mCollection) {
            "loved" -> MusicFavorites.all(this)
            "history" -> MusicHistory.all(this)
            "downloads" -> MusicDownloads.downloaded(this)
            else -> ArrayList()
        }
        // downloaded entries already point at local files; the others carry
        // stream uris that need the current session re-attached
        val list = if (mCollection == "downloads") tracks else rehydrate(tracks)
        mShown = list
        mStateVisible = false
        mEmptyHint = if (list.isEmpty()) collectionEmptyHint() else null
    }

    private fun collectionTitle(): String = when (mCollection) {
        "loved" -> getString(R.string.kaimux_music_loved)
        "history" -> getString(R.string.kaimux_music_history)
        "downloads" -> getString(R.string.kaimux_music_downloads)
        "playlists" -> mSelectedPlaylist?.name ?: "Playlist"
        "stats" -> "Statistik Rewrap"
        else -> ""
    }

    private fun collectionCountText(): String {
        if (mCollection == "playlists" && currentQuery().trim().isEmpty()) {
            val sel = mSelectedPlaylist
            if (sel == null) {
                val total = MusicPlaylists.all(this).size
                return "$total playlist"
            }
            val count = MusicPlaylists.all(this).firstOrNull { it.id == sel.id }?.tracks?.size ?: sel.tracks.size
            return resources.getQuantityString(
                R.plurals.kaimux_music_song_count, count, IdFormat.number(count.toLong())
            )
        }
        if (mCollection == "stats" && currentQuery().trim().isEmpty()) return ""
        return resources.getQuantityString(
            R.plurals.kaimux_music_song_count, mShown.size, IdFormat.number(mShown.size.toLong())
        )
    }

    private fun collectionEmptyHint(): String = when (mCollection) {
        "loved" -> if (MusicFavorites.lastPrunedCount > 0)
            getString(R.string.kaimux_music_loved_stale_empty)
        else getString(R.string.kaimux_music_loved_empty)
        "history" -> if (MusicHistory.lastPrunedCount > 0)
            getString(R.string.kaimux_music_history_stale_empty)
        else getString(R.string.kaimux_music_history_empty)
        "downloads" -> if (MusicDownloads.lastPrunedCount > 0)
            getString(R.string.kaimux_music_downloads_stale_empty)
        else getString(R.string.kaimux_music_downloads_empty)
        else -> ""
    }

    private fun providerIcon(providerId: String): Int = when (providerId) {
        MusicProviders.RADIO -> R.drawable.ic_kaimux_music_note
        MusicProviders.NAVIDROME, MusicProviders.MONOCHROME -> R.drawable.ic_kaimux_equalizer
        MusicProviders.JIOSAAVN, MusicProviders.AUDIUS, MusicProviders.OPENVERSE ->
            R.drawable.ic_kaimux_cloud
        else -> R.drawable.ic_kaimux_device
    }

    /** Cards must carry a real title; cover+duration alone is not a card. */
    private fun visibleCardTracks(): List<Track> = mCardTracks.filter { track ->
        val title = track.title?.trim().orEmpty()
        (mSourceFilter.isEmpty() || mSourceFilter.equals(track.provider)) &&
            title.isNotEmpty() && !title.equals("Untitled", ignoreCase = true)
    }

    private fun cardsVisible(): Boolean {
        if (mCollection.isNotEmpty()) return false
        if (currentQuery().trim().isNotEmpty() || visibleCardTracks().isEmpty()) return false
        val local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this))
        return local || mAll.size >= 12
    }

    // ------------------------------------------------------------------- UI

    /** Home glass surface. */
    private fun glassBrush(): Brush = Brush.linearGradient(
        0f to androidx.compose.ui.graphics.Color.White.copy(alpha = 0.11f),
        0.52f to androidx.compose.ui.graphics.Color.White.copy(alpha = 0.03f),
        1f to androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f)
    )

    private val glassBorder: Color get() = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.20f)

    
private fun Modifier.fadingEdge(): Modifier = drawWithContent {
    drawContent()
    val fade = 36.dp.toPx()
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Kaimux2026.Bg),
            startX = size.width - fade, endX = size.width),
        topLeft = Offset(size.width - fade, 0f),
        size = Size(fade, size.height))
}

    @Composable
    private fun MusicScreen() {
        @Suppress("UNUSED_EXPRESSION")
        mPlaybackTick
        MaterialTheme(
            colorScheme = Kaimux2026.ColorScheme,
            typography = Kaimux2026.Typography
        ) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                KaimuxWallpaperLayer()
                // Ambient monochrome glass light, same as Home.
                Box(
                    Modifier.fillMaxWidth().height(340.dp)
                        .background(
                            Brush.radialGradient(
                                listOf(Color.White.copy(alpha = 0.10f), Color.Transparent)
                            )
                        )
                )
                Box(
                    Modifier.align(Alignment.BottomStart).size(280.dp)
                        .background(
                            Brush.radialGradient(
                                listOf(Color(0xFFC9C6C5).copy(alpha = 0.05f), Color.Transparent)
                            )
                        )
                )
                Column(Modifier.fillMaxSize().blurFocusBackground(mMoreOpen || mShowSources || mOptionTrack != null).padding(start = 20.dp, end = 20.dp, top = 20.dp)) {
                    TopBar()
                    Spacer(Modifier.height(12.dp))
                    SearchBar()
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        if (mStateVisible) {
                            Column(Modifier.fillMaxSize()) {
                                LibraryChips()
                                Box(Modifier.fillMaxWidth().weight(1f)) { StateOverlay() }
                            }
                        } else {
                            TrackList()
                        }
                    }
                }
                val mini = mMiniTrack
                if (mini != null) {
                    MiniPlayer(
                        mini,
                        Modifier.align(Alignment.BottomCenter)
                            .padding(start = 20.dp, end = 20.dp, bottom = 92.dp)
                    )
                }
                if (mMoreOpen) MusicMoreSheet()
                MusicBottomNav()
            }
            if (mShowSources) MusicSettingsSheet()
            if (mShowNavidrome) NavidromeDialog()
            if (mShowNameDialog) NameDialog()
            if (mShowAi) AiDialog()
            if (mShowNewPlaylist) NewPlaylistDialog()
            mOptionTrack?.let { TrackOptionsSheet(it) }
            mAddToPlaylistTrack?.let { PlaylistPickerDialog(it) }
            mAddTracksPlaylistId?.let { AddTracksDialog(it) }
            mRenamePlaylist?.let { RenamePlaylistDialog(it) }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun TopBar() {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val avatar = mAvatar
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(glassBrush())
                    .border(1.dp, Color(0xFF353434), CircleShape)
                    .combinedClickable(
                        role = Role.Button,
                        onClick = {
                            startActivity(Intent(this@MusicActivity,
                                com.termux.app.activities.SettingsActivity::class.java))
                        },
                        onLongClick = {
                            mNameDraft = mUserName
                            mShowNameDialog = true
                        }
                    )
                    .semantics { contentDescription = "Profil Kaii, buka Pengaturan" },
                contentAlignment = Alignment.Center
            ) {
                if (avatar != null) {
                    Image(
                        bitmap = avatar.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = mUserName.trim().firstOrNull()?.uppercase() ?: "K",
                        color = Color(0xFFF4F0EF), fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MusicPill("Semua", mSourceFilter.isEmpty() && mCollection.isEmpty()) { selectPill("") }
                if (MusicProviders.isMonochromeEnabled(this@MusicActivity)) {
                    MusicPill("Monochrome", mSourceFilter == MusicProviders.MONOCHROME) {
                        selectPill(MusicProviders.MONOCHROME)
                    }
                }
                if (MusicProviders.isSoundCloudEnabled(this@MusicActivity)) {
                    MusicPill("SoundCloud", mSourceFilter == MusicProviders.SOUNDCLOUD) {
                        selectPill(MusicProviders.SOUNDCLOUD)
                    }
                }
                MusicPill("Disukai", mCollection == "loved") { selectPill("loved") }
            }
            IconButton(
                onClick = { mShowSources = true },
                modifier = Modifier.size(48.dp).semantics { contentDescription = "Pengaturan Musik" }
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_equalizer),
                    contentDescription = null,
                    tint = Color(0xFFF4F0EF),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    @Composable
    private fun MusicPill(label: String, active: Boolean, onClick: () -> Unit) {
        Box(
            Modifier.clip(RoundedCornerShape(999.dp))
                .then(
                    if (active) Modifier.background(Color.White)
                    else Modifier.glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                )
                .semantics { selected = active }
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 44.dp)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (active) Color(0xFF141313) else Color(0xFFC4C7C7),
                fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                fontWeight = FontWeight.Medium, maxLines = 1
            )
        }
    }

    @Composable
    private fun MusicBottomNav() {
        Box(
            Modifier.fillMaxSize().padding(bottom = 16.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Row(
                Modifier.width(240.dp)
                    .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val items = listOf(
                    Triple(R.drawable.ic_kaimux_terminal, "Terminal", false),
                    Triple(R.drawable.ic_kaimux_home, "Home", false),
                    Triple(R.drawable.ic_kaimux_apps, "Lainnya", true)
                )
                items.forEachIndexed { i, (icon, label, active) ->
                    Box(
                        Modifier.weight(1f).height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) Color.White else Color.Transparent)
                            .clickable(role = Role.Button) {
                                when (i) {
                                    0 -> BlurFocus.exitThen(this@MusicActivity) {
                                        startActivity(Intent(this@MusicActivity,
                                            com.termux.app.TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@MusicActivity) {
                                        startActivity(Intent(this@MusicActivity,
                                            KaimuxHomeActivity::class.java))
                                    }
                                    else -> mMoreOpen = !mMoreOpen
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painterResource(icon), contentDescription = label,
                            tint = if (active) Color(0xFF141313) else Color(0xFFC4C7C7),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun MusicMoreSheet() {
        Box(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "MENU LAINNYA", color = Color(0xFFC4C7C7), fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier.size(32.dp).clip(CircleShape)
                            .background(Color(0xFF201F1F))
                            .clickable { mMoreOpen = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup menu lainnya",
                            tint = Color(0xFFC4C7C7), modifier = Modifier.size(16.dp)
                        )
                    }
                }
                val tiles = listOf(
                    Triple(R.drawable.ic_kaimux_folder, "File", false),
                    Triple(R.drawable.ic_kaimux_music_note, "Musik", true),
                    Triple(R.drawable.ic_kaimux_github, "GitHub", false),
                    Triple(R.drawable.ic_kaimux_smart_toy, AgentSettings.agentName(this@MusicActivity), false),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", false),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", false),
                    Triple(R.drawable.ic_kaimux_key, "Brankas", false),
                    Triple(R.drawable.ic_kaimux_article, "Log", false),
                    Triple(R.drawable.ic_settings, "Setelan", false),
                    Triple(R.drawable.ic_kaimux_equalizer, "Audio", false)
                )
                tiles.chunked(3).forEach { rowTiles ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowTiles.forEach { (icon, label, active) ->
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (active) Color.White else Color(0xBF201F1F))
                                    .border(1.dp, Color(0xFF353434), RoundedCornerShape(20.dp))
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        when (label) {
                                            "File" -> startActivity(Intent(
                                                this@MusicActivity, FileBrowserActivity::class.java))
                                            "GitHub" -> startActivity(Intent(
                                                this@MusicActivity,
                                                if (GitHubAuth.isConnected(this@MusicActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            AgentSettings.agentName(this@MusicActivity) -> startActivity(Intent(
                                                this@MusicActivity, AiActivity::class.java))
                                            "SFTP" -> startActivity(Intent(this@MusicActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(this@MusicActivity, SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(this@MusicActivity, VaultActivity::class.java))
                                            "Audio" -> mShowSources = true
                                            "Log" -> startActivity(Intent(this@MusicActivity, LogActivity::class.java))
                                            "Setelan" -> startActivity(Intent(
                                                this@MusicActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                        }
                                    }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    painterResource(icon), contentDescription = label,
                                    tint = if (active) Color(0xFF141313) else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    label,
                                    color = if (active) Color(0xFF141313) else Color(0xFFF4F0EF),
                                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono, maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    @Composable
    private fun SearchBar() {
        val query = mSearchValue.text
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(R.drawable.ic_kaimux_search),
                contentDescription = getString(R.string.kaimux_music_search_icon),
                tint = Color(0xFFC4C4CC),
                modifier = Modifier.size(18.dp)
            )
            BasicTextField(
                value = mSearchValue,
                onValueChange = { onQueryChanged(it) },
                singleLine = true,
                textStyle = TextStyle(color = Kaimux2026.TextMain, fontSize = 15.sp),
                cursorBrush = SolidColor(Kaimux2026.TextMain),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { commitSearch() }),
                modifier = Modifier.weight(1f).padding(start = 10.dp)
                    .semantics {
                        contentDescription = getString(R.string.kaimux_music_search_icon)
                    },
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = getString(R.string.kaimux_music_search),
                                color = Color(0xFFC4C4CC),
                                fontSize = 15.sp
                            )
                        }
                        inner()
                    }
                }
            )
            if (mSearchLoading) {
                CircularProgressIndicator(
                    color = Color(0xFFC4C4CC),
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp).padding(end = 2.dp)
                )
            }
            if (query.trim().isNotEmpty()) {
                IconButton(onClick = { clearSearch() }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_close),
                        contentDescription = getString(R.string.kaimux_music_search_clear),
                        tint = Color(0xFFC4C4CC),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    // Recent searches and popular suggestions are different things, so each
    // gets its own labelled LazyColumn item in TrackList instead of one
    // mixed row under a single heading. A popular term already in recent
    // is not repeated.
    private fun popularChipTerms(): List<String> = mPopularChips.filter { term ->
        mRecentChips.none { it.equals(term, ignoreCase = true) }
    }

    // Label and chip row are separate LazyColumn items (see TrackList):
    // as one Column item the overflowing popular row was measured 49dp
    // and its 48dp chips dumped clipped at 43dp.
    @Composable
    private fun ChipGroupLabel(label: String) {
        Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) { ChipLabel(label) }
    }

    @Composable
    private fun ChipGroupRow(terms: List<String>, iconRes: Int) {
        // LazyRow, not Row+horizontalScroll, and 60dp tall: at 48dp the
        // overflowing popular row measured short inside the LazyColumn
        // and its chips dumped clipped at 43dp; at 60dp the chip bounds
        // are a real 48dp (uiautomator-verified on the VM).
        LazyRow(
            Modifier.fillMaxWidth().height(60.dp).fadingEdge(),
            contentPadding = PaddingValues(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(terms) { term -> SearchChip(term, iconRes) }
        }
    }

    @Composable
    private fun LibraryChips() {
        if (currentQuery().trim().isNotEmpty()) return
        Row(
            Modifier.fillMaxWidth().fadingEdge().horizontalScroll(rememberScrollState())
                .padding(top = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LibraryChip(getString(R.string.kaimux_music_loved), "loved", R.drawable.ic_kaimux_heart)
            LibraryChip("Playlist", "playlists", R.drawable.ic_kaimux_queue)
            LibraryChip(getString(R.string.kaimux_music_history), "history", R.drawable.ic_kaimux_refresh)
            LibraryChip(getString(R.string.kaimux_music_downloads), "downloads", R.drawable.ic_kaimux_download)
            LibraryChip("Rewrap", "stats", R.drawable.ic_kaimux_sparkles)
        }
    }

    @Composable
    private fun LibraryChip(label: String, id: String, iconRes: Int) {
        val active = mCollection == id
        Row(
            Modifier.padding(end = 8.dp).clip(RoundedCornerShape(999.dp))
                .then(
                    if (active) Modifier.background(Color.White)
                    else Modifier.glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                )
                .semantics { selected = active }
                .clickable(role = Role.Checkbox) { toggleCollection(id) }
                .heightIn(min = 40.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = if (active) Color(0xFF141313) else Color(0xFFC4C7C7),
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                modifier = Modifier.padding(start = 6.dp),
                color = if (active) Color(0xFF141313) else Color(0xFFF4F0EF),
                fontSize = 12.sp,
                fontFamily = Kaimux2026.Mono,
                fontWeight = FontWeight.Medium
            )
        }
    }

    @Composable
    private fun ChipLabel(text: String) {
        Text(
            text = text.uppercase(),
            color = Color(0xFFC4C4CC),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(end = 8.dp).semantics { heading() }
        )
    }

    @Composable
    private fun SearchChip(term: String, iconRes: Int) {
        Row(
            Modifier.padding(end = 8.dp).widthIn(max = 240.dp).clip(RoundedCornerShape(999.dp))
                .background(glassBrush())
                .border(1.dp, glassBorder, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) {
                    mSearchValue = TextFieldValue(term, selection = androidx.compose.ui.text.TextRange(term.length))
                    commitSearch()
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = Color(0xFFC4C4CC),
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = term,
                color = Kaimux2026.TextMain,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 6.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    private fun TrackList() {
        val showCards = cardsVisible()
        val cardTracks = visibleCardTracks()
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                bottom = if (mMiniTrack != null) 180.dp else 96.dp
            )
        ) {
            // Chips are separate items, not part of the fixed header: as
            // fixed header rows they ate the viewport and the cards below
            // were clipped to a sliver above the bottom nav, and chip
            // bounds dumped below their coded 48dp.
            if (currentQuery().trim().isEmpty()) {
                item(key = "library-chips") { LibraryChips() }
                if (mRecentChips.isNotEmpty()) {
                    item(key = "recent-label") {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.weight(1f)) {
                                ChipGroupLabel(getString(R.string.kaimux_music_recent_searches))
                            }
                            Text(
                                text = getString(R.string.kaimux_music_clear_recent),
                                color = Color(0xFFC4C4CC),
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) { clearRecentSearches() }
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 14.dp, vertical = 14.dp)
                            )
                        }
                    }
                    item(key = "recent-chips") {
                        ChipGroupRow(mRecentChips, R.drawable.ic_kaimux_search)
                    }
                }
                val popular = popularChipTerms()
                if (popular.isNotEmpty()) {
                    item(key = "popular-label") {
                        ChipGroupLabel(getString(R.string.kaimux_music_popular_searches))
                    }
                    item(key = "popular-chips") {
                        ChipGroupRow(popular, R.drawable.ic_kaimux_equalizer)
                    }
                }
            }
            if (currentQuery().trim().isEmpty() && mCollection.isEmpty()) {
                item(key = "recents-grid") { RecentsGrid() }
                if (showCards) {
                    item(key = "made-heading") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = recentHeadingText(),
                                color = Color(0xFFF4F0EF),
                                fontSize = 22.sp, lineHeight = 28.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f).semantics { heading() }
                            )
                            if (cardTracks.isNotEmpty()) Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                                    .clickable(role = Role.Button) { play(cardTracks, 0) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = getString(R.string.kaimux_music_play_all),
                                    color = Color(0xFFF4F0EF), fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono
                                )
                            }
                        }
                    }
                    item(key = "made-carousel") {
                        LazyRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            itemsIndexed(cardTracks) { index, track ->
                                RecentCard(track, 144.dp) { play(cardTracks, index) }
                            }
                        }
                    }
                }
                item(key = "history-heading") {
                    Text(
                        text = "Baru saja diputar",
                        color = Color(0xFFF4F0EF),
                        fontSize = 22.sp, lineHeight = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 20.dp, bottom = 12.dp)
                            .semantics { heading() }
                    )
                }
                item(key = "history-carousel") {
                    val history = rehydrate(ArrayList(MusicHistory.all(this@MusicActivity)))
                        .filter {
                            mSourceFilter.isEmpty() || mSourceFilter.equals(it.provider)
                        }
                    if (history.isEmpty()) {
                        Text(
                            text = "Belum ada riwayat putar. Lagu yang kamu putar akan muncul di sini.",
                            color = Color(0xFFC4C7C7), fontSize = 13.sp, lineHeight = 19.sp
                        )
                    } else {
                        LazyRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            itemsIndexed(history) { index, track ->
                                RecentCard(track, 112.dp) { play(history, index) }
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = songsHeadingText(),
                        color = Kaimux2026.TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).semantics { heading() }
                    )
                    val headerCount = collectionCountText()
                    Text(
                        text = headerCount,
                        color = Color(0xFFC4C4CC),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            if (mCollection == "playlists" && currentQuery().trim().isEmpty()) {
                item(key = "playlists-body") { PlaylistsSection() }
            } else if (mCollection == "stats" && currentQuery().trim().isEmpty()) {
                item(key = "stats-body") { StatsSection() }
            } else {
                val hint = mEmptyHint
                if (hint != null) {
                    item {
                        Text(
                            text = hint,
                            color = Color(0xFFA1A1AA),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                                .padding(top = 16.dp)
                        )
                    }
                }
                itemsIndexed(mShown) { index, track ->
                    TrackRow(track, index)
                }
            }
        }
    }

    @Composable
    private fun RecentsGrid() {
        mLoveTick
        val loved = MusicFavorites.all(this@MusicActivity)
        val history = rehydrate(ArrayList(MusicHistory.all(this@MusicActivity)))
        val source = (if (history.isNotEmpty()) history else visibleCardTracks())
            .filter { mSourceFilter.isEmpty() || mSourceFilter.equals(it.provider) }
        val tiles = source.take(5)
        Column(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val rows = (listOf<Track?>(null) + tiles).chunked(2)
            rows.forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { track ->
                        if (track == null) {
                            Row(
                                Modifier.weight(1f).height(56.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .glassSurface(RoundedCornerShape(8.dp), cornerRadius = 8.dp)
                                    .clickable(role = Role.Button) { selectPill("loved") },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(56.dp).background(Color.White),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_kaimux_heart_filled),
                                        contentDescription = null,
                                        tint = Color(0xFF141313),
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column(Modifier.padding(start = 8.dp, end = 8.dp)) {
                                    Text(
                                        "Lagu yang Disukai",
                                        color = Color(0xFFF4F0EF), fontSize = 12.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${loved.size} lagu",
                                        color = Color(0xFFC4C7C7), fontSize = 11.sp,
                                        fontFamily = Kaimux2026.Mono
                                    )
                                }
                            }
                        } else {
                            val index = source.indexOf(track)
                            Row(
                                Modifier.weight(1f).height(56.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .glassSurface(RoundedCornerShape(8.dp), cornerRadius = 8.dp)
                                    .clickable(role = Role.Button) { play(source, index) }
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TrackArt(track, Modifier.size(56.dp), RoundedCornerShape(0.dp))
                                Text(
                                    text = track.displayTitle(),
                                    color = Color(0xFFF4F0EF), fontSize = 12.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    @Composable
    private fun RecentCard(
        track: Track,
        size: androidx.compose.ui.unit.Dp = 144.dp,
        onClick: () -> Unit
    ) {
        val artist = track.displayArtist().ifEmpty {
            getString(R.string.kaimux_music_unknown_artist)
        }
        val reason = track.reason?.trim().orEmpty()
        Column(
            Modifier.width(size)
                .semantics(mergeDescendants = true) {
                    contentDescription = track.displayTitle() + ", " + artist
                }
                .clickable(role = Role.Button, onClick = onClick),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TrackArt(
                track,
                Modifier.size(size).border(1.dp, Color(0xFF353434), RoundedCornerShape(20.dp)),
                RoundedCornerShape(20.dp),
                iconSize = 40.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = track.displayTitle(),
                    color = Color(0xFFF4F0EF), fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (reason.isNotEmpty()) reason else artist,
                    color = Color(0xFFC4C7C7), fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @Composable
    private fun TrackRow(track: Track, index: Int) {
        val current = mMiniTrack != null && mMiniTrack!!.stableKey() == track.stableKey()
        mLoveTick // recompose the heart when the loved set changes
        Row(
            Modifier.fillMaxWidth().semantics { selected = current }.clickable(role = Role.Button) { play(mShown, index) }
                .defaultMinSize(minHeight = 68.dp)
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TrackArt(
                track,
                Modifier.size(48.dp),
                RoundedCornerShape(12.dp)
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = track.displayTitle(),
                    color = Kaimux2026.TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val artist = track.displayArtist()
                val album = track.displayAlbum()
                var line = artist
                if (artist.isNotEmpty() && album.isNotEmpty()) line = artist + " \u00B7 " + album
                else if (artist.isEmpty()) line = album
                Text(
                    text = if (line.isEmpty()) getString(R.string.kaimux_music_unknown_artist) else line,
                    color = Color(0xFFA1A1AA),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                        .clickable(role = Role.Button) {
                            ArtistProfileActivity.open(this@MusicActivity, artist)
                        }
                )
            }
            if (current) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_equalizer),
                    contentDescription = null,
                    tint = Kaimux2026.TextMain,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = MusicLibrary.formatDuration(track.durationMs),
                color = Color(0xFFA1A1AA),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 8.dp)
            )
            val loved = MusicFavorites.isLoved(this@MusicActivity, track)
            IconButton(
                onClick = {
                    MusicFavorites.toggle(this@MusicActivity, track)
                    if (mCollection == "loved") showCollection() else mLoveTick++
                },
                modifier = Modifier.size(44.dp).semantics { selected = loved }
            ) {
                Icon(
                    painterResource(
                        if (loved) R.drawable.ic_kaimux_heart_filled else R.drawable.ic_kaimux_heart
                    ),
                    contentDescription = getString(
                        if (loved) R.string.kaimux_music_unlove else R.string.kaimux_music_love
                    ),
                    tint = if (loved) Color(0xFFF87171) else Color(0xFFA1A1AA),
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = { mOptionTrack = track },
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaimux_more_vert),
                    contentDescription = "Opsi lagu: putar berikutnya, antrean, playlist",
                    tint = Color(0xFFC4C7C7),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    @Composable
    private fun PlaylistsSection() {
        mPlaylistTick
        val playlists = MusicPlaylists.all(this@MusicActivity)
        val selected = mSelectedPlaylist?.let { sel ->
            playlists.firstOrNull { it.id == sel.id } ?: sel
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            if (selected == null) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(glassBrush())
                        .border(1.dp, glassBorder, RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { mShowNewPlaylist = true }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_add_circle), contentDescription = null,
                        tint = Kaimux2026.AccentContainer, modifier = Modifier.size(18.dp)
                    )
                    Text(
                        "Buat Playlist Baru", color = Kaimux2026.AccentContainer,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                if (playlists.isEmpty()) {
                    Text(
                        "Belum ada playlist. Buat playlist dulu, lalu tap tombol titik tiga di samping lagu dan pilih \"Tambah ke Playlist\".",
                        color = Color(0xFFA1A1AA), fontSize = 13.sp, lineHeight = 19.sp
                    )
                }
                playlists.forEach { pl ->
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Kaimux2026.SurfaceLow)
                            .border(1.dp, glassBorder, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { mSelectedPlaylist = pl }
                                    .padding(vertical = 2.dp)
                            ) {
                                Text(pl.name, color = Kaimux2026.TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("${pl.tracks.size} lagu \u00b7 tap untuk buka", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                            }
                            val hasTracks = pl.tracks.isNotEmpty()
                            Row(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(if (hasTracks) Color.White else Color(0xFF2B2A2A))
                                    .clickable(role = Role.Button) {
                                        if (hasTracks) play(pl.tracks, 0, keepOrder = true)
                                    }
                                    .heightIn(min = 44.dp)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_kaimux_play), contentDescription = null,
                                    tint = if (hasTracks) Color(0xFF141313) else Color(0xFFA1A1AA),
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    "Putar",
                                    color = if (hasTracks) Color(0xFF141313) else Color(0xFFA1A1AA),
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                        }
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { mRenamePlaylist = pl }) {
                                Text("Ubah nama", color = Kaimux2026.AccentContainer, fontSize = 12.sp)
                            }
                            TextButton(onClick = { mSelectedPlaylist = null; mAddTracksPlaylistId = pl.id }) {
                                Text("Tambah lagu", color = Kaimux2026.TextMain, fontSize = 12.sp)
                            }
                            TextButton(onClick = {
                                if (mSelectedPlaylist?.id == pl.id) mSelectedPlaylist = null
                                MusicPlaylists.delete(this@MusicActivity, pl.id)
                                mPlaylistTick++
                            }) {
                                Text("Hapus", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                            }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { mSelectedPlaylist = null }) {
                        Text("\u2190 Semua Playlist", color = Kaimux2026.AccentContainer, fontSize = 13.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    if (selected.tracks.isNotEmpty()) {
                        TextButton(onClick = { play(selected.tracks, 0, keepOrder = true) }) {
                            Text("Putar Semua", color = Kaimux2026.TextMain, fontSize = 13.sp)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(glassBrush())
                        .border(1.dp, glassBorder, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { mAddTracksPlaylistId = selected.id }
                        .heightIn(min = 48.dp)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_add_circle), contentDescription = null,
                        tint = Kaimux2026.AccentContainer, modifier = Modifier.size(18.dp)
                    )
                    Text(
                        "Tambah Lagu ke Playlist Ini", color = Kaimux2026.AccentContainer,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                if (selected.tracks.isEmpty()) {
                    Text(
                        "Playlist ini masih kosong. Tap \"Tambah Lagu ke Playlist Ini\" di atas, atau buka titik tiga di samping lagu mana pun.",
                        color = Color(0xFFA1A1AA), fontSize = 13.sp, lineHeight = 19.sp
                    )
                }
                selected.tracks.forEachIndexed { idx, track ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Kaimux2026.SurfaceLow)
                            .clickable(role = Role.Button) { play(selected.tracks, idx, keepOrder = true) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(track.displayTitle(), color = Kaimux2026.TextMain, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.displayArtist(), color = Color(0xFFA1A1AA), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = {
                            MusicPlaylists.removeTrack(this@MusicActivity, selected.id, track.stableKey())
                            mSelectedPlaylist = MusicPlaylists.all(this@MusicActivity).firstOrNull { it.id == selected.id }
                            mPlaylistTick++
                        }) {
                            Text("Hapus", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun StatsSection() {
        val plays = MusicStats.totalPlays(this@MusicActivity)
        val mins = MusicStats.totalMinutes(this@MusicActivity)
        val topArtists = MusicStats.topArtists(this@MusicActivity, 5)
        val topTracks = MusicStats.topTracks(this@MusicActivity, 5)
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .background(glassBrush()).border(1.dp, glassBorder, RoundedCornerShape(16.dp))
                        .padding(16.dp)
                ) {
                    Text(IdFormat.number(plays), color = Kaimux2026.AccentContainer, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Total Putar", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .background(glassBrush()).border(1.dp, glassBorder, RoundedCornerShape(16.dp))
                        .padding(16.dp)
                ) {
                    Text(IdFormat.number(mins) + "m", color = Kaimux2026.TextMain, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Waktu Dengar", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                }
            }
            if (topArtists.isNotEmpty()) {
                Text("ARTIS TERATAS", color = Color(0xFFC4C4CC), fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
                topArtists.forEachIndexed { idx, item ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(12.dp)).background(Kaimux2026.SurfaceLow)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${idx + 1}. ${item.label}", color = Kaimux2026.TextMain, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("${item.count}x", color = Kaimux2026.AccentContainer, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            if (topTracks.isNotEmpty()) {
                Text("LAGU TERATAS", color = Color(0xFFC4C4CC), fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
                topTracks.forEachIndexed { idx, item ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(12.dp)).background(Kaimux2026.SurfaceLow)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${idx + 1}. ${item.label}", color = Kaimux2026.TextMain, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("${item.count}x", color = Kaimux2026.AccentContainer, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }

    @Composable
    private fun NewPlaylistDialog() {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { mShowNewPlaylist = false },
            containerColor = Kaimux2026.SurfaceLow,
            title = { Text("Buat Playlist", color = Kaimux2026.TextMain) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Nama playlist") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    MusicPlaylists.create(this@MusicActivity, name)
                    mPlaylistTick++
                    mShowNewPlaylist = false
                }) { Text("Buat", color = Kaimux2026.AccentContainer) }
            },
            dismissButton = {
                TextButton(onClick = { mShowNewPlaylist = false }) { Text("Batal", color = Color(0xFFA1A1AA)) }
            }
        )
    }

    @Composable
    private fun TrackOptionsSheet(track: Track) {
        AlertDialog(
            onDismissRequest = { mOptionTrack = null },
            containerColor = Kaimux2026.SurfaceLow,
            title = {
                Column {
                    Text("OPSI LAGU", color = Color(0xFFA1A1AA), fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace)
                    Text(track.displayTitle(), color = Kaimux2026.TextMain,
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    mLoveTick
                    SheetActionRow(
                        R.drawable.ic_kaimux_play, "Putar Berikutnya",
                        "Langsung setelah lagu yang sedang diputar"
                    ) {
                        mOptionTrack = null
                        mService?.addNext(track)
                        Toast.makeText(this@MusicActivity, "Ditambahkan ke Putar Berikutnya", Toast.LENGTH_SHORT).show()
                    }
                    SheetActionRow(R.drawable.ic_kaimux_queue, "Tambah ke Antrean", "Masuk ke akhir antrean") {
                        mOptionTrack = null
                        mService?.addToQueue(track)
                        Toast.makeText(this@MusicActivity, "Ditambahkan ke Antrean", Toast.LENGTH_SHORT).show()
                    }
                    SheetActionRow(R.drawable.ic_kaimux_add_circle, "Tambah ke Playlist",
                        "Pilih playlist atau buat baru") {
                        mOptionTrack = null
                        mAddToPlaylistTrack = track
                    }
                    SheetActionRow(R.drawable.ic_kaimux_download, "Unduh Offline", "Simpan lagu di perangkat") {
                        mOptionTrack = null
                        MusicDownloads.download(this@MusicActivity, track)
                    }
                    val loved = MusicFavorites.isLoved(this@MusicActivity, track)
                    SheetActionRow(
                        if (loved) R.drawable.ic_kaimux_heart_filled else R.drawable.ic_kaimux_heart,
                        if (loved) "Hapus dari Disukai" else "Simpan ke Disukai", ""
                    ) {
                        mOptionTrack = null
                        MusicFavorites.toggle(this@MusicActivity, track)
                        if (mCollection == "loved") showCollection() else mLoveTick++
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mOptionTrack = null }) {
                    Text("Tutup", color = Color(0xFFA1A1AA))
                }
            }
        )
    }

    @Composable
    private fun SheetActionRow(iconRes: Int, label: String, hint: String, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(iconRes), contentDescription = null,
                tint = Kaimux2026.TextMain, modifier = Modifier.size(18.dp)
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(label, color = Kaimux2026.TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (hint.isNotEmpty()) {
                    Text(hint, color = Color(0xFFA1A1AA), fontSize = 11.sp)
                }
            }
        }
    }

    @Composable
    private fun PlaylistPickerDialog(track: Track) {
        mPlaylistTick
        val playlists = MusicPlaylists.all(this@MusicActivity)
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { mAddToPlaylistTrack = null },
            containerColor = Kaimux2026.SurfaceLow,
            title = {
                Column {
                    Text("TAMBAH KE PLAYLIST", color = Color(0xFFA1A1AA), fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace)
                    Text(track.displayTitle(), color = Kaimux2026.TextMain,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            text = {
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
                                        MusicPlaylists.removeTrack(this@MusicActivity, pl.id, track.stableKey())
                                        Toast.makeText(this@MusicActivity, "Dihapus dari ${pl.name}", Toast.LENGTH_SHORT).show()
                                    } else {
                                        MusicPlaylists.addTrack(this@MusicActivity, pl.id, track)
                                        Toast.makeText(this@MusicActivity, "Ditambahkan ke ${pl.name}", Toast.LENGTH_SHORT).show()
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
                                tint = if (inPlaylist) Kaimux2026.TextMain else Color(0xFFA1A1AA),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(pl.name, color = Kaimux2026.TextMain, fontSize = 14.sp)
                                Text(
                                    if (inPlaylist) "Sudah ada \u00b7 tap untuk hapus" else "${pl.tracks.size} lagu \u00b7 tap untuk tambah",
                                    color = Color(0xFFA1A1AA), fontSize = 11.sp
                                )
                            }
                        }
                    }
                    Text("BUAT PLAYLIST BARU", color = Color(0xFFA1A1AA), fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it },
                        label = { Text("Nama playlist") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            val pl = MusicPlaylists.create(this@MusicActivity, newName)
                            MusicPlaylists.addTrack(this@MusicActivity, pl.id, track)
                            newName = ""
                            mPlaylistTick++
                            Toast.makeText(this@MusicActivity, "Ditambahkan ke ${pl.name}", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Text("+ Buat & Tambahkan", color = Kaimux2026.AccentContainer, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mAddToPlaylistTrack = null }) {
                    Text("Selesai", color = Kaimux2026.TextMain)
                }
            }
        )
    }

    @Composable
    private fun AddTracksDialog(playlistId: String) {
        mPlaylistTick
        val playlist = MusicPlaylists.all(this@MusicActivity).firstOrNull { it.id == playlistId }
        val catalog = mAll.ifEmpty { mCardTracks }
        var query by remember { mutableStateOf("") }
        val needle = query.trim().lowercase()
        val results = if (needle.isEmpty()) catalog.take(40) else catalog.filter {
            it.displayTitle().lowercase().contains(needle) ||
                it.displayArtist().lowercase().contains(needle)
        }.take(40)
        AlertDialog(
            onDismissRequest = { mAddTracksPlaylistId = null },
            containerColor = Kaimux2026.SurfaceLow,
            title = {
                Column {
                    Text("TAMBAH LAGU", color = Color(0xFFA1A1AA), fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace)
                    Text(playlist?.name ?: "Playlist", color = Kaimux2026.TextMain,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        label = { Text("Cari lagu") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (catalog.isEmpty()) {
                        Text(
                            "Katalog masih kosong. Cari lagu dulu di layar Musik, lalu kembali ke sini.",
                            color = Color(0xFFA1A1AA), fontSize = 12.sp, lineHeight = 18.sp,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    } else if (results.isEmpty()) {
                        Text(
                            "Tidak ada lagu yang cocok dengan \"${query.trim()}\".",
                            color = Color(0xFFA1A1AA), fontSize = 12.sp,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    }
                    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
                        results.forEach { track ->
                            val already = playlist?.tracks?.any { it.stableKey() == track.stableKey() } == true
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button) {
                                        if (!already) {
                                            MusicPlaylists.addTrack(this@MusicActivity, playlistId, track)
                                            mPlaylistTick++
                                            Toast.makeText(this@MusicActivity, "Ditambahkan ke ${playlist?.name ?: "Playlist"}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(track.displayTitle(), color = Kaimux2026.TextMain,
                                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.displayArtist(), color = Color(0xFFA1A1AA),
                                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(
                                    painterResource(
                                        if (already) R.drawable.ic_kaimux_check_circle
                                        else R.drawable.ic_kaimux_add_circle
                                    ),
                                    contentDescription = if (already) "Sudah ada di playlist" else "Tambah ke playlist",
                                    tint = if (already) Color(0xFFA1A1AA) else Kaimux2026.AccentContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mAddTracksPlaylistId = null }) {
                    Text("Selesai", color = Kaimux2026.TextMain)
                }
            }
        )
    }

    @Composable
    private fun RenamePlaylistDialog(playlist: MusicPlaylists.Playlist) {
        var name by remember(playlist.id) { mutableStateOf(playlist.name) }
        AlertDialog(
            onDismissRequest = { mRenamePlaylist = null },
            containerColor = Kaimux2026.SurfaceLow,
            title = { Text("Ubah Nama Playlist", color = Kaimux2026.TextMain) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Nama playlist") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (MusicPlaylists.rename(this@MusicActivity, playlist.id, name)) {
                        mSelectedPlaylist = MusicPlaylists.all(this@MusicActivity)
                            .firstOrNull { it.id == playlist.id }
                    }
                    mPlaylistTick++
                    mRenamePlaylist = null
                }) {
                    Text("Simpan", color = Kaimux2026.AccentContainer)
                }
            },
            dismissButton = {
                TextButton(onClick = { mRenamePlaylist = null }) {
                    Text("Batal", color = Color(0xFFA1A1AA))
                }
            }
        )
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
                ArtworkLoader.load(this@MusicActivity, track) { loaded ->
                    if (loaded != null) bitmap = loaded
                }
            }
        }
        Box(
            modifier.clip(shape)
                .background(Brush.linearGradient(listOf(Kaimux2026.Hairline, Color(0xFF121214)))),
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    painterResource(R.drawable.ic_kaimux_art_note),
                    contentDescription = null,
                    tint = Color(0xFFA1A1AA),
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }

    @Composable
    private fun StateOverlay() {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(72.dp).clip(RoundedCornerShape(14.dp))
                    .background(Kaimux2026.SurfaceLow)
                    .border(1.dp, Kaimux2026.SurfaceHigh, RoundedCornerShape(14.dp))
                    .padding(18.dp),
                contentAlignment = Alignment.Center
            ) {
                if (mLoading) {
                    LoopingLoader(Modifier.size(36.dp))
                } else {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_music_note),
                        contentDescription = null,
                        tint = Kaimux2026.TextMain,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            Text(
                text = mStateTitle,
                color = Kaimux2026.TextMain,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 18.dp).semantics { heading() }
            )
            if (mStateBody.isNotEmpty()) {
                Text(
                    text = mStateBody,
                    color = Color(0xFFA1A1AA),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            val action = mStateActionText
            if (action != null) {
                Button(
                    onClick = { onStateAction() },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Kaimux2026.SurfaceHigh,
                        contentColor = Kaimux2026.TextMain
                    ),
                    modifier = Modifier.padding(top = 20.dp).heightIn(min = 48.dp)
                ) {
                    Text(text = action, fontSize = 14.sp)
                }
            }
        }
    }

    @Composable
    private fun LoopingLoader(modifier: Modifier = Modifier) {
        val transition = rememberInfiniteTransition(label = "loader")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "angle"
        )
        Canvas(modifier) {
            val stroke = 3.dp.toPx()
            drawArc(
                color = Kaimux2026.TextMain.copy(alpha = 0.15f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke)
            )
            drawArc(
                color = Kaimux2026.TextMain,
                startAngle = angle,
                sweepAngle = 100f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
    }

    @Composable
    private fun NameDialog() {
        AlertDialog(
            onDismissRequest = { mShowNameDialog = false },
            containerColor = Kaimux2026.SurfaceLow,
            titleContentColor = Kaimux2026.TextMain,
            textContentColor = Color(0xFFA1A1AA),
            title = { Text(getString(R.string.kaimux_music_name_title)) },
            text = {
                OutlinedTextField(
                    value = mNameDraft,
                    onValueChange = { mNameDraft = it.take(24) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { saveName() }),
                    placeholder = { Text(getString(R.string.kaimux_music_name_hint)) }
                )
            },
            confirmButton = {
                TextButton(onClick = { saveName() }) {
                    Text(getString(R.string.kaimux_music_name_save), color = Kaimux2026.TextMain)
                }
            },
            dismissButton = {
                TextButton(onClick = { mShowNameDialog = false }) {
                    Text(getString(R.string.kaimux_editor_cancel), color = Color(0xFFA1A1AA))
                }
            }
        )
    }

    @Composable
    private fun MiniPlayer(track: Track, modifier: Modifier = Modifier) {
        var positionMs by remember(track.stableKey()) { mutableStateOf(0) }
        var durationMs by remember(track.stableKey()) { mutableStateOf(0) }
        LaunchedEffect(track.stableKey(), mMiniPlaying) {
            while (true) {
                positionMs = mService?.position ?: 0
                durationMs = mService?.duration ?: 0
                kotlinx.coroutines.delay(500)
            }
        }
        Column(
            modifier.fillMaxWidth()
                .background(Color(0xF21C1B1B), RoundedCornerShape(20.dp))
                .glassSurface(RoundedCornerShape(20.dp), cornerRadius = 20.dp)
                .clip(RoundedCornerShape(20.dp))
                .clickable { openPlayer() }
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackArt(track, Modifier.size(44.dp), RoundedCornerShape(8.dp))
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        text = track.displayTitle(),
                        color = Color(0xFFF4F0EF), fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    val artist = track.displayArtist()
                    Text(
                        text = if (TextUtils.isEmpty(artist)) {
                            getString(R.string.kaimux_music_unknown_artist)
                        } else artist,
                        color = Color(0xFFC4C7C7), fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { mService?.toggle() }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painterResource(
                            if (mMiniPlaying) R.drawable.ic_kaimux_pause
                            else R.drawable.ic_kaimux_play
                        ),
                        contentDescription = getString(
                            if (mMiniPlaying) R.string.kaimux_music_pause
                            else R.string.kaimux_music_play
                        ),
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = { mService?.playNext(true) }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_kaimux_next),
                        contentDescription = getString(R.string.kaimux_music_next),
                        tint = Color(0xFFC4C7C7),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFF353434))) {
                val fraction = if (durationMs > 0) {
                    (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
                if (fraction > 0f) {
                    Box(
                        Modifier.fillMaxWidth(fraction).height(2.dp)
                            .background(Color.White)
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun MusicSettingsSheet() {
        mSettingsTick
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val monoOn = MusicProviders.isMonochromeEnabled(this@MusicActivity)
        val scOn = MusicProviders.isSoundCloudEnabled(this@MusicActivity)
        ModalBottomSheet(
            onDismissRequest = { mShowSources = false },
            sheetState = sheetState,
            containerColor = Color(0xF216181A)
        ) {
            BlurBehindWindow()
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp, top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Pengaturan Musik",
                    color = Kaimux2026.TextMain, fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = "Sumber lagu dan audio. Semua pengaturan tersimpan di perangkat ini.",
                    color = Color(0xFFA1A1AA), fontSize = 12.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )

                SettingsSectionLabel("SUMBER")
                SourceToggleRow(
                    id = MusicProviders.MONOCHROME,
                    title = getString(R.string.kaimux_music_provider_monochrome),
                    summary = getString(R.string.kaimux_music_provider_monochrome_summary),
                    enabled = monoOn
                ) { on ->
                    MusicProviders.setMonochromeEnabled(this@MusicActivity, on)
                    if (!on && mSourceFilter == MusicProviders.MONOCHROME) mSourceFilter = ""
                    mSettingsTick++
                    rescan()
                }
                SourceToggleRow(
                    id = MusicProviders.SOUNDCLOUD,
                    title = getString(R.string.kaimux_music_provider_soundcloud),
                    summary = getString(R.string.kaimux_music_provider_soundcloud_summary),
                    enabled = scOn
                ) { on ->
                    MusicProviders.setSoundCloudEnabled(this@MusicActivity, on)
                    if (!on && mSourceFilter == MusicProviders.SOUNDCLOUD) mSourceFilter = ""
                    mSettingsTick++
                    rescan()
                }
                if (!monoOn && !scOn) {
                    Text(
                        "Semua sumber mati. Aktifkan minimal satu supaya katalog bisa dicari.",
                        color = Color(0xFFE5A94E), fontSize = 12.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                SettingsSectionLabel("AUDIO")
                AudioLabPanel(mService, mSettingsTick) { mSettingsTick++ }

                SettingsSectionLabel("REKOMENDASI")
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Color(0xBF201F1F))
                        .clickable(role = Role.Button) {
                            mShowSources = false
                            openAiDialog()
                        }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Rekomendasi AI", color = Kaimux2026.TextMain, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Pilih artis untuk Beranda dan radio otomatis",
                            color = Color(0xFFA1A1AA), fontSize = 12.sp
                        )
                    }
                    Icon(
                        painterResource(R.drawable.ic_kaimux_sparkles),
                        contentDescription = null, tint = Color(0xFFC4C7C7),
                        modifier = Modifier.size(18.dp)
                    )
                }

                SettingsSectionLabel("KATALOG")
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xBF201F1F))
                        .clickable(role = Role.Button) {
                            rescan()
                            Toast.makeText(this@MusicActivity,
                                "Memuat ulang katalog dari sumber aktif", Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Muat Ulang Katalog", color = Kaimux2026.TextMain,
                            fontSize = 15.sp, fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Cari ulang lagu dari sumber yang aktif",
                            color = Color(0xFFA1A1AA), fontSize = 12.sp
                        )
                    }
                    Icon(
                        painterResource(R.drawable.ic_kaimux_refresh),
                        contentDescription = null, tint = Color(0xFFC4C7C7),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun SettingsSectionLabel(text: String) {
        Text(
            text = text, color = Color(0xFFC4C7C7), fontSize = 11.sp,
            fontFamily = Kaimux2026.Mono,
            modifier = Modifier.padding(top = 18.dp, bottom = 6.dp)
        )
    }

    @Composable
    private fun SourceToggleRow(
        id: String,
        title: String,
        summary: String,
        enabled: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(providerIcon(id)),
                contentDescription = null,
                tint = if (enabled) Kaimux2026.TextMain else Color(0xFFA1A1AA),
                modifier = Modifier.size(24.dp)
            )
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 10.dp)) {
                Text(
                    title, color = Kaimux2026.TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    summary, color = Color(0xFFA1A1AA), fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Box(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(if (enabled) Kaimux2026.TextMain else Kaimux2026.SurfaceHighest)
                    .clickable(role = Role.Switch) { onChange(!enabled) }
                    .heightIn(min = 44.dp).widthIn(min = 68.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (enabled) "AKTIF" else "MATI",
                    color = if (enabled) Color.Black else Color(0xFFC4C7C7),
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    private fun openAiDialog() {
        mAiKey = AgnesAi.apiKey(this)
        mAiModel = AgnesAi.model(this)
        mAiBaseUrl = AgnesAi.baseUrl(this)
        mTastes = AgnesAi.tastes(this)
        mShowAi = true
    }

    private fun saveAiDialog() {
        AgnesAi.saveSettings(this, mAiKey, mAiModel, mAiBaseUrl)
        AgnesAi.saveTastes(this, mTastes)
        mShowAi = false
        rescan()
    }

    private fun tasteLabel(id: String): String = getString(
        when (id) {
            "indo" -> R.string.kaimux_music_taste_indo
            "western" -> R.string.kaimux_music_taste_western
            "dj" -> R.string.kaimux_music_taste_dj
            "boxing" -> R.string.kaimux_music_taste_boxing
            "breakbeat" -> R.string.kaimux_music_taste_breakbeat
            "phonk" -> R.string.kaimux_music_taste_phonk
            "dangdut" -> R.string.kaimux_music_taste_dangdut
            else -> R.string.kaimux_music_taste_lofi
        }
    )

    @Composable
    private fun AiDialog() {
        AlertDialog(
            onDismissRequest = { mShowAi = false },
            title = { Text(getString(R.string.kaimux_music_ai_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = getString(R.string.kaimux_music_ai_body),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    Text(
                        text = getString(R.string.kaimux_music_taste_title),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for (row in AgnesAi.TASTE_IDS.toList().chunked(3)) {
                        Row(Modifier.padding(bottom = 8.dp)) {
                            for (id in row) {
                                val active = mTastes.contains(id)
                                Box(
                                    Modifier.padding(end = 8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            if (active) Kaimux2026.AccentDeep
                                            else Kaimux2026.Hairline
                                        )
                                        .toggleable(value = active, role = Role.Checkbox) {
                                            mTastes = if (active) mTastes - id
                                            else mTastes + id
                                        }
                                        .heightIn(min = 48.dp)
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = tasteLabel(id),
                                        color = Kaimux2026.TextMain,
                                        fontSize = 12.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = mAiKey,
                        onValueChange = { mAiKey = it },
                        label = { Text(getString(R.string.kaimux_music_ai_key)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    OutlinedTextField(
                        value = mAiModel,
                        onValueChange = { mAiModel = it },
                        label = { Text(getString(R.string.kaimux_music_ai_model)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false,
                            imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    OutlinedTextField(
                        value = mAiBaseUrl,
                        onValueChange = { mAiBaseUrl = it },
                        label = { Text(getString(R.string.kaimux_music_ai_base_url)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveAiDialog() }),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { saveAiDialog() }) {
                    Text(getString(R.string.kaimux_music_ai_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { mShowAi = false }) {
                    Text(getString(R.string.kaimux_cancel))
                }
            }
        )
    }

    @Composable
    private fun NavidromeDialog() {
        AlertDialog(
            onDismissRequest = { mShowNavidrome = false },
            title = { Text(getString(R.string.kaimux_music_provider_navidrome)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = getString(R.string.kaimux_music_navidrome_body),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    OutlinedTextField(
                        value = mNavUrl,
                        onValueChange = { mNavUrl = it },
                        label = { Text(getString(R.string.kaimux_music_navidrome_url)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = mNavUser,
                        onValueChange = { mNavUser = it },
                        label = { Text(getString(R.string.kaimux_music_navidrome_user)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    OutlinedTextField(
                        value = mNavPass,
                        onValueChange = { mNavPass = it },
                        label = { Text(getString(R.string.kaimux_music_navidrome_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveNavidrome() }),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { saveNavidrome() }) {
                    Text(getString(R.string.kaimux_music_navidrome_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { mShowNavidrome = false }) {
                    Text(getString(R.string.kaimux_cancel))
                }
            }
        )
    }
}

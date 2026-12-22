package com.termux.app.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.shared.activity.media.AppCompatActivityUtils
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.theme.NightMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * GitHub, exact Stitch Monochrome Glass design: profile card, contribution
 * card, filter pills, repository & activity list, detail sheet, floating
 * glass nav pill (Terminal, Home, Lainnya) and the clean 5-tile Menu
 * Lainnya sheet. All data is real from the GitHub API (connected account,
 * or public read-only preview); no dummy data.
 */
class GitHubActivity : AppCompatActivity() {

    private enum class Filter(val label: String) {
        ALL("Semua"), REPO("Repo"), PR("Pull Request"), ISSUE("Issues")
    }

    private sealed class Item {
        abstract val sortKey: String
        data class Repo(val json: JSONObject) : Item() {
            override val sortKey: String get() = json.optString("updated_at", "")
        }
        data class Issue(val json: JSONObject, val isPr: Boolean) : Item() {
            override val sortKey: String get() = json.optString("updated_at", "")
        }
    }

    private sealed class Prompt {
        data class Choice(val title: String, val options: List<String>,
                          val onPick: (Int) -> Unit) : Prompt()
        data class Input(val title: String, val hint: String, val initial: String,
                         val confirmLabel: String, val onValue: (String) -> Unit) : Prompt()
        data class Confirm(val title: String, val message: String,
                           val confirmLabel: String, val onConfirm: () -> Unit) : Prompt()
        data class CreateRepo(val onCreate: (String, String, Boolean) -> Unit) : Prompt()
    }

    // Palette persis token HTML Stitch.
    private val bg = Color(0xFF0E0E0E)
    private val surfaceLow = Color(0xFF1C1B1B)
    private val surfaceContainer = Color(0xFF201F1F)
    private val onSurface = Color(0xFFF4F0EF)
    private val onVariant = Color(0xFFC4C7C7)
    private val outlineVariant = Color(0xFF353434)

    private var mConnected by mutableStateOf(false)
    private var mPublicLogin by mutableStateOf<String?>(null)
    private var mProfile by mutableStateOf<JSONObject?>(null)
    private var mAvatar by mutableStateOf<Bitmap?>(null)
    private var mRepos by mutableStateOf<List<JSONObject>>(emptyList())
    private var mPrs by mutableStateOf<List<JSONObject>>(emptyList())
    private var mIssues by mutableStateOf<List<JSONObject>>(emptyList())
    private var mFilter by mutableStateOf(Filter.ALL)
    private var mLoading by mutableStateOf(false)
    private var mSyncLabel by mutableStateOf("Sinkron")
    private var mError by mutableStateOf<String?>(null)
    private var mStarred by mutableStateOf(false)
    // Kontribusi: 12 minggu x 7 hari, null = belum/tidak tersedia.
    private var mContribWeeks by mutableStateOf<List<List<Int>>?>(null)
    private var mContribTotal by mutableStateOf<Int?>(null)
    private var mContribNote by mutableStateOf<String?>(null)
    private var mDetail by mutableStateOf<Item?>(null)
    private var mDetailMono by mutableStateOf<String?>(null)
    private var mMoreOpen by mutableStateOf(false)
    private var mPrompt by mutableStateOf<Prompt?>(null)
    private var mPublicInput by mutableStateOf("")
    private var mLoadGen = 0

    /** Satu sesi sinkron: semua request (profil, repo, PR, issue, kontribusi) dihitung. */
    private inner class LoadSession(val gen: Int) {
        var pending = 0
            private set
        var failed = false
            private set
        var firstError: String? = null
            private set

        fun active(): Boolean = gen == mLoadGen && !isFinishing && !isDestroyed

        fun add(): Boolean {
            if (!active()) return false
            pending++
            return true
        }

        fun finish(ok: Boolean, message: String? = null) {
            if (!active()) return
            if (!ok) {
                failed = true
                val msg = message?.takeIf { it.isNotBlank() }
                    ?: "Gagal memuat data GitHub"
                if (firstError == null) firstError = msg
                if (mError == null) mError = msg
            }
            pending = (pending - 1).coerceAtLeast(0)
            if (pending == 0) {
                mLoading = false
                mSyncLabel = if (failed) "Gagal sinkron" else "Tersinkron"
            }
        }
    }

    private fun token(): String = if (mConnected) GitHubAuth.getToken(this) ?: "" else ""
    private fun login(): String =
        mProfile?.let { clean(it.optString("login")) }
            ?: if (mConnected) GitHubAuth.getLogin(this) ?: "" else mPublicLogin ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Kaimux2026.applyGlassOverlay(this)
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true)
        KaimuxSystemBars.apply(this)
        mConnected = GitHubAuth.isConnected(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    mDetail != null -> mDetail = null
                    mMoreOpen -> mMoreOpen = false
                    mPrompt != null -> mPrompt = null
                    else -> finish()
                }
            }
        })

        setContent {
            MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
                GitHubScreen()
            }
        }
        BlurFocus.enter(this)
        if (mConnected) loadAll()
    }

    override fun onResume() {
        super.onResume()
        // Balik dari layar connect: kalau sekarang terhubung, muat data.
        val now = GitHubAuth.isConnected(this)
        if (now && !mConnected) {
            mConnected = true
            mPublicLogin = null
            loadAll()
        }
    }

    // ---------- data ----------

    private fun loadAll() {
        val gen = ++mLoadGen
        val session = LoadSession(gen)
        mLoading = true
        mSyncLabel = "Menyinkronkan…"
        mError = null

        if (mConnected) {
            if (!session.add()) return
            GitHubClient.getUser(token(), loadCallback(session) { result ->
                (result as? JSONObject)?.let { user ->
                    mProfile = user
                    GitHubAuth.save(this, token(), user)
                    loadAvatar(clean(user.optString("avatar_url")))
                    loadActivity(session, login())
                    loadContributions(session, login())
                }
            })
            if (!session.add()) return
            if (mStarred) {
                GitHubClient.getStarredRepos(token(),
                    loadCallback(session) { mRepos = toList(it as? JSONArray) })
            } else {
                GitHubClient.getRepos(token(),
                    loadCallback(session) { mRepos = toList(it as? JSONArray) })
            }
        } else {
            val user = mPublicLogin ?: run {
                mLoading = false
                mSyncLabel = "Sinkron"
                return
            }
            if (!session.add()) return
            GitHubClient.getPublicUser(user, loadCallback(session) { result ->
                (result as? JSONObject)?.let { profile ->
                    mProfile = profile
                    loadAvatar(clean(profile.optString("avatar_url")))
                    loadActivity(session, login())
                    loadContributions(session, login())
                }
            })
            if (!session.add()) return
            GitHubClient.getPublicRepos(user,
                loadCallback(session) { mRepos = toList(it as? JSONArray) })
        }
    }

    private fun loadCallback(session: LoadSession,
                             onOk: (Any?) -> Unit): GitHubClient.Callback =
        object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                if (!session.active()) return
                onOk(result)
                session.finish(true)
            }

            override fun onError(message: String?) {
                if (!session.active()) return
                session.finish(false, message)
            }
        }

    private fun loadActivity(session: LoadSession, login: String) {
        if (login.isEmpty() || !session.active()) return
        // PR & issue yang dibuat user, asli dari search API.
        if (session.add()) {
            GitHubClient.searchIssues(token(), "author:$login type:pr is:open",
                loadCallback(session) { result ->
                    mPrs = toList((result as? JSONObject)?.optJSONArray("items"))
                })
        }
        if (session.add()) {
            GitHubClient.searchIssues(token(), "author:$login type:issue is:open",
                loadCallback(session) { result ->
                    mIssues = toList((result as? JSONObject)?.optJSONArray("items"))
                })
        }
    }

    private fun loadContributions(session: LoadSession, login: String) {
        if (login.isEmpty() || !session.active()) return
        if (!session.add()) return
        mContribWeeks = null
        mContribTotal = null
        mContribNote = null
        if (mConnected) {
            GitHubClient.getContributions(token(), login, object : GitHubClient.Callback {
                override fun onSuccess(result: Any?) {
                    if (!session.active()) return
                    val calendar = (result as? JSONObject)
                        ?.optJSONObject("data")?.optJSONObject("user")
                        ?.optJSONObject("contributionsCollection")
                        ?.optJSONObject("contributionCalendar")
                    val weeks = calendar?.optJSONArray("weeks")
                    if (calendar == null || weeks == null) {
                        loadContributionsFromEvents(session, login, null)
                        return
                    }
                    val all = mutableListOf<List<Int>>()
                    for (i in 0 until weeks.length()) {
                        val days = weeks.optJSONObject(i)?.optJSONArray("contributionDays")
                        val week = mutableListOf<Int>()
                        if (days != null) for (j in 0 until days.length())
                            week.add(days.optJSONObject(j)?.optInt("contributionCount", 0) ?: 0)
                        while (week.size < 7) week.add(0)
                        all.add(week.take(7))
                    }
                    mContribWeeks = all.takeLast(12)
                    mContribTotal = calendar.optInt("totalContributions", 0)
                    mContribNote = "12 minggu terakhir · data GitHub"
                    session.finish(true)
                }
                override fun onError(message: String?) {
                    if (!session.active()) return
                    loadContributionsFromEvents(session, login, message)
                }
            })
        } else {
            loadContributionsFromEvents(session, login, null)
        }
    }

    /** Fallback jujur: hitung commit dari event publik 12 minggu terakhir. */
    private fun loadContributionsFromEvents(session: LoadSession, login: String,
                                             priorError: String? = null) {
        GitHubClient.getUserEvents(token(), login, object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                if (!session.active()) return
                val events = toList(result as? JSONArray)
                val counts = HashMap<String, Int>()
                val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                for (event in events) {
                    if (event.optString("type") != "PushEvent") continue
                    val date = clean(event.optString("created_at")).take(10)
                    val payload = event.optJSONObject("payload")
                    val commits = payload?.optJSONArray("commits")?.length()
                        ?.takeIf { it > 0 }
                        ?: payload?.optInt("distinct_size", 0)?.takeIf { it > 0 }
                        ?: payload?.optInt("size", 0) ?: 0
                    if (date.isNotEmpty() && commits > 0)
                        counts[date] = (counts[date] ?: 0) + commits
                }
                // Grid 12 minggu berakhir hari ini, kolom = minggu, baris = hari.
                val cal = Calendar.getInstance()
                val weeks = mutableListOf<List<Int>>()
                var total = 0
                for (w in 11 downTo 0) {
                    val week = mutableListOf<Int>()
                    for (d in 6 downTo 0) {
                        val c = cal.clone() as Calendar
                        c.add(Calendar.DAY_OF_YEAR, -(w * 7 + d))
                        val n = counts[dayFmt.format(c.time)] ?: 0
                        total += n
                        week.add(n)
                    }
                    weeks.add(week)
                }
                mContribWeeks = weeks
                mContribTotal = total
                mContribNote = buildString {
                    append("commit dari event publik 12 minggu terakhir")
                    if (!priorError.isNullOrBlank()) append(" · GraphQL: $priorError")
                }
                session.finish(true)
            }
            override fun onError(message: String?) {
                if (!session.active()) return
                mContribWeeks = null
                mContribTotal = null
                mContribNote = if (!priorError.isNullOrBlank())
                    "data kontribusi tidak tersedia · GraphQL: $priorError"
                else "data kontribusi tidak tersedia"
                session.finish(false, message ?: priorError)
            }
        })
    }

    private fun streak(): Int {
        val weeks = mContribWeeks ?: return 0
        val flat = weeks.flatten()
        var i = flat.lastIndex
        if (i >= 0 && flat[i] == 0) i-- // hari ini belum ada kontribusi, hitung dari kemarin
        var n = 0
        while (i >= 0 && flat[i] > 0) { n++; i-- }
        return n
    }

    private fun loadAvatar(url: String) {
        if (url.isEmpty()) return
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 20000
                connection.setRequestProperty("User-Agent", "Kaimux")
                connection.inputStream.use { input ->
                    val bitmap = BitmapFactory.decodeStream(input)
                    if (bitmap != null) runOnUiThread {
                        if (!isFinishing && !isDestroyed) mAvatar = bitmap
                    }
                }
            } catch (ignored: Exception) {
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun visibleItems(): List<Item> {
        val repos = mRepos.map { Item.Repo(it) }
        val prs = mPrs.map { Item.Issue(it, true) }
        val issues = mIssues.map { Item.Issue(it, false) }
        val all = when (mFilter) {
            Filter.ALL -> repos + prs + issues
            Filter.REPO -> repos
            Filter.PR -> prs
            Filter.ISSUE -> issues
        }
        return all.sortedByDescending { it.sortKey }
    }

    private fun openDetail(item: Item) {
        mDetail = item
        mDetailMono = null
        when (item) {
            is Item.Repo -> {
                val fullName = clean(item.json.optString("full_name"))
                val branch = clean(item.json.optString("default_branch")).ifEmpty { "main" }
                GitHubClient.getCommits(token(), fullName, branch,
                    object : GitHubClient.Callback {
                        override fun onSuccess(result: Any?) {
                            if (mDetail != item) return
                            val commits = toList(result as? JSONArray).take(5)
                            mDetailMono = if (commits.isEmpty()) "Tidak ada commit."
                            else commits.joinToString("\n") { commit ->
                                val sha = clean(commit.optString("sha")).take(7)
                                val message = clean(commit.optJSONObject("commit")
                                    ?.optString("message")).lineSequence().firstOrNull() ?: ""
                                "$sha  $message"
                            }
                        }
                        override fun onError(message: String?) {
                            if (mDetail == item)
                                mDetailMono = "Commit tidak bisa dimuat: ${message ?: "error"}"
                        }
                    })
            }
            is Item.Issue -> {
                val body = clean(item.json.optString("body"))
                mDetailMono = body.ifEmpty { "(tidak ada deskripsi)" }.take(1200)
            }
        }
    }

    private fun repoFullNameOf(item: Item): String = when (item) {
        is Item.Repo -> clean(item.json.optString("full_name"))
        is Item.Issue -> clean(item.json.optString("repository_url"))
            .substringAfter("/repos/", "")
    }

    private fun pullInShell(item: Item) {
        val fullName = repoFullNameOf(item)
        if (fullName.isEmpty()) return
        val name = fullName.substringAfterLast('/')
        val local = File(TermuxConstants.TERMUX_HOME_DIR_PATH, "projects/$name/.git")
        val cmd = if (local.isDirectory)
            "cd ~/projects/$name && git pull"
        else
            "mkdir -p ~/projects && cd ~/projects && git clone https://github.com/$fullName.git"
        val intent = Intent(this, TermuxActivity::class.java)
        intent.putExtra(TermuxActivity.EXTRA_QUICK_COMMAND, cmd)
        navigateInstant(intent)
    }

    private fun reviewAgnes(item: Item) {
        val context = when (item) {
            is Item.Repo -> {
                val fullName = clean(item.json.optString("full_name"))
                val desc = clean(item.json.optString("description"))
                "Review repo GitHub $fullName" +
                    if (desc.isNotEmpty()) " — $desc" else ""
            }
            is Item.Issue -> {
                val kind = if (item.isPr) "pull request" else "issue"
                "Review $kind GitHub ${repoFullNameOf(item)}" +
                    "#${item.json.optInt("number")}: ${clean(item.json.optString("title"))}"
            }
        }
        val intent = Intent(this, AiActivity::class.java)
        intent.action = Intent.ACTION_SEND
        intent.putExtra(Intent.EXTRA_TEXT, context)
        navigateInstant(intent)
    }

    // ---------- menu profil (fungsi lama dipertahankan) ----------

    private fun showProfileMenu() {
        val options = mutableListOf<String>()
        if (mConnected) {
            options += "Buat repository baru"
            options += if (mStarred) "Tampilkan semua repo" else "Repo berbintang"
            options += "Notifikasi"
            options += "Ganti / tambah akun"
            options += "Profil di browser"
            options += "Putuskan akun"
        } else {
            options += "Hubungkan akun GitHub"
            options += "Profil di browser"
        }
        mPrompt = Prompt.Choice("GitHub", options) { index ->
            val label = options[index]
            when (label) {
                "Buat repository baru" -> mPrompt = Prompt.CreateRepo { name, desc, priv ->
                    GitHubClient.createRepo(token(), name, desc, priv, true,
                        object : GitHubClient.Callback {
                            override fun onSuccess(result: Any?) {
                                Toast.makeText(this@GitHubActivity,
                                    "Repo dibuat: $name", Toast.LENGTH_SHORT).show()
                                loadAll()
                            }
                            override fun onError(message: String?) {
                                Toast.makeText(this@GitHubActivity,
                                    message, Toast.LENGTH_LONG).show()
                            }
                        })
                }
                "Repo berbintang", "Tampilkan semua repo" -> {
                    mStarred = !mStarred
                    loadAll()
                }
                "Notifikasi" -> showNotifications()
                "Ganti / tambah akun" -> showAccounts()
                "Profil di browser" -> openUrl(
                    clean(mProfile?.optString("html_url"))
                        .ifEmpty { "https://github.com/${login()}" })
                "Putuskan akun" -> mPrompt = Prompt.Confirm(
                    getString(R.string.kaimux_github_disconnect),
                    getString(R.string.kaimux_github_disconnect_confirm),
                    getString(R.string.kaimux_github_disconnect)
                ) {
                    GitHubAuth.disconnect(this)
                    mConnected = false
                    mProfile = null
                    mRepos = emptyList(); mPrs = emptyList(); mIssues = emptyList()
                    mContribWeeks = null
                    Toast.makeText(this, R.string.kaimux_github_disconnected,
                        Toast.LENGTH_SHORT).show()
                }
                "Hubungkan akun GitHub" ->
                    startActivity(Intent(this, GitHubConnectActivity::class.java))
            }
        }
    }

    private fun showNotifications() {
        GitHubClient.getNotifications(token(), object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                val arr = toList(result as? JSONArray).take(20)
                if (arr.isEmpty()) {
                    Toast.makeText(this@GitHubActivity,
                        "Tidak ada notifikasi baru", Toast.LENGTH_SHORT).show()
                    return
                }
                val labels = arr.map { n ->
                    val repo = clean(n.optJSONObject("repository")?.optString("full_name"))
                    val title = clean(n.optJSONObject("subject")?.optString("title"))
                    "$repo\n$title"
                }
                mPrompt = Prompt.Choice("Notifikasi GitHub", labels) { index ->
                    val repo = clean(arr[index].optJSONObject("repository")
                        ?.optString("full_name"))
                    if (repo.isNotEmpty()) openUrl("https://github.com/$repo")
                }
            }
            override fun onError(message: String?) {
                Toast.makeText(this@GitHubActivity, message, Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun showAccounts() {
        val accounts = GitHubAuth.listAccounts(this)
        val active = GitHubAuth.getLogin(this) ?: ""
        val labels = accounts.map { acc ->
            val login = clean(acc.optString("login"))
            "@$login" + if (login.equals(active, true)) " (aktif)" else ""
        } + "+ Tambah Akun Baru"
        mPrompt = Prompt.Choice("Akun GitHub", labels) { index ->
            if (index == accounts.size) {
                startActivity(Intent(this, GitHubConnectActivity::class.java))
            } else {
                val login = clean(accounts[index].optString("login"))
                if (GitHubAuth.switchAccount(this, login)) {
                    mProfile = null
                    loadAll()
                }
            }
        }
    }

    private fun openUrl(url: String) {
        if (url.isEmpty()) return
        val uri = Uri.parse(url.trim())
        val host = uri.host
        if (uri.scheme != "https" || host == null ||
            !(host == "github.com" || host.endsWith(".github.com"))) {
            Toast.makeText(this, R.string.kaimux_github_link_invalid,
                Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.kaimux_github_no_browser,
                Toast.LENGTH_LONG).show()
        }
    }

    private fun copy(value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("GitHub", value))
        Toast.makeText(this, R.string.kaimux_github_copied, Toast.LENGTH_SHORT).show()
    }

    private fun navigateInstant(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        BlurFocus.exitThen(this) {
            startActivity(intent)
            overridePendingTransition(0, 0)
        }
    }

    // ---------- UI ----------

    @Composable
    private fun GitHubScreen() {
        Box(Modifier.fillMaxSize().background(bg)) {
            KaimuxWallpaperLayer()
            Box(Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(540f, -80f), radius = 620f
                )))
            Box(Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFFC9C6C5).copy(alpha = 0.05f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(-60f, 760f), radius = 560f
                )))

            Column(
                Modifier.fillMaxSize().blurFocusBackground(mMoreOpen || mDetail != null || mPrompt != null).systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Header()
                mError?.let { error ->
                    ErrorCard(error)
                }
                if (!mConnected && mProfile == null) ConnectCard()
                if (mProfile != null) {
                    ProfileCard()
                    ContributionCard()
                    FilterPills()
                    ListSection()
                } else if (mConnected && mLoading) {
                    LoadingCard()
                }
            }

            mDetail?.let { DetailSheet(it) }
            if (mMoreOpen) MoreSheet()
            BottomNav()
            mPrompt?.let { PromptDialog(it) }
        }
    }

    @Composable
    private fun Header() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = when {
                    mConnected -> "GH CLI · @${login()}"
                    mPublicLogin != null -> "GH CLI · @${mPublicLogin}"
                    else -> "GH CLI · BELUM TERHUBUNG"
                }
                Text(label.uppercase(Locale.US), color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, letterSpacing = 0.5.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("GitHub", color = onSurface, fontSize = 32.sp, lineHeight = 36.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.75).sp)
            }
            val rotation = if (mLoading) {
                val transition = rememberInfiniteTransition(label = "sync")
                val value by transition.animateFloat(
                    initialValue = 0f, targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        tween(900, easing = LinearEasing), RepeatMode.Restart),
                    label = "syncRotation")
                value
            } else 0f
            Row(
                Modifier.clip(CircleShape)
                    .glassSurface(CircleShape, cornerRadius = 999.dp)
                    .clickable(role = Role.Button) { if (!mLoading) loadAll() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_refresh),
                    contentDescription = "Sinkron", tint = Color.White,
                    modifier = Modifier.size(16.dp).rotate(rotation))
                Text(mSyncLabel, color = onSurface, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, maxLines = 1)
            }
        }
    }

    @Composable
    private fun ConnectCard() {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Belum terhubung ke GitHub", color = onSurface, fontSize = 17.sp,
                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
            Text("Hubungkan akun untuk melihat repo, pull request, dan issue kamu. " +
                "Atau lihat profil publik siapa pun tanpa login.",
                color = onVariant, fontSize = 13.sp, fontFamily = Kaimux2026.Sans)
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).background(Color.White, CircleShape)
                    .clickable(role = Role.Button) {
                        startActivity(Intent(this@GitHubActivity,
                            GitHubConnectActivity::class.java))
                    }
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_github),
                    contentDescription = null, tint = Color(0xFF141313),
                    modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Hubungkan Akun", color = Color(0xFF141313), fontSize = 14.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(surfaceLow, RoundedCornerShape(16.dp))
                    .border(1.dp, outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("@", color = onVariant, fontSize = 14.sp, fontFamily = Kaimux2026.Mono)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f)) {
                    if (mPublicInput.isEmpty())
                        Text("username publik…", color = onVariant.copy(alpha = 0.7f),
                            fontSize = 14.sp, fontFamily = Kaimux2026.Sans)
                    BasicTextField(
                        value = mPublicInput,
                        onValueChange = { mPublicInput = it.trim() },
                        singleLine = true,
                        textStyle = TextStyle(color = onSurface, fontSize = 14.sp,
                            fontFamily = Kaimux2026.Sans),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(CircleShape)
                    .background(surfaceContainer, CircleShape)
                    .border(1.dp, outlineVariant, CircleShape)
                    .clickable(role = Role.Button) {
                        val user = mPublicInput.trim()
                        if (user.isNotEmpty()) {
                            mPublicLogin = user
                            mProfile = null
                            loadAll()
                        }
                    }
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text("Lihat Profil Publik", color = onSurface, fontSize = 14.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
            }
            if (mLoading) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = Color.White,
                        modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Memuat data publik…", color = onVariant, fontSize = 13.sp,
                        fontFamily = Kaimux2026.Sans)
                }
            }
        }
    }

    @Composable
    private fun LoadingCard() {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
            Text("Memuat data GitHub…", color = onVariant, fontSize = 14.sp,
                fontFamily = Kaimux2026.Sans)
        }
    }

    @Composable
    private fun ErrorCard(message: String) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .clickable(role = Role.Button) { loadAll() }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Gagal memuat", color = onSurface, fontSize = 15.sp,
                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
            Text(message, color = onVariant, fontSize = 13.sp,
                fontFamily = Kaimux2026.Sans)
            Text("Ketuk untuk coba lagi", color = onVariant, fontSize = 12.sp,
                fontFamily = Kaimux2026.Mono)
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun ProfileCard() {
        val profile = mProfile ?: return
        val login = clean(profile.optString("login"))
        val name = clean(profile.optString("name")).ifEmpty { login }
        val bio = clean(profile.optString("bio"))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .combinedClickable(
                    role = Role.Button,
                    onClick = { },
                    onLongClick = { showProfileMenu() }
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape)
                        .background(surfaceContainer, CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val avatar = mAvatar
                    if (avatar != null) {
                        Image(
                            bitmap = avatar.asImageBitmap(),
                            contentDescription = "Avatar @$login",
                            contentScale = ContentScale.Crop,
                            colorFilter = ColorFilter.colorMatrix(
                                ColorMatrix().apply { setToSaturation(0f) }),
                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                        )
                    } else {
                        Icon(painterResource(R.drawable.ic_kaimux_github),
                            contentDescription = null, tint = onVariant,
                            modifier = Modifier.size(28.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, color = onSurface, fontSize = 20.sp, lineHeight = 24.sp,
                        fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("@$login", color = onVariant, fontSize = 13.sp,
                        fontFamily = Kaimux2026.Mono, maxLines = 1)
                    if (bio.isNotEmpty())
                        Text(bio, color = onVariant, fontSize = 13.sp, lineHeight = 17.sp,
                            fontFamily = Kaimux2026.Sans, maxLines = 3,
                            overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .glassSurface(CircleShape, cornerRadius = 999.dp)
                        .clickable(role = Role.Button) { showProfileMenu() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("⋯", color = onSurface, fontSize = 18.sp,
                        fontFamily = Kaimux2026.Sans)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                StatCell("Repositori", profile.optInt("public_repos", 0),
                    Modifier.weight(1f))
                StatCell("Pengikut", profile.optInt("followers", 0),
                    Modifier.weight(1f))
                StatCell("Mengikuti", profile.optInt("following", 0),
                    Modifier.weight(1f))
            }
            if (!mConnected)
                Text("Mode publik · hanya baca, tanpa login", color = onVariant,
                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono)
            if (mStarred)
                Text("Menampilkan repo berbintang", color = onVariant,
                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono)
        }
    }

    @Composable
    private fun StatCell(label: String, value: Int, modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(IdFormat.number(value.toLong()).toString(), color = onSurface, fontSize = 18.sp,
                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold)
            Text(label, color = onVariant, fontSize = 11.sp,
                fontFamily = Kaimux2026.Mono)
        }
    }

    @Composable
    private fun ContributionCard() {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Kontribusi", color = onSurface, fontSize = 16.sp,
                        fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                    Text(mContribNote ?: "memuat…", color = onVariant, fontSize = 11.sp,
                        fontFamily = Kaimux2026.Mono, maxLines = 2)
                }
                mContribTotal?.let { total ->
                    Column(horizontalAlignment = Alignment.End) {
                        Text(IdFormat.number(total.toLong()).toString(), color = onSurface,
                            fontSize = 22.sp, fontFamily = Kaimux2026.Sans,
                            fontWeight = FontWeight.Bold)
                        Text("total", color = onVariant, fontSize = 11.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                }
            }
            val weeks = mContribWeeks
            if (weeks != null) {
                val max = weeks.flatten().maxOrNull()?.coerceAtLeast(1) ?: 1
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    weeks.forEach { week ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            week.forEach { count ->
                                val alpha = when {
                                    count == 0 -> 0.08f
                                    count * 4 <= max -> 0.35f
                                    count * 2 <= max -> 0.55f
                                    count * 4 <= max * 3 -> 0.8f
                                    else -> 1f
                                }
                                Box(
                                    Modifier.size(14.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.White.copy(alpha = alpha))
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Streak ${streak()} hari", color = onVariant, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                    Text("Jarang", color = onVariant, fontSize = 11.sp,
                        fontFamily = Kaimux2026.Mono)
                    Spacer(Modifier.width(6.dp))
                    listOf(0.08f, 0.35f, 0.55f, 0.8f, 1f).forEach { alpha ->
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = alpha)))
                        Spacer(Modifier.width(3.dp))
                    }
                    Text("Aktif", color = onVariant, fontSize = 11.sp,
                        fontFamily = Kaimux2026.Mono)
                }
            } else if (mContribNote != null) {
                Text("Data kontribusi tidak tersedia untuk akun ini.",
                    color = onVariant, fontSize = 13.sp, fontFamily = Kaimux2026.Sans)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = Color.White,
                        modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Memuat kontribusi…", color = onVariant, fontSize = 13.sp,
                        fontFamily = Kaimux2026.Sans)
                }
            }
        }
    }

    @Composable
    private fun FilterPills() {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Filter.entries.forEach { filter ->
                val active = filter == mFilter
                Text(
                    filter.label,
                    color = if (active) Color(0xFF141313) else onSurface,
                    fontSize = 13.sp, fontFamily = Kaimux2026.Sans,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.clip(CircleShape)
                        .background(if (active) Color.White else surfaceContainer, CircleShape)
                        .border(1.dp, if (active) Color.White else outlineVariant, CircleShape)
                        .clickable(role = Role.Button) { mFilter = filter }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }
    }

    @Composable
    private fun ListSection() {
        val items = visibleItems()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text("Repositori & Aktivitas", color = onSurface, fontSize = 17.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                Text("${items.size} item", color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono)
            }
            if (items.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_github),
                        contentDescription = null, tint = onVariant,
                        modifier = Modifier.size(28.dp))
                    Text(
                        when (mFilter) {
                            Filter.ALL -> "Belum ada aktivitas"
                            Filter.REPO -> "Tidak ada repositori"
                            Filter.PR -> "Tidak ada pull request terbuka"
                            Filter.ISSUE -> "Tidak ada issue terbuka"
                        },
                        color = onSurface, fontSize = 14.sp,
                        fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (mLoading) "Sedang memuat…" else "Data asli dari GitHub, kosong berarti memang kosong.",
                        color = onVariant, fontSize = 12.sp, fontFamily = Kaimux2026.Sans)
                }
            }
            items.forEach { item -> ItemCard(item) }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun ItemCard(item: Item) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                .combinedClickable(
                    role = Role.Button,
                    onClick = { openDetail(item) },
                    onLongClick = { showItemActions(item) }
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (item) {
                is Item.Repo -> {
                    val repo = item.json
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(clean(repo.optString("name")), color = onSurface,
                            fontSize = 16.sp, fontFamily = Kaimux2026.Sans,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Badge(if (repo.optBoolean("private", false)) "Private" else "Public")
                    }
                    val desc = clean(repo.optString("description"))
                    if (desc.isNotEmpty())
                        Text(desc, color = onVariant, fontSize = 13.sp, lineHeight = 17.sp,
                            fontFamily = Kaimux2026.Sans, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    val branch = clean(repo.optString("default_branch")).ifEmpty { "main" }
                    val updated = relativeIso(clean(repo.optString("updated_at")))
                    val language = clean(repo.optString("language"))
                    val stars = repo.optInt("stargazers_count", 0)
                    Text(
                        buildString {
                            append("⎇ $branch · $updated")
                            if (language.isNotEmpty()) append(" · $language")
                            if (stars > 0) append(" · Bintang $stars")
                        },
                        color = onVariant, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                is Item.Issue -> {
                    val issue = item.json
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${if (item.isPr) "PR" else "Issue"} #${issue.optInt("number")}",
                            color = onVariant, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                        Badge(when {
                            issue.optBoolean("draft", false) -> "Draft"
                            clean(issue.optString("state")) == "open" -> "Terbuka"
                            else -> clean(issue.optString("state"))
                        })
                    }
                    Text(clean(issue.optString("title")), color = onSurface,
                        fontSize = 15.sp, lineHeight = 19.sp,
                        fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val labels = toList(issue.optJSONArray("labels"))
                        .map { clean(it.optString("name")) }.filter { it.isNotEmpty() }
                    Text(
                        buildString {
                            append(repoFullNameOf(item))
                            append(" · ${relativeIso(clean(issue.optString("updated_at")))}")
                            if (labels.isNotEmpty()) append(" · ${labels.joinToString(", ")}")
                        },
                        color = onVariant, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    @Composable
    private fun Badge(text: String) {
        Text(text, color = onSurface, fontSize = 11.sp, fontFamily = Kaimux2026.Mono,
            modifier = Modifier.clip(CircleShape)
                .background(surfaceContainer, CircleShape)
                .border(1.dp, outlineVariant, CircleShape)
                .padding(horizontal = 8.dp, vertical = 3.dp))
    }

    private fun showItemActions(item: Item) {
        val fullName = repoFullNameOf(item)
        val cloneUrl = "https://github.com/$fullName.git"
        val options = listOf(
            "Pull / Clone di Terminal",
            "Review " + AgentSettings.agentName(this@GitHubActivity),
            "Buka di browser",
            "Salin URL clone",
            "Salin nama repo"
        )
        mPrompt = Prompt.Choice(fullName, options) { index ->
            when (index) {
                0 -> pullInShell(item)
                1 -> reviewAgnes(item)
                2 -> openUrl(clean(item.jsonUrl()))
                3 -> copy(cloneUrl)
                4 -> copy(fullName)
            }
        }
    }

    private fun Item.jsonUrl(): String = when (this) {
        is Item.Repo -> clean(json.optString("html_url"))
        is Item.Issue -> clean(json.optString("html_url"))
    }

    @Composable
    private fun DetailSheet(item: Item) {
        Box(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xFF1C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_kaimux_github),
                        contentDescription = null, tint = Color.White,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when (item) {
                                is Item.Repo -> clean(item.json.optString("name"))
                                is Item.Issue -> clean(item.json.optString("title"))
                            },
                            color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            when (item) {
                                is Item.Repo -> {
                                    val branch = clean(item.json.optString("default_branch"))
                                        .ifEmpty { "main" }
                                    "${repoFullNameOf(item)} · ⎇ $branch · " +
                                        relativeIso(clean(item.json.optString("updated_at")))
                                }
                                is Item.Issue ->
                                    "${repoFullNameOf(item)}#${item.json.optInt("number")} · " +
                                        relativeIso(clean(item.json.optString("updated_at")))
                            },
                            color = onVariant, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(surfaceContainer)
                            .clickable { mDetail = null },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup detail", tint = onVariant,
                            modifier = Modifier.size(16.dp))
                    }
                }
                val desc = when (item) {
                    is Item.Repo -> clean(item.json.optString("description"))
                    is Item.Issue -> ""
                }
                if (desc.isNotEmpty())
                    Text(desc, color = onVariant, fontSize = 13.sp, lineHeight = 17.sp,
                        fontFamily = Kaimux2026.Sans, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                Text(
                    if (item is Item.Repo) "COMMIT TERAKHIR" else "DESKRIPSI",
                    color = onVariant, fontSize = 11.sp, fontFamily = Kaimux2026.Mono)
                Box(
                    Modifier.fillMaxWidth().height(132.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF141313), RoundedCornerShape(16.dp))
                        .border(1.dp, outlineVariant, RoundedCornerShape(16.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    val mono = mDetailMono
                    if (mono == null) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(color = Color.White,
                                modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text("Memuat…", color = onVariant, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                        }
                    } else {
                        Text(mono, color = onSurface, fontSize = 12.sp, lineHeight = 17.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.weight(1f).clip(CircleShape)
                            .background(Color.White, CircleShape)
                            .clickable(role = Role.Button) { pullInShell(item) }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_terminal),
                            contentDescription = null, tint = Color(0xFF141313),
                            modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pull di Shell", color = Color(0xFF141313), fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                    Row(
                        Modifier.weight(1f).clip(CircleShape)
                            .background(surfaceContainer, CircleShape)
                            .border(1.dp, outlineVariant, CircleShape)
                            .clickable(role = Role.Button) { reviewAgnes(item) }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_sparkles),
                            contentDescription = null, tint = Color.White,
                            modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Review " + AgentSettings.agentName(this@GitHubActivity), color = onSurface, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                }
                if (item is Item.Repo) {
                    Row(
                        Modifier.fillMaxWidth().clip(CircleShape)
                            .background(surfaceContainer, CircleShape)
                            .border(1.dp, outlineVariant, CircleShape)
                            .clickable(role = Role.Button) {
                                val detail = Intent(this@GitHubActivity,
                                    GitHubRepoActivity::class.java)
                                detail.putExtra(GitHubRepoActivity.EXTRA_FULL_NAME,
                                    clean(item.json.optString("full_name")))
                                detail.putExtra(GitHubRepoActivity.EXTRA_DEFAULT_BRANCH,
                                    clean(item.json.optString("default_branch"))
                                        .ifEmpty { "main" })
                                detail.putExtra(GitHubRepoActivity.EXTRA_DESC,
                                    clean(item.json.optString("description")))
                                detail.putExtra(GitHubRepoActivity.EXTRA_HTML_URL,
                                    clean(item.json.optString("html_url")))
                                startActivity(detail)
                            }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text("Buka Repo Lengkap", color = onSurface, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                }
            }
        }
    }

    @Composable
    private fun BottomNav() {
        Box(Modifier.fillMaxSize().padding(bottom = 16.dp),
            contentAlignment = Alignment.BottomCenter) {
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
                                    0 -> navigateInstant(Intent(this@GitHubActivity,
                                        TermuxActivity::class.java))
                                    1 -> navigateInstant(Intent(this@GitHubActivity,
                                        KaimuxHomeActivity::class.java))
                                    else -> mMoreOpen = !mMoreOpen
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(icon), contentDescription = label,
                            tint = if (active) Color(0xFF141313) else onVariant,
                            modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun MoreSheet() {
        Box(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xFF1C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("MENU LAINNYA", color = onVariant, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(surfaceContainer)
                            .clickable { mMoreOpen = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup menu lainnya", tint = onVariant,
                            modifier = Modifier.size(16.dp))
                    }
                }
                val tiles = listOf(
                    Triple(R.drawable.ic_kaimux_folder, "File", false),
                    Triple(R.drawable.ic_kaimux_music_note, "Musik", false),
                    Triple(R.drawable.ic_kaimux_github, "GitHub", true),
                    Triple(R.drawable.ic_kaimux_smart_toy, AgentSettings.agentName(this@GitHubActivity), false),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", false),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", false),
                    Triple(R.drawable.ic_kaimux_key, "Brankas", false),
                    Triple(R.drawable.ic_kaimux_article, "Log", false),
                    Triple(R.drawable.ic_settings, "Setelan", false)
                )
                tiles.chunked(3).forEach { rowTiles ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowTiles.forEach { (icon, label, active) ->
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (active) Color.White else Color(0xBF201F1F))
                                    .border(1.dp, outlineVariant, RoundedCornerShape(20.dp))
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        when (label) {
                                            "File" -> navigateInstant(Intent(
                                                this@GitHubActivity,
                                                FileBrowserActivity::class.java))
                                            "Musik" -> navigateInstant(Intent(
                                                this@GitHubActivity, MusicActivity::class.java))
                                            AgentSettings.agentName(this@GitHubActivity) -> navigateInstant(Intent(
                                                this@GitHubActivity, AiActivity::class.java))
                                            "SFTP" -> startActivity(Intent(this@GitHubActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(this@GitHubActivity, SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(this@GitHubActivity, VaultActivity::class.java))
                                            "Log" -> startActivity(Intent(this@GitHubActivity, LogActivity::class.java))
                                            "Setelan" -> navigateInstant(Intent(
                                                this@GitHubActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                        }
                                    }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(painterResource(icon), contentDescription = label,
                                    tint = if (active) Color(0xFF141313) else Color.White,
                                    modifier = Modifier.size(18.dp))
                                Text(label,
                                    color = if (active) Color(0xFF141313) else onSurface,
                                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono, maxLines = 1)
                            }
                        }
                        if (rowTiles.size < 3) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    @Composable
    private fun PromptDialog(prompt: Prompt) {
        Dialog(onDismissRequest = { mPrompt = null }) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF1C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (prompt) {
                    is Prompt.Choice -> {
                        Text(prompt.title, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            prompt.options.forEachIndexed { index, option ->
                                Text(option, color = onSurface, fontSize = 14.sp,
                                    fontFamily = Kaimux2026.Sans,
                                    modifier = Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(role = Role.Button) {
                                            mPrompt = null
                                            prompt.onPick(index)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 12.dp))
                            }
                        }
                    }
                    is Prompt.Input -> {
                        var value by androidx.compose.runtime.remember(prompt) {
                            mutableStateOf(prompt.initial)
                        }
                        Text(prompt.title, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                        GlassInput(value, prompt.hint) { value = it }
                        DialogButtons(prompt.confirmLabel,
                            onCancel = { mPrompt = null },
                            onConfirm = {
                                val v = value.trim()
                                mPrompt = null
                                if (v.isNotEmpty()) prompt.onValue(v)
                            })
                    }
                    is Prompt.Confirm -> {
                        Text(prompt.title, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                        Text(prompt.message, color = onVariant, fontSize = 14.sp,
                            fontFamily = Kaimux2026.Sans)
                        DialogButtons(prompt.confirmLabel,
                            onCancel = { mPrompt = null },
                            onConfirm = { mPrompt = null; prompt.onConfirm() })
                    }
                    is Prompt.CreateRepo -> {
                        var name by androidx.compose.runtime.remember(prompt) {
                            mutableStateOf("")
                        }
                        var desc by androidx.compose.runtime.remember(prompt) {
                            mutableStateOf("")
                        }
                        var priv by androidx.compose.runtime.remember(prompt) {
                            mutableStateOf(false)
                        }
                        Text("Buat Repository Baru", color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                        GlassInput(name, "Nama repository (mis. my-project)") { name = it }
                        GlassInput(desc, "Deskripsi (opsional)") { desc = it }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .clickable(role = Role.Button) { priv = !priv }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(if (priv) R.drawable.ic_kaimux_check_circle else R.drawable.ic_kaimux_add_circle), contentDescription = null, tint = onSurface, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Private repository", color = onSurface, fontSize = 14.sp,
                                fontFamily = Kaimux2026.Sans)
                        }
                        DialogButtons("Buat",
                            onCancel = { mPrompt = null },
                            onConfirm = {
                                val n = name.trim()
                                mPrompt = null
                                if (n.isNotEmpty())
                                    prompt.onCreate(n, desc.trim(), priv)
                            })
                    }
                }
            }
        }
    }

    @Composable
    private fun GlassInput(value: String, hint: String, onChange: (String) -> Unit) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(surfaceLow, RoundedCornerShape(16.dp))
                .border(1.dp, outlineVariant, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            if (value.isEmpty()) Text(hint, color = onVariant.copy(alpha = 0.7f),
                fontSize = 14.sp, fontFamily = Kaimux2026.Sans)
            BasicTextField(
                value = value, onValueChange = onChange, singleLine = true,
                textStyle = TextStyle(color = onSurface, fontSize = 14.sp,
                    fontFamily = Kaimux2026.Sans),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    @Composable
    private fun DialogButtons(confirmLabel: String, onCancel: () -> Unit,
                              onConfirm: () -> Unit) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(getString(R.string.kaimux_cancel), color = onVariant, fontSize = 14.sp,
                fontFamily = Kaimux2026.Sans,
                modifier = Modifier.clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onCancel)
                    .padding(horizontal = 16.dp, vertical = 10.dp))
            Spacer(Modifier.width(8.dp))
            Text(confirmLabel, color = Color(0xFF141313), fontSize = 14.sp,
                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(Color.White, CircleShape)
                    .clickable(role = Role.Button, onClick = onConfirm)
                    .padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }

    // ---------- helpers ----------

    private fun clean(value: String?): String =
        if (value == null || value == "null") "" else value.trim()

    private fun toList(arr: JSONArray?): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun relativeIso(iso: String): String {
        if (iso.isEmpty()) return ""
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            val then = fmt.parse(iso)?.time ?: return iso.take(10)
            val diff = (System.currentTimeMillis() - then) / 1000
            when {
                diff < 60 -> "baru saja"
                diff < 3600 -> "${diff / 60} mnt lalu"
                diff < 86400 -> "${diff / 3600} jam lalu"
                diff < 86400 * 30 -> "${diff / 86400} hari lalu"
                diff < 86400 * 365 -> "${diff / (86400 * 30)} bln lalu"
                else -> "${diff / (86400 * 365)} thn lalu"
            }
        } catch (e: Exception) {
            iso.take(10)
        }
    }
}

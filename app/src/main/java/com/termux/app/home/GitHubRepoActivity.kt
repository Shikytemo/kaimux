package com.termux.app.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.TermuxActivity
import org.json.JSONArray
import org.json.JSONObject

class GitHubRepoActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FULL_NAME = "full_name"
        const val EXTRA_DEFAULT_BRANCH = "default_branch"
        const val EXTRA_DESC = "description"
        const val EXTRA_HTML_URL = "html_url"
    }

    private var mFullName = ""
    private var mHtmlUrl = ""
    private var mDescription by mutableStateOf("")
    private var mBranch by mutableStateOf("main")
    private var mBranches by mutableStateOf<List<String>>(emptyList())
    private var mStarred by mutableStateOf(false)
    private var mStarsCount by mutableStateOf(0)
    private var mForksCount by mutableStateOf(0)
    private var mIsPrivate by mutableStateOf(false)
    private var mLanguage by mutableStateOf("")

    private var mTab by mutableStateOf("code")
    private var mLoading by mutableStateOf(false)
    private var mError by mutableStateOf<String?>(null)

    private var mPath by mutableStateOf("")
    private var mTreeItems by mutableStateOf<List<JSONObject>>(emptyList())
    private var mReadme by mutableStateOf<String?>(null)
    private var mViewingFile by mutableStateOf<Pair<String, String>?>(null)

    private var mCommits by mutableStateOf<List<JSONObject>>(emptyList())
    private var mIssues by mutableStateOf<List<JSONObject>>(emptyList())
    private var mIssueState by mutableStateOf("open")
    private var mSelectedIssue by mutableStateOf<JSONObject?>(null)
    private var mIssueComments by mutableStateOf<List<JSONObject>>(emptyList())
    private var mShowNewIssue by mutableStateOf(false)

    private var mPulls by mutableStateOf<List<JSONObject>>(emptyList())
    private var mPullState by mutableStateOf("open")
    private var mWorkflows by mutableStateOf<List<JSONObject>>(emptyList())
    private var mReleases by mutableStateOf<List<JSONObject>>(emptyList())
    private var mShowBranches by mutableStateOf(false)

    private val bg = Kaimux2026.Bg
    private val surface = Kaimux2026.Surface
    private val surfaceHigh = Kaimux2026.SurfaceHigh
    private val hairline = Kaimux2026.Hairline
    private val accent = Kaimux2026.Accent
    private val textMain = Kaimux2026.TextMain
    private val textDim = Kaimux2026.TextDim

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mFullName = intent.getStringExtra(EXTRA_FULL_NAME).orEmpty()
        if (mFullName.isEmpty()) {
            finish()
            return
        }
        mBranch = intent.getStringExtra(EXTRA_DEFAULT_BRANCH)?.ifBlank { "main" } ?: "main"
        mDescription = intent.getStringExtra(EXTRA_DESC).orEmpty()
        mHtmlUrl = intent.getStringExtra(EXTRA_HTML_URL)
            ?.ifBlank { "https://github.com/$mFullName" } ?: "https://github.com/$mFullName"

        loadOverview()
        setContent { RepoScreen() }
    }

    private fun token(): String = GitHubAuth.getToken(this).orEmpty()

    private fun loadOverview() {
        val tok = token()
        GitHubClient.getRepoDetail(tok, mFullName, object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                val obj = result as? JSONObject ?: return
                mDescription = obj.optString("description", mDescription)
                mStarsCount = obj.optInt("stargazers_count", 0)
                mForksCount = obj.optInt("forks_count", 0)
                mIsPrivate = obj.optBoolean("private", false)
                mLanguage = obj.optString("language", "")
                val def = obj.optString("default_branch", mBranch)
                if (def.isNotEmpty() && mPath.isEmpty()) mBranch = def
            }
            override fun onError(message: String?) {}
        })
        GitHubClient.isStarred(tok, mFullName, object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) { mStarred = true }
            override fun onError(message: String?) { mStarred = false }
        })
        GitHubClient.getBranches(tok, mFullName, object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                val arr = result as? JSONArray ?: return
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotEmpty() }?.let { list.add(it) }
                }
                mBranches = list
            }
            override fun onError(message: String?) {}
        })
    }

    private fun loadTab(tab: String) {
        val tok = token()
        mLoading = true
        mError = null
        when (tab) {
            "code" -> {
                GitHubClient.getContents(tok, mFullName, mPath, mBranch, object : GitHubClient.Callback {
                    override fun onSuccess(result: Any?) {
                        mLoading = false
                        val arr = result as? JSONArray ?: JSONArray()
                        val items = mutableListOf<JSONObject>()
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { items.add(it) }
                        }
                        items.sortWith(compareBy<JSONObject> { it.optString("type") != "dir" }
                            .thenBy { it.optString("name").lowercase() })
                        mTreeItems = items
                    }
                    override fun onError(message: String?) {
                        mLoading = false
                        mError = message
                    }
                })
                if (mPath.isEmpty()) {
                    GitHubClient.getReadme(tok, mFullName, mBranch, object : GitHubClient.Callback {
                        override fun onSuccess(result: Any?) {
                            val obj = result as? JSONObject ?: return
                            mReadme = decodeBase64(obj.optString("content"))
                        }
                        override fun onError(message: String?) { mReadme = null }
                    })
                } else {
                    mReadme = null
                }
            }
            "commits" -> GitHubClient.getCommits(tok, mFullName, mBranch, object : GitHubClient.Callback {
                override fun onSuccess(result: Any?) {
                    mLoading = false
                    mCommits = toList(result as? JSONArray)
                }
                override fun onError(message: String?) { mLoading = false; mError = message }
            })
            "issues" -> GitHubClient.getIssues(tok, mFullName, mIssueState, object : GitHubClient.Callback {
                override fun onSuccess(result: Any?) {
                    mLoading = false
                    mIssues = toList(result as? JSONArray).filter { !it.has("pull_request") }
                }
                override fun onError(message: String?) { mLoading = false; mError = message }
            })
            "pulls" -> GitHubClient.getPulls(tok, mFullName, mPullState, object : GitHubClient.Callback {
                override fun onSuccess(result: Any?) {
                    mLoading = false
                    mPulls = toList(result as? JSONArray)
                }
                override fun onError(message: String?) { mLoading = false; mError = message }
            })
            "actions" -> {
                GitHubClient.getWorkflowRuns(tok, mFullName, object : GitHubClient.Callback {
                    override fun onSuccess(result: Any?) {
                        mLoading = false
                        val obj = result as? JSONObject
                        mWorkflows = toList(obj?.optJSONArray("workflow_runs"))
                    }
                    override fun onError(message: String?) { mLoading = false; mError = message }
                })
                GitHubClient.getReleases(tok, mFullName, object : GitHubClient.Callback {
                    override fun onSuccess(result: Any?) { mReleases = toList(result as? JSONArray) }
                    override fun onError(message: String?) {}
                })
            }
        }
    }

    private fun openFile(path: String) {
        mLoading = true
        GitHubClient.getContents(token(), mFullName, path, mBranch, object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                mLoading = false
                val obj = result as? JSONObject ?: return
                val text = decodeBase64(obj.optString("content"))
                mViewingFile = path to text
            }
            override fun onError(message: String?) {
                mLoading = false
                Toast.makeText(this@GitHubRepoActivity, message ?: "Gagal memuat file", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun decodeBase64(raw: String): String {
        if (raw.isEmpty()) return ""
        return try {
            val clean = raw.replace("\n", "").replace("\r", "")
            String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Exception) { "" }
    }

    private fun toList(arr: JSONArray?): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun cloneToTerminal() {
        val cmd = "mkdir -p ~/projects && cd ~/projects && kaimux-github clone $mFullName"
        val intent = Intent(this, TermuxActivity::class.java)
        intent.putExtra(TermuxActivity.EXTRA_QUICK_COMMAND, cmd)
        startActivity(intent)
    }

    private fun toggleStar() {
        val next = !mStarred
        GitHubClient.setStarred(token(), mFullName, next, object : GitHubClient.Callback {
            override fun onSuccess(result: Any?) {
                mStarred = next
                mStarsCount = (mStarsCount + if (next) 1 else -1).coerceAtLeast(0)
            }
            override fun onError(message: String?) {
                Toast.makeText(this@GitHubRepoActivity, message ?: "Gagal", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("github", text))
        Toast.makeText(this, "Disalin", Toast.LENGTH_SHORT).show()
    }

    @Composable
    private fun RepoScreen() {
        LaunchedEffect(mTab, mPath, mBranch, mIssueState, mPullState) {
            loadTab(mTab)
        }
        MaterialTheme(
            colorScheme = Kaimux2026.ColorScheme,
            typography = Kaimux2026.Typography
        ) {
            Box(Modifier.fillMaxSize()) {
                Kaimux2026.AmbientBackdrop()
                Column(Modifier.fillMaxSize()) {
                    // Header
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { finish() }) {
                            Icon(painterResource(R.drawable.ic_kaimux_arrow_back),
                                contentDescription = null, tint = textMain, modifier = Modifier.size(22.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                mFullName, color = textMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                buildString {
                                    append(if (mIsPrivate) "Private" else "Public")
                                    if (mLanguage.isNotEmpty()) append(" · $mLanguage")
                                    append(" · Bintang $mStarsCount · Fork $mForksCount")
                                },
                                color = textDim, fontSize = 11.sp, maxLines = 1
                            )
                        }
                        IconButton(onClick = { toggleStar() }) {
                            Icon(
                                painterResource(if (mStarred) R.drawable.ic_kaimux_heart_filled else R.drawable.ic_kaimux_heart),
                                contentDescription = "Star",
                                tint = if (mStarred) accent else textDim,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = {
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(mHtmlUrl))) }
                        }) {
                            Icon(painterResource(R.drawable.ic_kaimux_github),
                                contentDescription = "Browser", tint = textDim, modifier = Modifier.size(20.dp))
                        }
                    }

                    if (mDescription.isNotEmpty()) {
                        Text(
                            mDescription, color = textDim, fontSize = 13.sp, lineHeight = 18.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }

                    // Action Pills: Branch + Clone + Ask AI
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Pill("⎇ $mBranch ▾", surfaceHigh, accent) { mShowBranches = true }
                        Pill("Clone ke Termux", accent, bg) { cloneToTerminal() }
                        Pill("Tanya Agent", surfaceHigh, textMain) {
                            val i = Intent(this@GitHubRepoActivity, AiActivity::class.java)
                            i.action = Intent.ACTION_SEND
                            i.putExtra(Intent.EXTRA_TEXT, "Analisa repo GitHub $mFullName (branch $mBranch)")
                            startActivity(i)
                        }
                    }

                    // Tabs
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "code" to "Code",
                            "commits" to "Commits",
                            "issues" to "Issues",
                            "pulls" to "PRs",
                            "actions" to "Actions & Releases"
                        ).forEach { (id, label) ->
                            val active = mTab == id
                            Pill(label, if (active) textMain else surface, if (active) bg else textDim) {
                                mTab = id
                            }
                        }
                    }

                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            mLoading && mTreeItems.isEmpty() && mCommits.isEmpty() -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                                }
                            }
                            mError != null -> {
                                Text(mError.orEmpty(), color = Color(0xFFFCA5A5), fontSize = 13.sp,
                                    modifier = Modifier.padding(20.dp))
                            }
                            mTab == "code" -> CodeTab()
                            mTab == "commits" -> CommitsTab()
                            mTab == "issues" -> IssuesTab()
                            mTab == "pulls" -> PullsTab()
                            mTab == "actions" -> ActionsTab()
                        }
                    }
                }

                if (mShowBranches) BranchSheet()
                mViewingFile?.let { (path, content) -> FileViewerDialog(path, content) }
                mSelectedIssue?.let { IssueDetailDialog(it) }
                if (mShowNewIssue) NewIssueDialog()
            }
        }
    }

    @Composable
    private fun Pill(label: String, bgCol: Color, txtCol: Color, onClick: () -> Unit) {
        Box(
            Modifier.clip(RoundedCornerShape(999.dp))
                .background(bgCol)
                .border(1.dp, hairline, RoundedCornerShape(999.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(label, color = txtCol, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }

    @Composable
    private fun CodeTab() {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (mPath.isNotEmpty()) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(surfaceHigh)
                            .clickable {
                                mPath = if (mPath.contains("/")) mPath.substringBeforeLast("/") else ""
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(".. / $mPath", color = accent, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            items(mTreeItems) { item ->
                val isDir = item.optString("type") == "dir"
                val name = item.optString("name")
                val path = item.optString("path")
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(surface)
                        .border(1.dp, hairline, RoundedCornerShape(12.dp))
                        .clickable {
                            if (isDir) mPath = path else openFile(path)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(if (isDir) R.drawable.ic_kaimux_folder else R.drawable.ic_kaimux_file), contentDescription = null, tint = textDim, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(name, color = textMain, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (!isDir) {
                        Text(IdFormat.bytes(item.optLong("size", 0)), color = textDim, fontSize = 11.sp)
                    }
                }
            }
            mReadme?.takeIf { it.isNotBlank() }?.let { readme ->
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(surface)
                            .border(1.dp, hairline, RoundedCornerShape(16.dp))
                            .padding(16.dp)
                    ) {
                        Text("README.md", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text(readme.take(8000), color = textMain, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun CommitsTab() {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            items(mCommits) { c ->
                val sha = c.optString("sha").take(7)
                val commit = c.optJSONObject("commit")
                val msg = commit?.optString("message").orEmpty().lineSequence().firstOrNull().orEmpty()
                val author = commit?.optJSONObject("author")?.optString("name").orEmpty()
                val date = commit?.optJSONObject("author")?.optString("date").orEmpty().take(10)
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(surface)
                        .border(1.dp, hairline, RoundedCornerShape(14.dp))
                        .clickable { copyText(c.optString("sha")) }
                        .padding(14.dp)
                ) {
                    Text(msg, color = textMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text("$sha · $author · $date", color = textDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    @Composable
    private fun IssuesTab() {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Pill("Open", if (mIssueState == "open") textMain else surface,
                    if (mIssueState == "open") bg else textDim) { mIssueState = "open" }
                Spacer(Modifier.width(8.dp))
                Pill("Closed", if (mIssueState == "closed") textMain else surface,
                    if (mIssueState == "closed") bg else textDim) { mIssueState = "closed" }
                Spacer(Modifier.weight(1f))
                Pill("+ Buat Issue", accent, bg) { mShowNewIssue = true }
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(mIssues) { issue ->
                    val num = issue.optInt("number")
                    val title = issue.optString("title")
                    val user = issue.optJSONObject("user")?.optString("login").orEmpty()
                    val comments = issue.optInt("comments", 0)
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(surface)
                            .border(1.dp, hairline, RoundedCornerShape(14.dp))
                            .clickable {
                                mSelectedIssue = issue
                                mIssueComments = emptyList()
                                GitHubClient.getIssueComments(token(), mFullName, num, object : GitHubClient.Callback {
                                    override fun onSuccess(result: Any?) {
                                        mIssueComments = toList(result as? JSONArray)
                                    }
                                    override fun onError(message: String?) {}
                                })
                            }
                            .padding(14.dp)
                    ) {
                        Text("#$num $title", color = textMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text("@$user · $comments komentar", color = textDim, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun PullsTab() {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Pill("Open", if (mPullState == "open") textMain else surface,
                    if (mPullState == "open") bg else textDim) { mPullState = "open" }
                Spacer(Modifier.width(8.dp))
                Pill("Closed", if (mPullState == "closed") textMain else surface,
                    if (mPullState == "closed") bg else textDim) { mPullState = "closed" }
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(mPulls) { pr ->
                    val num = pr.optInt("number")
                    val title = pr.optString("title")
                    val user = pr.optJSONObject("user")?.optString("login").orEmpty()
                    val head = pr.optJSONObject("head")?.optString("ref").orEmpty()
                    val base = pr.optJSONObject("base")?.optString("ref").orEmpty()
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(surface)
                            .border(1.dp, hairline, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Text("#$num $title", color = textMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text("@$user · $head → $base", color = textDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        if (mPullState == "open") {
                            Spacer(Modifier.height(8.dp))
                            Pill("Merge PR", accent, bg) {
                                GitHubClient.mergePull(token(), mFullName, num, "merge", object : GitHubClient.Callback {
                                    override fun onSuccess(result: Any?) {
                                        Toast.makeText(this@GitHubRepoActivity, "PR #$num di-merge!", Toast.LENGTH_SHORT).show()
                                        loadTab("pulls")
                                    }
                                    override fun onError(message: String?) {
                                        Toast.makeText(this@GitHubRepoActivity, message ?: "Gagal merge", Toast.LENGTH_LONG).show()
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ActionsTab() {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                Text("WORKFLOW RUNS", color = textDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp))
            }
            if (mWorkflows.isEmpty()) {
                item { Text("Belum ada workflow run.", color = textDim, fontSize = 13.sp) }
            }
            items(mWorkflows) { run ->
                val name = run.optString("name")
                val status = run.optString("conclusion").ifEmpty { run.optString("status") }
                val branch = run.optString("head_branch")
                val badgeCol = when (status) {
                    "success" -> accent
                    "failure" -> Color(0xFFFCA5A5)
                    else -> textDim
                }
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(surface)
                        .border(1.dp, hairline, RoundedCornerShape(14.dp))
                        .clickable {
                            runCatching {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(run.optString("html_url"))))
                            }
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, color = textMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("branch: $branch", color = textDim, fontSize = 12.sp)
                    }
                    Text(status, color = badgeCol, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
            item {
                Text("RELEASES", color = textDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            }
            if (mReleases.isEmpty()) {
                item { Text("Belum ada release.", color = textDim, fontSize = 13.sp) }
            }
            items(mReleases) { rel ->
                val tag = rel.optString("tag_name")
                val title = rel.optString("name").ifEmpty { tag }
                val assets = rel.optJSONArray("assets")
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(surface)
                        .border(1.dp, hairline, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Text("$title ($tag)", color = textMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (assets != null && assets.length() > 0) {
                        Spacer(Modifier.height(6.dp))
                        for (i in 0 until minOf(assets.length(), 4)) {
                            val asset = assets.optJSONObject(i) ?: continue
                            val aName = asset.optString("name")
                            val dl = asset.optString("browser_download_url")
                            Text(
                                "Unduh $aName (${IdFormat.bytes(asset.optLong("size", 0))})",
                                color = accent, fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 3.dp).clickable {
                                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dl))) }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun BranchSheet() {
        AlertDialog(
            onDismissRequest = { mShowBranches = false },
            containerColor = surface,
            title = { Text("Pilih Branch", color = textMain) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    mBranches.forEach { b ->
                        Text(
                            b,
                            color = if (b == mBranch) accent else textMain,
                            fontSize = 14.sp, fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    mBranch = b
                                    mPath = ""
                                    mShowBranches = false
                                }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { mShowBranches = false }) { Text("Tutup") } }
        )
    }

    @Composable
    private fun FileViewerDialog(path: String, content: String) {
        AlertDialog(
            onDismissRequest = { mViewingFile = null },
            containerColor = surface,
            title = { Text(path, color = textMain, fontSize = 14.sp, fontFamily = FontFamily.Monospace) },
            text = {
                Text(
                    content.take(12000), color = Kaimux2026.TextMain, fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace, lineHeight = 17.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { copyText(content) }) { Text("Salin") }
                    TextButton(onClick = { mViewingFile = null }) { Text("Tutup") }
                }
            }
        )
    }

    @Composable
    private fun IssueDetailDialog(issue: JSONObject) {
        var commentDraft by androidx.compose.runtime.remember { mutableStateOf("") }
        val num = issue.optInt("number")
        val state = issue.optString("state", "open")
        AlertDialog(
            onDismissRequest = { mSelectedIssue = null },
            containerColor = surface,
            title = { Text("#$num ${issue.optString("title")}", color = textMain, fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(issue.optString("body").ifBlank { "(tanpa deskripsi)" }, color = textMain, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    mIssueComments.forEach { c ->
                        val author = c.optJSONObject("user")?.optString("login").orEmpty()
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(10.dp)).background(surfaceHigh).padding(10.dp)
                        ) {
                            Text("@$author", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(c.optString("body"), color = textMain, fontSize = 12.sp)
                        }
                    }
                    OutlinedTextField(
                        value = commentDraft, onValueChange = { commentDraft = it },
                        label = { Text("Tulis komentar") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        val nextState = if (state == "open") "closed" else "open"
                        GitHubClient.updateIssueState(token(), mFullName, num, nextState, object : GitHubClient.Callback {
                            override fun onSuccess(result: Any?) {
                                mSelectedIssue = null
                                loadTab("issues")
                            }
                            override fun onError(message: String?) {}
                        })
                    }) { Text(if (state == "open") "Tutup Issue" else "Buka Lagi") }
                    TextButton(onClick = {
                        if (commentDraft.isBlank()) return@TextButton
                        GitHubClient.addIssueComment(token(), mFullName, num, commentDraft, object : GitHubClient.Callback {
                            override fun onSuccess(result: Any?) {
                                commentDraft = ""
                                mSelectedIssue = null
                                loadTab("issues")
                            }
                            override fun onError(message: String?) {}
                        })
                    }) { Text("Kirim") }
                }
            },
            dismissButton = { TextButton(onClick = { mSelectedIssue = null }) { Text("Tutup") } }
        )
    }

    @Composable
    private fun NewIssueDialog() {
        var title by androidx.compose.runtime.remember { mutableStateOf("") }
        var body by androidx.compose.runtime.remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { mShowNewIssue = false },
            containerColor = surface,
            title = { Text("Buat Issue Baru", color = textMain) },
            text = {
                Column {
                    OutlinedTextField(title, { title = it }, label = { Text("Judul") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(body, { body = it }, label = { Text("Deskripsi") },
                        minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isBlank()) return@TextButton
                    GitHubClient.createIssue(token(), mFullName, title.trim(), body, object : GitHubClient.Callback {
                        override fun onSuccess(result: Any?) {
                            mShowNewIssue = false
                            loadTab("issues")
                        }
                        override fun onError(message: String?) {
                            Toast.makeText(this@GitHubRepoActivity, message ?: "Gagal", Toast.LENGTH_SHORT).show()
                        }
                    })
                }) { Text("Buat") }
            },
            dismissButton = { TextButton(onClick = { mShowNewIssue = false }) { Text("Batal") } }
        )
    }
}

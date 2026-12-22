package com.termux.app.home

import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.termux.R
import com.termux.shared.activity.media.AppCompatActivityUtils
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.theme.NightMode
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.Locale

/**
 * Files, exact Stitch Monochrome Glass design: storage label, breadcrumb
 * pill, search, type filter pills, pinned workspaces, directory list,
 * preview sheet with real syntax highlighting, floating glass nav pill
 * (Terminal, Home, Lainnya) and the clean 5-tile Menu Lainnya sheet.
 * Every control is wired to the real filesystem; no dummy data.
 */
class FileBrowserActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_START_PATH = "com.termux.app.home.EXTRA_START_PATH"
        private const val PREVIEW_MAX_BYTES = 64 * 1024
    }

    private enum class Filter(val label: String) {
        ALL("Semua"), FOLDER("Folder"), CODE("Kode"), CONFIG("Konfig"), MEDIA("Media")
    }

    private data class FileItem(
        val file: File,
        val childCount: Int?,
        val kind: Filter?,
        val badge: String
    )

    private data class Pinned(
        val dir: File,
        val name: String,
        val typeLabel: String,
        val icon: Int,
        val count: Int?,
        val sub: String
    )

    private data class Preview(
        val file: File,
        val meta: String,
        val body: AnnotatedString,
        val isText: Boolean,
        val plainForAgnes: String
    )

    private sealed class Prompt {
        data class Input(val title: String, val initial: String, val hint: String,
                         val allowPath: Boolean, val onValue: (String) -> Unit) : Prompt()
        data class Confirm(val title: String, val message: String,
                           val confirmLabel: String, val onConfirm: () -> Unit) : Prompt()
        data class Choice(val title: String, val options: List<String>,
                          val onPick: (Int) -> Unit) : Prompt()
        data class Info(val title: String, val message: String) : Prompt()
    }

    // Palette persis token HTML Stitch.
    private val bg = Color(0xFF0E0E0E)
    private val surfaceLow = Color(0xFF1C1B1B)
    private val surfaceContainer = Color(0xFF201F1F)
    private val surfaceHigh = Color(0xFF2B2A2A)
    private val surfaceHighest = Color(0xFF353434)
    private val onSurface = Color(0xFFF4F0EF)
    private val onVariant = Color(0xFFC4C7C7)
    private val outline = Color(0xFF8E9192)
    private val outlineVariant = Color(0xFF353434)

    private var mCurrentDir by mutableStateOf<File?>(null)
    private var mStartDir: File? = null
    private var mItems by mutableStateOf<List<FileItem>>(emptyList())
    private var mPinned by mutableStateOf<List<Pinned>>(emptyList())
    private var mLoading by mutableStateOf(false)
    private var mQuery by mutableStateOf("")
    private var mFilter by mutableStateOf(Filter.ALL)
    private var mMoreOpen by mutableStateOf(false)
    private var mPreview by mutableStateOf<Preview?>(null)
    private var mPreviewLoading by mutableStateOf<File?>(null)
    private var mPrompt by mutableStateOf<Prompt?>(null)
    private var mUploading by mutableStateOf(false)
    private var mLoadGen = 0

    private val mUploadPicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNullOrEmpty()) return@registerForActivityResult
            copyUploads(ArrayList(uris))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Kaimux2026.applyGlassOverlay(this)
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true)
        KaimuxSystemBars.apply(this)

        val requested = savedInstanceState?.getString("current_dir")
            ?: intent?.getStringExtra(EXTRA_START_PATH)
        var start = if (requested.isNullOrEmpty()) null else File(requested)
        if (start == null || !start.isDirectory) start = File(TermuxConstants.TERMUX_HOME_DIR_PATH)
        if (!start.isDirectory) start = filesDir
        val savedStart = savedInstanceState?.getString("start_dir")?.let { File(it) }
        mStartDir = if (savedStart != null && savedStart.isDirectory) savedStart else start

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    mPreview != null || mPreviewLoading != null -> {
                        mPreview = null; mPreviewLoading = null
                    }
                    mMoreOpen -> mMoreOpen = false
                    mPrompt != null -> mPrompt = null
                    else -> {
                        val cur = mCurrentDir
                        val parent = cur?.parentFile
                        if (cur != null && parent != null && cur != mStartDir) loadDir(parent)
                        else finish()
                    }
                }
            }
        })

        loadPinned()
        loadDir(start)
        setContent {
            MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
                FilesScreen()
            }
        }
        BlurFocus.enter(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mCurrentDir?.let { outState.putString("current_dir", it.absolutePath) }
        mStartDir?.let { outState.putString("start_dir", it.absolutePath) }
    }

    // ---------- data ----------

    private fun loadPinned() {
        Thread {
            val home = File(TermuxConstants.TERMUX_HOME_DIR_PATH)
            val storage = Environment.getExternalStorageDirectory()
            val list = ArrayList<Pinned>()
            if (home.isDirectory) {
                list.add(Pinned(
                    home, "Home",
                    if (File(home, ".git").exists()) "Git" else "Termux",
                    R.drawable.ic_kaimux_home,
                    runCatching { home.listFiles()?.size }.getOrNull(), "~"
                ))
            }
            if (storage != null && storage.isDirectory && storage != home) {
                list.add(Pinned(
                    storage, "Penyimpanan", "Internal",
                    R.drawable.ic_kaimux_device,
                    runCatching { storage.listFiles()?.size }.getOrNull(),
                    "/0"
                ))
            }
            runOnUiThread { if (!isFinishing) mPinned = list }
        }.start()
    }

    private fun openPinned(pin: Pinned) {
        val storage = Environment.getExternalStorageDirectory()
        if (pin.dir == storage && android.os.Build.VERSION.SDK_INT >= 30 &&
            !Environment.isExternalStorageManager()) {
            mPrompt = Prompt.Confirm(
                "Izin penyimpanan",
                "Kaimux belum punya izin akses semua file, jadi Penyimpanan internal belum bisa dibaca. Buka Setelan untuk mengizinkan?",
                "Buka Setelan"
            ) {
                runCatching {
                    startActivity(Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")))
                }.onFailure { toast(R.string.kaimux_files_error) }
            }
            return
        }
        loadDir(pin.dir)
    }

    private fun loadDir(dir: File?) {
        if (dir == null || !dir.isDirectory) {
            toast(R.string.kaimux_files_error)
            return
        }
        val gen = ++mLoadGen
        mLoading = true
        Thread {
            val listed = runCatching { dir.listFiles() }.getOrNull()
            val items = listed?.map { f ->
                FileItem(
                    f,
                    if (f.isDirectory) runCatching { f.listFiles()?.size }.getOrNull() else null,
                    kindOf(f),
                    badgeOf(f)
                )
            }?.sortedWith(compareBy({ !it.file.isDirectory }, { it.file.name.lowercase(Locale.US) }))
            runOnUiThread {
                if (gen != mLoadGen || isFinishing) return@runOnUiThread
                mLoading = false
                if (items == null) {
                    toast(R.string.kaimux_files_error)
                    return@runOnUiThread
                }
                mCurrentDir = dir
                mItems = items
                loadPinned()
                mQuery = ""
                mFilter = Filter.ALL
                mPreview = null
                mPreviewLoading = null
            }
        }.start()
    }

    private fun visibleItems(): List<FileItem> = mItems.filter { item ->
        val matchFilter = mFilter == Filter.ALL ||
            (mFilter == Filter.FOLDER && item.file.isDirectory) ||
            item.kind == mFilter
        val matchQuery = mQuery.isBlank() ||
            item.file.name.contains(mQuery, ignoreCase = true)
        matchFilter && matchQuery
    }

    private fun extOf(file: File): String {
        val name = file.name
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.length - 1)
            name.substring(dot + 1).lowercase(Locale.US) else ""
    }

    private fun kindOf(file: File): Filter? {
        if (file.isDirectory) return Filter.FOLDER
        if (file.name.lowercase(Locale.US).let { it == ".env" || it.startsWith(".env.") })
            return Filter.CONFIG
        return when (extOf(file)) {
            in CODE_EXT -> Filter.CODE
            in CONFIG_EXT -> Filter.CONFIG
            in MEDIA_EXT -> Filter.MEDIA
            else -> null
        }
    }

    private fun badgeOf(file: File): String {
        if (file.isDirectory) return "DIR"
        if (file.name.lowercase(Locale.US).startsWith(".env.")) return "ENV"
        val ext = extOf(file)
        if (ext.isNotEmpty()) return ext.uppercase(Locale.US).take(5)
        return when (file.name.lowercase(Locale.US)) {
            ".env" -> "ENV"
            "makefile" -> "MAKE"
            "dockerfile" -> "DOCKER".take(5)
            "license" -> "LIC"
            else -> "FILE"
        }
    }

    private fun iconOf(item: FileItem): Int = when {
        item.file.isDirectory -> R.drawable.ic_kaimux_folder
        item.kind == Filter.CODE -> R.drawable.ic_kaimux_prompt
        item.kind == Filter.CONFIG -> R.drawable.ic_kaimux_settings
        item.kind == Filter.MEDIA && extOf(item.file) in AUDIO_EXT -> R.drawable.ic_kaimux_music_note
        item.kind == Filter.MEDIA -> R.drawable.ic_kaimux_wallpaper
        else -> R.drawable.ic_kaimux_file
    }

    private fun relativeTime(epochMs: Long): String {
        val diff = System.currentTimeMillis() - epochMs
        val minute = 60_000L
        val hour = 60 * minute
        val day = 24 * hour
        return when {
            diff < minute -> "baru saja"
            diff < hour -> "${diff / minute} mnt lalu"
            diff < day -> "${diff / hour} jam lalu"
            diff < 2 * day -> "Kemarin"
            diff < 7 * day -> "${diff / day} hari lalu"
            diff < 30 * day -> "${diff / (7 * day)} mgg lalu"
            else -> IdFormat.dateTime(epochMs)
        }
    }

    private fun metaOf(item: FileItem): String {
        val time = relativeTime(item.file.lastModified())
        return if (item.file.isDirectory) {
            val count = item.childCount
            if (count != null) "${IdFormat.number(count.toLong())} item · $time" else time
        } else {
            "${IdFormat.bytes(item.file.length())} · $time"
        }
    }

    private fun storageLabel(dir: File?): String {
        if (dir == null) return ""
        val free = IdFormat.bytes(dir.freeSpace)
        val fs = runCatching {
            var best: Pair<Int, String>? = null
            File("/proc/mounts").forEachLine { line ->
                val parts = line.split(" ")
                if (parts.size >= 3) {
                    val mount = parts[1].replace("\\040", " ")
                    val path = dir.absolutePath
                    if (path == mount || path.startsWith(mount.trimEnd('/') + "/")) {
                        if (best == null || mount.length > best!!.first)
                            best = mount.length to parts[2]
                    }
                }
            }
            best?.second?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        return if (fs != null) "$fs · $free bebas" else "$free bebas"
    }

    private fun permissionString(file: File): String {
        val sb = StringBuilder()
        sb.append(if (file.isDirectory) 'd' else '-')
        // Owner bits are what File exposes portably; group/other mirror read/write
        // only when the owner bit is set, matching typical Termux home modes.
        val r = file.canRead(); val w = file.canWrite(); val x = file.canExecute()
        sb.append(if (r) 'r' else '-').append(if (w) 'w' else '-').append(if (x) 'x' else '-')
        sb.append(if (r) 'r' else '-').append('-').append(if (x) 'x' else '-')
        sb.append(if (r) 'r' else '-').append('-').append(if (x) 'x' else '-')
        return sb.toString()
    }

    // ---------- preview + syntax highlighting ----------

    private fun isSecretFile(file: File): Boolean {
        val name = file.name.lowercase(Locale.US)
        return name == ".env" || name.startsWith(".env.") || name.endsWith(".env") ||
            name.contains("secret") || name.contains("token") ||
            name.contains("credential") || name == "id_rsa" || name == "id_ed25519" ||
            name.endsWith(".pem") || name.endsWith(".key") || name.endsWith(".keystore") ||
            name.endsWith(".jks") || name == ".netrc"
    }

    private fun openPreview(file: File) {
        mPreviewLoading = file
        mPreview = null
        Thread {
            val preview = buildPreview(file)
            runOnUiThread {
                if (isFinishing || mPreviewLoading != file) return@runOnUiThread
                mPreviewLoading = null
                mPreview = preview
            }
        }.start()
    }

    private fun buildPreview(file: File): Preview {
        val meta = "${IdFormat.bytes(file.length())} · ${permissionString(file)}"
        val ext = extOf(file)
        if (ext in IMAGE_EXT) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }
            val dim = if (opts.outWidth > 0) "${opts.outWidth} × ${opts.outHeight} px" else "ukuran tidak terbaca"
            val text = "Gambar ${ext.uppercase(Locale.US)}\n$dim\n${IdFormat.bytes(file.length())}\n${file.absolutePath}"
            return Preview(file, meta, AnnotatedString(text), false, text)
        }
        val sample = runCatching {
            FileInputStream(file).use { it.readNBytesCompat(PREVIEW_MAX_BYTES) }
        }.getOrNull()
        if (sample == null) {
            val text = "Tidak bisa membaca file ini."
            return Preview(file, meta, AnnotatedString(text), false, text)
        }
        val isBinary = sample.any { it.toInt() == 0 }
        if (isBinary) {
            val type = mimeType(file)
            val text = "File biner\nTipe: $type\nUkuran: ${IdFormat.bytes(file.length())}\n${file.absolutePath}\n\nIsi biner tidak ditampilkan. Buka dengan aplikasi lain atau lewat Shell."
            return Preview(file, meta, AnnotatedString(text), false, text)
        }
        var text = String(sample, Charset.forName("UTF-8"))
        val truncated = file.length() > sample.size
        if (isSecretFile(file)) text = maskSecrets(text)
        val shown = if (truncated)
            text + "\n\n… pratinjau dibatasi ${IdFormat.bytes(PREVIEW_MAX_BYTES.toLong())} pertama dari ${IdFormat.bytes(file.length())}."
        else text
        return Preview(file, meta, highlight(shown, file), true,
            if (isSecretFile(file)) "" else text.take(6000))
    }

    private fun InputStream.readNBytesCompat(max: Int): ByteArray {
        val buffer = ByteArray(max)
        var read = 0
        while (read < max) {
            val n = read(buffer, read, max - read)
            if (n < 0) break
            read += n
        }
        return buffer.copyOf(read)
    }

    private fun maskSecrets(text: String): String =
        text.lineSequence().joinToString("\n") { line ->
            val eq = line.indexOf('=')
            val colon = line.indexOf(':')
            val cut = when {
                eq > 0 && (colon < 0 || eq < colon) -> eq
                colon > 0 -> colon
                else -> -1
            }
            if (cut > 0 && line.substring(0, cut).trim().matches(Regex("[A-Za-z0-9_.-]+")))
                line.substring(0, cut + 1) + " ••••••••"
            else if (line.isBlank() || line.trimStart().startsWith("#")) line
            else "••••••••"
        }

    /**
     * Tokenizer ringan: komentar, string, angka, keyword, tipe, fungsi,
     * properti. Warna lembut di atas glass monokrom, tanpa hijau.
     */
    private fun highlight(code: String, file: File): AnnotatedString {
        val ext = extOf(file)
        val name = file.name.lowercase(Locale.US)
        val lang = when {
            ext in setOf("kt", "kts") -> "kotlin"
            ext == "java" -> "java"
            ext in setOf("js", "jsx", "mjs", "cjs") -> "javascript"
            ext in setOf("ts", "tsx") -> "typescript"
            ext == "json" -> "json"
            ext in setOf("xml", "html", "htm", "svg") -> "xml"
            ext in setOf("md", "markdown") -> "markdown"
            ext in setOf("sh", "bash", "zsh", "fish") || name in setOf(".bashrc", ".zshrc", ".profile") -> "shell"
            ext == "py" -> "python"
            ext in setOf("css", "scss", "less") -> "css"
            ext in setOf("yml", "yaml") -> "yaml"
            ext == "toml" -> "toml"
            ext in setOf("c", "h") -> "c"
            ext in setOf("cpp", "cc", "hpp", "cs") -> "cpp"
            ext == "rs" -> "rust"
            ext == "go" -> "go"
            ext == "sql" -> "sql"
            ext == "lua" -> "lua"
            ext in setOf("rb", "php", "pl") -> "script"
            else -> "text"
        }
        if (lang == "markdown") return highlightMarkdown(code)
        if (lang == "xml") return highlightXml(code)
        if (lang == "json") return highlightJson(code)
        if (lang == "yaml" || lang == "toml") return highlightKeyValue(code, lang == "toml")

        val keywords = KEYWORDS[lang] ?: emptySet()
        val hashComment = lang in setOf("shell", "python", "script")
        val dashComment = lang in setOf("sql", "lua")
        val cComment = lang !in setOf("shell", "python", "script", "sql", "lua", "text")

        val kw = SpanStyle(color = Color(0xFFA5C8FF), fontWeight = FontWeight.SemiBold)
        val str = SpanStyle(color = Color(0xFFE8C39E))
        val com = SpanStyle(color = Color(0xFF8E9192), fontStyle = FontStyle.Italic)
        val num = SpanStyle(color = Color(0xFFF0B8C8))
        val fn = SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)
        val type = SpanStyle(color = Color(0xFFD6D3D1), fontWeight = FontWeight.Medium)
        val prop = SpanStyle(color = Color(0xFFC9C6C5))
        val base = SpanStyle(color = Color(0xFFE5E2E1))

        return buildAnnotatedString {
            var i = 0
            val n = code.length
            while (i < n) {
                val c = code[i]
                when {
                    // komentar blok
                    cComment && c == '/' && i + 1 < n && code[i + 1] == '*' -> {
                        val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                        withStyle(com) { append(code.substring(i, end)) }; i = end
                    }
                    cComment && c == '/' && i + 1 < n && code[i + 1] == '/' -> {
                        val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                        withStyle(com) { append(code.substring(i, end)) }; i = end
                    }
                    hashComment && c == '#' && (i == 0 || code[i - 1] in " \t\n;|&(") -> {
                        val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                        withStyle(com) { append(code.substring(i, end)) }; i = end
                    }
                    dashComment && c == '-' && i + 1 < n && code[i + 1] == '-' -> {
                        val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                        withStyle(com) { append(code.substring(i, end)) }; i = end
                    }
                    // string
                    c == '"' || c == '\'' || c == '`' -> {
                        val triple = lang == "python" && code.startsWith("$c$c$c", i)
                        val end = if (triple) {
                            code.indexOf("$c$c$c", i + 3).let { if (it < 0) n else it + 3 }
                        } else {
                            var j = i + 1
                            while (j < n) {
                                if (code[j] == '\\') { j += 2; continue }
                                if (code[j] == c) { j++; break }
                                if (code[j] == '\n' && c != '`') break
                                j++
                            }
                            j
                        }
                        withStyle(str) { append(code.substring(i, end)) }; i = end
                    }
                    // angka
                    c.isDigit() && (i == 0 || !(code[i - 1].isLetterOrDigit() || code[i - 1] == '_')) -> {
                        var j = i
                        if (code.startsWith("0x", i) || code.startsWith("0X", i)) {
                            j = i + 2
                            while (j < n && (code[j].isDigit() || code[j] in 'a'..'f' || code[j] in 'A'..'F' || code[j] == '_')) j++
                        } else {
                            while (j < n && (code[j].isDigit() || code[j] in "._eE" ||
                                    ((code[j] == '+' || code[j] == '-') && j > i && code[j - 1] in "eE"))) j++
                            while (j < n && code[j] in "fFlLuU") j++
                        }
                        withStyle(num) { append(code.substring(i, j)) }; i = j
                    }
                    // anotasi / variabel shell
                    (c == '@' || (lang == "shell" && c == '$')) && i + 1 < n &&
                        (code[i + 1].isLetter() || code[i + 1] == '_' || code[i + 1] == '{') -> {
                        var j = i + 1
                        if (code[j] == '{') {
                            val close = code.indexOf('}', j)
                            j = if (close < 0) n else close + 1
                        } else {
                            while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                        }
                        withStyle(type) { append(code.substring(i, j)) }; i = j
                    }
                    // identifier / keyword
                    c.isLetter() || c == '_' -> {
                        var j = i
                        while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                        val word = code.substring(i, j)
                        var k = j
                        while (k < n && (code[k] == ' ' || code[k] == '\t')) k++
                        val style = when {
                            word in keywords -> kw
                            k < n && code[k] == '(' -> fn
                            word.first().isUpperCase() -> type
                            i > 0 && code[i - 1] == '.' -> prop
                            else -> base
                        }
                        withStyle(style) { append(word) }; i = j
                    }
                    else -> { append(c); i++ }
                }
            }
        }
    }

    private fun highlightJson(code: String): AnnotatedString {
        val key = SpanStyle(color = Color(0xFFA5C8FF), fontWeight = FontWeight.Medium)
        val str = SpanStyle(color = Color(0xFFE8C39E))
        val num = SpanStyle(color = Color(0xFFF0B8C8))
        val kw = SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)
        return buildAnnotatedString {
            var i = 0; val n = code.length
            while (i < n) {
                val c = code[i]
                when {
                    c == '"' -> {
                        var j = i + 1
                        while (j < n) {
                            if (code[j] == '\\') { j += 2; continue }
                            if (code[j] == '"') { j++; break }
                            j++
                        }
                        var k = j
                        while (k < n && code[k] in " \t") k++
                        withStyle(if (k < n && code[k] == ':') key else str) {
                            append(code.substring(i, j))
                        }
                        i = j
                    }
                    c.isDigit() || (c == '-' && i + 1 < n && code[i + 1].isDigit()) -> {
                        var j = i + 1
                        while (j < n && (code[j].isDigit() || code[j] in ".eE+-")) j++
                        withStyle(num) { append(code.substring(i, j)) }; i = j
                    }
                    c.isLetter() -> {
                        var j = i
                        while (j < n && code[j].isLetter()) j++
                        val word = code.substring(i, j)
                        withStyle(if (word in setOf("true", "false", "null")) kw
                            else SpanStyle(color = Color(0xFFE5E2E1))) { append(word) }
                        i = j
                    }
                    else -> { append(c); i++ }
                }
            }
        }
    }

    private fun highlightXml(code: String): AnnotatedString {
        val tag = SpanStyle(color = Color(0xFFA5C8FF), fontWeight = FontWeight.SemiBold)
        val attr = SpanStyle(color = Color(0xFFC9C6C5))
        val str = SpanStyle(color = Color(0xFFE8C39E))
        val com = SpanStyle(color = Color(0xFF8E9192), fontStyle = FontStyle.Italic)
        return buildAnnotatedString {
            var i = 0; val n = code.length
            while (i < n) {
                when {
                    code.startsWith("<!--", i) -> {
                        val end = code.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                        withStyle(com) { append(code.substring(i, end)) }; i = end
                    }
                    code[i] == '<' -> {
                        var j = i + 1
                        if (j < n && code[j] == '/') j++
                        val nameStart = j
                        while (j < n && (code[j].isLetterOrDigit() || code[j] in "_-.:!")) j++
                        append("<")
                        if (nameStart > i + 1) append("/")
                        if (j > nameStart) withStyle(tag) { append(code.substring(nameStart, j)) }
                        // atribut sampai >
                        while (j < n && code[j] != '>') {
                            val ch = code[j]
                            when {
                                ch == '"' || ch == '\'' -> {
                                    var k = j + 1
                                    while (k < n && code[k] != ch) k++
                                    if (k < n) k++
                                    withStyle(str) { append(code.substring(j, k)) }; j = k
                                }
                                ch.isLetter() || ch == '_' -> {
                                    var k = j
                                    while (k < n && (code[k].isLetterOrDigit() || code[k] in "_-.:@")) k++
                                    withStyle(attr) { append(code.substring(j, k)) }; j = k
                                }
                                else -> { append(ch); j++ }
                            }
                        }
                        if (j < n) { append(">"); j++ }
                        i = j
                    }
                    else -> { append(code[i]); i++ }
                }
            }
        }
    }

    private fun highlightKeyValue(code: String, toml: Boolean): AnnotatedString {
        val key = SpanStyle(color = Color(0xFFA5C8FF), fontWeight = FontWeight.Medium)
        val str = SpanStyle(color = Color(0xFFE8C39E))
        val num = SpanStyle(color = Color(0xFFF0B8C8))
        val com = SpanStyle(color = Color(0xFF8E9192), fontStyle = FontStyle.Italic)
        val section = SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)
        return buildAnnotatedString {
            code.split("\n").forEachIndexed { index, line ->
                if (index > 0) append("\n")
                val trimmed = line.trimStart()
                when {
                    trimmed.startsWith("#") -> withStyle(com) { append(line) }
                    toml && trimmed.startsWith("[") -> withStyle(section) { append(line) }
                    else -> {
                        val cut = if (toml) line.indexOf('=') else line.indexOf(':')
                        if (cut > 0 && !line.substring(0, cut).contains(' ')) {
                            withStyle(key) { append(line.substring(0, cut)) }
                            append(line[cut])
                            appendValue(line.substring(cut + 1), str, num, com)
                        } else appendValue(line, str, num, com)
                    }
                }
            }
        }
    }

    private fun androidx.compose.ui.text.AnnotatedString.Builder.appendValue(
        value: String, str: SpanStyle, num: SpanStyle, com: SpanStyle
    ) {
        var i = 0; val n = value.length
        while (i < n) {
            val c = value[i]
            when {
                c == '#' && (i == 0 || value[i - 1] == ' ') -> {
                    withStyle(com) { append(value.substring(i)) }; i = n
                }
                c == '"' || c == '\'' -> {
                    var j = i + 1
                    while (j < n && value[j] != c) { if (value[j] == '\\') j++; j++ }
                    if (j < n) j++
                    withStyle(str) { append(value.substring(i, j)) }; i = j
                }
                c.isDigit() && (i == 0 || value[i - 1] in " =:[,") -> {
                    var j = i
                    while (j < n && (value[j].isDigit() || value[j] in "._")) j++
                    withStyle(num) { append(value.substring(i, j)) }; i = j
                }
                c.isLetter() -> {
                    var j = i
                    while (j < n && (value[j].isLetterOrDigit() || value[j] in "_-")) j++
                    val word = value.substring(i, j)
                    if (word in setOf("true", "false", "null", "yes", "no"))
                        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)) { append(word) }
                    else append(word)
                    i = j
                }
                else -> { append(c); i++ }
            }
        }
    }

    private fun highlightMarkdown(code: String): AnnotatedString {
        val heading = SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)
        val codeStyle = SpanStyle(color = Color(0xFFE8C39E))
        val link = SpanStyle(color = Color(0xFFA5C8FF))
        val com = SpanStyle(color = Color(0xFF8E9192), fontStyle = FontStyle.Italic)
        return buildAnnotatedString {
            var inFence = false
            code.split("\n").forEachIndexed { index, line ->
                if (index > 0) append("\n")
                when {
                    line.trimStart().startsWith("```") -> {
                        inFence = !inFence
                        withStyle(com) { append(line) }
                    }
                    inFence -> withStyle(codeStyle) { append(line) }
                    line.trimStart().startsWith("#") -> withStyle(heading) { append(line) }
                    line.trimStart().startsWith(">") -> withStyle(com) { append(line) }
                    else -> {
                        var i = 0; val n = line.length
                        while (i < n) {
                            when {
                                line[i] == '`' -> {
                                    val end = line.indexOf('`', i + 1)
                                    if (end < 0) { append(line.substring(i)); i = n }
                                    else {
                                        withStyle(codeStyle) { append(line.substring(i, end + 1)) }
                                        i = end + 1
                                    }
                                }
                                line.startsWith("**", i) -> {
                                    val end = line.indexOf("**", i + 2)
                                    if (end < 0) { append(line.substring(i)); i = n }
                                    else {
                                        withStyle(SpanStyle(fontWeight = FontWeight.Bold,
                                            color = Color.White)) { append(line.substring(i, end + 2)) }
                                        i = end + 2
                                    }
                                }
                                line[i] == '[' -> {
                                    val end = line.indexOf(')', i)
                                    if (end < 0) { append(line[i]); i++ }
                                    else {
                                        withStyle(link) { append(line.substring(i, end + 1)) }
                                        i = end + 1
                                    }
                                }
                                else -> { append(line[i]); i++ }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- actions (fungsi lama dipertahankan) ----------

    private fun openEditor(file: File) {
        startActivity(Intent(this, TextEditorActivity::class.java)
            .putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.absolutePath))
    }

    private fun openWith(file: File) {
        try {
            val uri = fileUri(file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeType(file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, getString(R.string.kaimux_files_open_with)))
        } catch (e: ActivityNotFoundException) {
            toast(R.string.kaimux_files_no_app)
        } catch (e: Exception) {
            toast(R.string.kaimux_files_error)
        }
    }

    private fun openInTerminal(dir: File) {
        val path = dir.absolutePath.replace("'", "'\\''")
        startActivity(Intent(this, com.termux.app.TermuxActivity::class.java)
            .putExtra(com.termux.app.TermuxActivity.EXTRA_QUICK_COMMAND, "cd '$path'"))
        overridePendingTransition(0, 0)
    }

    private fun askAgnes(preview: Preview) {
        val text = buildString {
            append("Jelaskan file ini dan bantu aku mengerjakannya.\n\nPath: ")
            append(preview.file.absolutePath)
            if (preview.plainForAgnes.isNotEmpty()) {
                append("\n\n```\n").append(preview.plainForAgnes).append("\n```")
            } else if (isSecretFile(preview.file)) {
                append("\n\n(Isi file disamarkan karena berpotensi berisi secret.)")
            }
        }
        startActivity(Intent(this, AiActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text))
        overridePendingTransition(0, 0)
    }

    private fun showActions(file: File) {
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        if (file.isDirectory) {
            labels.add(getString(R.string.kaimux_files_open_item)); actions.add { loadDir(file) }
        } else if (isTextFile(file)) {
            labels.add(getString(R.string.kaimux_files_edit)); actions.add { openEditor(file) }
            labels.add(getString(R.string.kaimux_files_open_with)); actions.add { openWith(file) }
        } else {
            labels.add(getString(R.string.kaimux_files_open_with)); actions.add { openWith(file) }
        }
        labels.add(getString(R.string.kaimux_files_rename)); actions.add { rename(file) }
        labels.add(getString(R.string.kaimux_files_move)); actions.add { move(file) }
        labels.add(getString(R.string.kaimux_files_delete)); actions.add { delete(file) }
        if (!file.isDirectory) {
            labels.add(getString(R.string.kaimux_files_share)); actions.add { share(file) }
        }
        labels.add("Buka di Terminal")
        actions.add { openInTerminal(if (file.isDirectory) file else file.parentFile ?: file) }
        labels.add(getString(R.string.kaimux_files_info)); actions.add { info(file) }
        mPrompt = Prompt.Choice(file.name, labels) { which -> actions[which]() }
    }

    private fun showNewDialog() {
        mPrompt = Prompt.Choice(getString(R.string.kaimux_files_new), listOf(
            getString(R.string.kaimux_files_new_folder),
            getString(R.string.kaimux_files_new_file)
        )) { which -> if (which == 0) newFolder() else newFile() }
    }

    private fun newFolder() {
        mPrompt = Prompt.Input(getString(R.string.kaimux_files_new_folder), "",
            getString(R.string.kaimux_files_folder_name), false) { value ->
            val target = File(mCurrentDir, value)
            when {
                target.exists() -> toast(R.string.kaimux_files_exists)
                target.mkdirs() -> loadDir(mCurrentDir)
                else -> toast(R.string.kaimux_files_create_failed)
            }
        }
    }

    private fun newFile() {
        mPrompt = Prompt.Input(getString(R.string.kaimux_files_new_file), "",
            getString(R.string.kaimux_files_file_name), false) { value ->
            val target = File(mCurrentDir, value)
            if (target.exists()) {
                toast(R.string.kaimux_files_exists)
            } else try {
                if (target.createNewFile()) {
                    loadDir(mCurrentDir)
                    openEditor(target)
                } else toast(R.string.kaimux_files_create_failed)
            } catch (e: IOException) {
                toast(R.string.kaimux_files_create_failed)
            }
        }
    }

    private fun rename(file: File) {
        mPrompt = Prompt.Input(getString(R.string.kaimux_files_rename), file.name,
            getString(R.string.kaimux_files_file_name), false) renamePrompt@{ value ->
            if (value == file.name) return@renamePrompt
            val target = File(mCurrentDir, value)
            when {
                target.exists() -> toast(R.string.kaimux_files_exists)
                file.renameTo(target) -> loadDir(mCurrentDir)
                else -> toast(R.string.kaimux_files_rename_failed)
            }
        }
    }

    private fun move(file: File) {
        mPrompt = Prompt.Input(getString(R.string.kaimux_files_move), "",
            getString(R.string.kaimux_files_move_hint), true) movePrompt@{ value ->
            val destination = if (value.startsWith("/")) File(value) else File(mCurrentDir, value)
            if (destination.exists() && !destination.isDirectory) {
                toast(R.string.kaimux_files_not_directory); return@movePrompt
            }
            if (!destination.exists() && !destination.mkdirs()) {
                toast(R.string.kaimux_files_move_failed); return@movePrompt
            }
            val target = File(destination, file.name)
            if (target.absolutePath.startsWith(file.absolutePath + File.separator)) {
                toast(R.string.kaimux_files_move_into_self); return@movePrompt
            }
            if (target.exists()) {
                toast(R.string.kaimux_files_exists); return@movePrompt
            }
            if (file.renameTo(target)) {
                loadDir(mCurrentDir); return@movePrompt
            }
            Thread {
                val ok = runCatching { copyRecursive(file, target); deleteRecursive(file) }.isSuccess
                runOnUiThread {
                    if (ok) loadDir(mCurrentDir) else toast(R.string.kaimux_files_move_failed)
                }
            }.start()
        }
    }

    private fun delete(file: File) {
        mPrompt = Prompt.Confirm(getString(R.string.kaimux_files_delete),
            getString(R.string.kaimux_files_delete_confirm, file.name),
            getString(R.string.kaimux_files_delete)) {
            Thread {
                val ok = deleteRecursive(file)
                runOnUiThread {
                    if (ok) {
                        toast(R.string.kaimux_files_deleted)
                        loadDir(mCurrentDir)
                    } else toast(R.string.kaimux_files_delete_failed)
                }
            }.start()
        }
    }

    private fun share(file: File) {
        try {
            val uri = fileUri(file)
            val intent = Intent(Intent.ACTION_SEND)
                .setType(mimeType(file))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = android.content.ClipData.newRawUri(file.name, uri)
            startActivity(Intent.createChooser(intent, getString(R.string.kaimux_files_share)))
        } catch (e: Exception) {
            toast(R.string.kaimux_files_error)
        }
    }

    private fun info(file: File) {
        val size = if (file.isDirectory) getString(R.string.kaimux_files_folder)
            else IdFormat.bytes(file.length())
        mPrompt = Prompt.Info(getString(R.string.kaimux_files_info),
            getString(R.string.kaimux_files_details, file.absolutePath, size,
                IdFormat.dateTime(file.lastModified()),
                getString(if (file.canRead()) R.string.kaimux_yes else R.string.kaimux_no),
                getString(if (file.canWrite()) R.string.kaimux_yes else R.string.kaimux_no)))
    }

    private fun copyUploads(uris: List<Uri>) {
        val destinationDir = mCurrentDir ?: return
        mUploading = true
        Thread {
            var copied = 0
            var firstError: String? = null
            for (uri in uris) {
                try {
                    var name = displayName(uri)
                    if (name.isNullOrEmpty()) name = "upload-" + System.currentTimeMillis()
                    val target = uniqueFile(destinationDir, name)
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IOException("Tidak bisa membuka sumber")
                    input.use { ins ->
                        FileOutputStream(target).use { out -> ins.copyTo(out) }
                    }
                    copied++
                } catch (e: Exception) {
                    if (firstError == null) firstError = e.message ?: e.javaClass.simpleName
                }
            }
            runOnUiThread {
                mUploading = false
                loadDir(destinationDir)
                if (copied > 0) Toast.makeText(this,
                    resources.getQuantityString(R.plurals.kaimux_files_upload_done,
                        copied, IdFormat.number(copied.toLong())), Toast.LENGTH_SHORT).show()
                if (firstError != null) Toast.makeText(this,
                    getString(R.string.kaimux_files_upload_failed, firstError),
                    Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun displayName(uri: Uri): String? {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null)?.use { cursor: Cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) return cursor.getString(index)
                }
            }
        } catch (e: Exception) { /* fall through */ }
        return uri.lastPathSegment
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        for (i in 1 until 10000) {
            candidate = File(dir, "$base ($i)$extension")
            if (!candidate.exists()) return candidate
        }
        return File(dir, base + "-" + System.currentTimeMillis() + extension)
    }

    private fun isTextFile(file: File): Boolean {
        if (extOf(file) in TEXT_EXT || file.name.lowercase(Locale.US) in TEXT_NAMES) return true
        if (file.length() > 2 * 1024 * 1024) return false
        return runCatching {
            FileInputStream(file).use { input ->
                val sample = ByteArray(512)
                val read = input.read(sample)
                if (read <= 0) true else (0 until read).none { sample[it].toInt() == 0 }
            }
        }.getOrDefault(false)
    }

    private fun fileUri(file: File): Uri =
        FileProvider.getUriForFile(this, "$packageName.fileprovider", file)

    private fun mimeType(file: File): String {
        val ext = extOf(file)
        if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return "*/*"
    }

    private fun deleteRecursive(file: File): Boolean {
        if (file.isDirectory) {
            file.listFiles()?.forEach { if (!deleteRecursive(it)) return false }
        }
        return file.delete()
    }

    private fun copyRecursive(source: File, target: File) {
        if (source.isDirectory) {
            if (!target.exists() && !target.mkdirs())
                throw IOException("Tidak bisa membuat $target")
            source.listFiles()?.forEach { copyRecursive(it, File(target, it.name)) }
        } else {
            val parent = target.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs())
                throw IOException("Tidak bisa membuat $parent")
            FileInputStream(source).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    private fun navigateInstant(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        BlurFocus.exitThen(this) {
            startActivity(intent)
            overridePendingTransition(0, 0)
        }
    }

    // ---------- UI ----------

    @Composable
    private fun FilesScreen() {
        Box(Modifier.fillMaxSize().background(bg)) {
            KaimuxWallpaperLayer()
            // Ambient monokrom persis desain.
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
                Modifier.fillMaxSize().blurFocusBackground(mMoreOpen || mPreview != null || mPrompt != null).systemBarsPadding()
                    .verticalScroll(androidx.compose.runtime.remember(mCurrentDir?.absolutePath) { androidx.compose.foundation.ScrollState(0) })
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Header()
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                        .padding(4.dp)
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color.White)
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text("Lokal", color = Color(0xFF141313), fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) {
                                startActivity(Intent(this@FileBrowserActivity,
                                    SftpActivity::class.java))
                            }
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text("SFTP", color = onVariant, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono)
                    }
                }
                Breadcrumb()
                SearchAndFilters()
                PinnedSection()
                ListSection()
            }

            mPreview?.let { PreviewSheet(it) }
            if (mPreviewLoading != null) PreviewLoadingSheet(mPreviewLoading!!)
            if (mMoreOpen) MoreSheet()
            BottomNav()
            mPrompt?.let { PromptDialog(it) }
            if (mUploading) {
                Dialog(onDismissRequest = {}) {
                    Column(
                        Modifier.clip(RoundedCornerShape(24.dp))
                            .background(Color(0xFF1C1B1B))
                            .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Text(getString(R.string.kaimux_files_uploading), color = onSurface,
                            fontFamily = Kaimux2026.Sans, fontSize = 14.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun Header() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(storageLabel(mCurrentDir).uppercase(Locale.US),
                    color = onVariant, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                    letterSpacing = 0.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Files", color = onSurface, fontSize = 32.sp, lineHeight = 36.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.75).sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(R.drawable.ic_kaimux_plus, "Baru") { showNewDialog() }
                GlassIconButton(R.drawable.ic_kaimux_upload, "Unggah") {
                    mUploadPicker.launch(arrayOf("*/*"))
                }
                Row(
                    Modifier.clip(CircleShape)
                        .glassSurface(CircleShape, cornerRadius = 999.dp)
                        .clickable(role = Role.Button) { mCurrentDir?.let { openInTerminal(it) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_terminal),
                        contentDescription = null, tint = Color.White,
                        modifier = Modifier.size(16.dp))
                    Text("Shell", color = onSurface, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono)
                }
            }
        }
    }

    @Composable
    private fun GlassIconButton(icon: Int, label: String, onClick: () -> Unit) {
        Box(
            Modifier.size(36.dp).clip(CircleShape)
                .glassSurface(CircleShape, cornerRadius = 999.dp)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(icon), contentDescription = label, tint = onSurface,
                modifier = Modifier.size(18.dp))
        }
    }

    @Composable
    private fun Breadcrumb() {
        val dir = mCurrentDir ?: return
        val home = File(TermuxConstants.TERMUX_HOME_DIR_PATH)
        val crumbs = ArrayList<Pair<String, File>>()
        when {
            dir.absolutePath == home.absolutePath ->
                crumbs.add("~" to home)
            dir.absolutePath.startsWith(home.absolutePath + "/") -> {
                crumbs.add("~" to home)
                var acc = home
                dir.absolutePath.removePrefix(home.absolutePath + "/").split("/")
                    .forEach { part -> acc = File(acc, part); crumbs.add(part to acc) }
            }
            else -> {
                crumbs.add("/" to File("/"))
                var acc = File("/")
                dir.absolutePath.trim('/').split("/").filter { it.isNotEmpty() }
                    .forEach { part -> acc = File(acc, part); crumbs.add(part to acc) }
            }
        }
        Row(
            Modifier.fillMaxWidth().clip(CircleShape)
                .glassSurface(CircleShape, cornerRadius = 999.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              Row(
                Modifier.wrapContentWidth(unbounded = true),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                crumbs.forEachIndexed { index, (label, target) ->
                    if (index > 0 && !(index == 1 && crumbs[0].first == "/"))
                        Text("/", color = outline, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono)
                    val active = index == crumbs.lastIndex
                    Row(
                        Modifier.clip(CircleShape)
                            .clickable(role = Role.Button) { if (!active) loadDir(target) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (index == 0) Icon(painterResource(R.drawable.ic_kaimux_home),
                            contentDescription = null,
                            tint = if (active) Color.White else onVariant,
                            modifier = Modifier.size(14.dp))
                        Text(label, color = if (active) Color.White else onVariant,
                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono, maxLines = 1)
                    }
                }
              }
            }
            Text("${IdFormat.number(mItems.size.toLong())} item", color = onVariant,
                fontSize = 12.sp, fontFamily = Kaimux2026.Mono, maxLines = 1)
        }
    }

    @Composable
    private fun SearchAndFilters() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(CircleShape)
                    .background(surfaceLow, CircleShape)
                    .border(1.dp, outlineVariant, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_search),
                    contentDescription = null, tint = onVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (mQuery.isEmpty()) Text("Cari file atau folder…",
                        color = onVariant.copy(alpha = 0.7f), fontSize = 14.sp,
                        fontFamily = Kaimux2026.Sans)
                    BasicTextField(
                        value = mQuery,
                        onValueChange = { mQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = onSurface, fontSize = 14.sp,
                            fontFamily = Kaimux2026.Sans),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (mQuery.isNotEmpty()) {
                    Box(
                        Modifier.size(24.dp).clip(CircleShape).background(surfaceHigh)
                            .clickable(role = Role.Button) { mQuery = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Hapus pencarian", tint = onVariant,
                            modifier = Modifier.size(14.dp))
                    }
                }
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Filter.values().forEach { filter ->
                    val active = mFilter == filter
                    Box(
                        Modifier.clip(CircleShape)
                            .background(if (active) Color.White else surfaceContainer, CircleShape)
                            .then(if (active) Modifier else Modifier.border(1.dp, outlineVariant, CircleShape))
                            .clickable(role = Role.Button) { mFilter = filter }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(filter.label,
                            color = if (active) Color(0xFF141313) else onVariant,
                            fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                    }
                }
            }
        }
    }

    @Composable
    private fun PinnedSection() {
        if (mPinned.isEmpty()) return
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("DISEMATKAN", color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, letterSpacing = 0.5.sp,
                    modifier = Modifier.weight(1f))
                Text("${mPinned.size} ruang kerja", color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                mPinned.forEach { pin ->
                    val active = mCurrentDir?.absolutePath == pin.dir.absolutePath ||
                        (mCurrentDir?.absolutePath?.startsWith(pin.dir.absolutePath + "/") == true &&
                            pin.name == "Home")
                    Column(
                        Modifier.weight(1f).heightIn(min = 96.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .then(if (active) Modifier.glassSurface(
                                RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.40f), RoundedCornerShape(24.dp))
                            else Modifier.background(surfaceContainer, RoundedCornerShape(24.dp))
                                .border(1.dp, outlineVariant, RoundedCornerShape(24.dp)))
                            .clickable(role = Role.Button) { openPinned(pin) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(pin.icon), contentDescription = null,
                                tint = if (active) Color.White else onVariant,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.weight(1f))
                            Text(pin.typeLabel, color = onVariant, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(pin.name, color = onSurface, fontSize = 16.sp,
                                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                (pin.count?.let { "${IdFormat.number(it.toLong())} item · " } ?: "") + pin.sub,
                                color = onVariant, fontSize = 12.sp, fontFamily = Kaimux2026.Mono,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (mPinned.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun ListSection() {
        val visible = visibleItems()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ISI DIREKTORI", color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, letterSpacing = 0.5.sp,
                    modifier = Modifier.weight(1f))
                Text("${IdFormat.number(visible.size.toLong())} ditampilkan",
                    color = onVariant, fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape)
                        .clickable(role = Role.Button) { loadDir(mCurrentDir) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_refresh),
                        contentDescription = "Muat ulang", tint = onVariant,
                        modifier = Modifier.size(16.dp))
                }
            }
            when {
                mLoading && mItems.isEmpty() -> Box(
                    Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center
                ) { CircularProgressIndicator(color = Color.White) }
                visible.isEmpty() -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(surfaceLow, RoundedCornerShape(24.dp))
                        .border(1.dp, outlineVariant, RoundedCornerShape(24.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_folder),
                        contentDescription = null, tint = onVariant,
                        modifier = Modifier.size(28.dp))
                    Text(
                        if (mItems.isEmpty()) "Folder ini kosong" else "Tidak ada file yang cocok",
                        color = onSurface, fontSize = 16.sp, fontFamily = Kaimux2026.Sans,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        if (mItems.isEmpty())
                            "Baru membuat folder, Unggah menambah file dari HP-mu."
                        else "Coba ubah kata kunci atau filter tipe file.",
                        color = onVariant, fontSize = 14.sp, fontFamily = Kaimux2026.Sans)
                }
                else -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                ) {
                    visible.forEachIndexed { index, item ->
                        if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp)
                            .background(outlineVariant.copy(alpha = 0.6f)))
                        Row(
                            Modifier.fillMaxWidth()
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = {
                                        if (item.file.isDirectory) loadDir(item.file)
                                        else openPreview(item.file)
                                    },
                                    onLongClick = { showActions(item.file) }
                                )
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                Modifier.size(40.dp).clip(RoundedCornerShape(16.dp))
                                    .background(surfaceContainer, RoundedCornerShape(16.dp))
                                    .border(1.dp, outlineVariant, RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(painterResource(iconOf(item)), contentDescription = null,
                                    tint = if (item.file.isDirectory) Color.White else onVariant,
                                    modifier = Modifier.size(18.dp))
                            }
                            Column(Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    item.file.name + if (item.file.isDirectory) "/" else "",
                                    color = onSurface, fontSize = 16.sp,
                                    fontFamily = Kaimux2026.Sans,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(metaOf(item), color = onVariant, fontSize = 12.sp,
                                    fontFamily = Kaimux2026.Mono, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Text(item.badge, color = onVariant, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono,
                                modifier = Modifier.clip(CircleShape)
                                    .background(surfaceHigh, CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 2.dp))
                            Icon(painterResource(R.drawable.ic_kaimux_chevron_right),
                                contentDescription = null, tint = onVariant,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PreviewLoadingSheet(file: File) {
        Box(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Row(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xFF1C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
                Text("Membuka ${file.name}…", color = onSurface, fontSize = 14.sp,
                    fontFamily = Kaimux2026.Sans, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }

    @Composable
    private fun PreviewSheet(preview: Preview) {
        Box(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .fillMaxHeight(0.68f)
                    .background(Color(0xFF1C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Icon(
                        painterResource(when {
                            extOf(preview.file) in IMAGE_EXT -> R.drawable.ic_kaimux_wallpaper
                            preview.isText -> R.drawable.ic_kaimux_prompt
                            else -> R.drawable.ic_kaimux_file
                        }),
                        contentDescription = null, tint = Color.White,
                        modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(preview.file.name, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(preview.meta, color = onVariant, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, maxLines = 1)
                    }
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(surfaceContainer)
                            .clickable(role = Role.Button) { mPreview = null },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup pratinjau", tint = onVariant,
                            modifier = Modifier.size(16.dp))
                    }
                }
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xE60E0E0E), RoundedCornerShape(20.dp))
                        .border(1.dp, outlineVariant, RoundedCornerShape(20.dp))
                        .verticalScroll(androidx.compose.runtime.remember(mCurrentDir?.absolutePath) { androidx.compose.foundation.ScrollState(0) })
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(preview.body, color = Color(0xFFE5E2E1), fontSize = 12.sp,
                        lineHeight = 18.sp, fontFamily = Kaimux2026.Mono)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.weight(0.85f).clip(CircleShape).background(Color.White, CircleShape)
                            .clickable(role = Role.Button) {
                                if (preview.isText) openEditor(preview.file)
                                else openInTerminal(preview.file.parentFile ?: preview.file)
                            }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_terminal),
                            contentDescription = null, tint = Color(0xFF141313),
                            modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit di Shell", color = Color(0xFF141313), fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Row(
                        Modifier.weight(1.15f).clip(CircleShape)
                            .background(surfaceContainer, CircleShape)
                            .border(1.dp, outlineVariant, CircleShape)
                            .clickable(role = Role.Button) { askAgnes(preview) }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_sparkles),
                            contentDescription = null, tint = Color.White,
                            modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Tanya " + AgentSettings.agentName(this@FileBrowserActivity), color = onSurface, fontSize = 12.sp,
                            fontFamily = Kaimux2026.Mono, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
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
                                    0 -> navigateInstant(Intent(this@FileBrowserActivity,
                                        com.termux.app.TermuxActivity::class.java))
                                    1 -> navigateInstant(Intent(this@FileBrowserActivity,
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
                    Triple(R.drawable.ic_kaimux_folder, "File", true),
                    Triple(R.drawable.ic_kaimux_music_note, "Musik", false),
                    Triple(R.drawable.ic_kaimux_github, "GitHub", false),
                    Triple(R.drawable.ic_kaimux_smart_toy, AgentSettings.agentName(this@FileBrowserActivity), false),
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
                                            "Musik" -> navigateInstant(Intent(
                                                this@FileBrowserActivity, MusicActivity::class.java))
                                            "GitHub" -> navigateInstant(Intent(
                                                this@FileBrowserActivity,
                                                if (GitHubAuth.isConnected(this@FileBrowserActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            AgentSettings.agentName(this@FileBrowserActivity) -> navigateInstant(Intent(
                                                this@FileBrowserActivity, AiActivity::class.java))
                                            "SFTP" -> startActivity(Intent(this@FileBrowserActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(this@FileBrowserActivity, SshManagerActivity::class.java))
                                            "Brankas" -> startActivity(Intent(this@FileBrowserActivity, VaultActivity::class.java))
                                            "Log" -> startActivity(Intent(this@FileBrowserActivity, LogActivity::class.java))
                                            "Setelan" -> navigateInstant(Intent(
                                                this@FileBrowserActivity,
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
                    is Prompt.Input -> {
                        var value by androidx.compose.runtime.remember(prompt) {
                            mutableStateOf(prompt.initial)
                        }
                        Text(prompt.title, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(surfaceLow, RoundedCornerShape(16.dp))
                                .border(1.dp, outlineVariant, RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            if (value.isEmpty()) Text(prompt.hint,
                                color = onVariant.copy(alpha = 0.7f), fontSize = 14.sp,
                                fontFamily = Kaimux2026.Sans)
                            BasicTextField(
                                value = value, onValueChange = { value = it },
                                singleLine = true,
                                textStyle = TextStyle(color = onSurface, fontSize = 14.sp,
                                    fontFamily = Kaimux2026.Sans),
                                cursorBrush = SolidColor(Color.White),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        DialogButtons(
                            confirmLabel = getString(R.string.kaimux_ok),
                            onCancel = { mPrompt = null },
                            onConfirm = {
                                val v = value.trim()
                                mPrompt = null
                                if (v.isEmpty() || (!prompt.allowPath && v.contains("/")) ||
                                    v == "." || v == "..") {
                                    toast(R.string.kaimux_files_invalid_name)
                                } else prompt.onValue(v)
                            }
                        )
                    }
                    is Prompt.Confirm -> {
                        Text(prompt.title, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                        Text(prompt.message, color = onVariant, fontSize = 14.sp,
                            fontFamily = Kaimux2026.Sans)
                        DialogButtons(
                            confirmLabel = prompt.confirmLabel,
                            onCancel = { mPrompt = null },
                            onConfirm = { mPrompt = null; prompt.onConfirm() }
                        )
                    }
                    is Prompt.Info -> {
                        Text(prompt.title, color = onSurface, fontSize = 16.sp,
                            fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                        Text(prompt.message, color = onVariant, fontSize = 13.sp,
                            fontFamily = Kaimux2026.Mono)
                        DialogButtons(
                            confirmLabel = getString(R.string.kaimux_ok),
                            onCancel = { mPrompt = null },
                            onConfirm = { mPrompt = null }
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun DialogButtons(confirmLabel: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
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
}

private val CODE_EXT = setOf(
    "kt", "kts", "java", "js", "jsx", "mjs", "cjs", "ts", "tsx", "py", "c", "h",
    "cpp", "cc", "hpp", "cs", "go", "rs", "rb", "php", "pl", "lua", "sh", "bash",
    "zsh", "fish", "html", "htm", "css", "scss", "less", "sql", "swift", "dart",
    "vue", "svelte", "gradle"
)
private val CONFIG_EXT = setOf(
    "json", "xml", "yml", "yaml", "toml", "ini", "conf", "cfg", "properties",
    "env", "rc", "md", "markdown", "txt", "csv", "tsv", "log", "tex", "gitignore"
)
private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico")
private val AUDIO_EXT = setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus")
private val MEDIA_EXT = IMAGE_EXT + AUDIO_EXT + setOf("mp4", "mkv", "webm", "mov", "avi")
private val TEXT_EXT = CODE_EXT + CONFIG_EXT
private val TEXT_NAMES = setOf(
    "makefile", "dockerfile", "license", ".gitignore", ".bashrc", ".zshrc",
    ".profile", ".env", "readme"
)

private val KEYWORDS: Map<String, Set<String>> = mapOf(
    "kotlin" to setOf("package", "import", "class", "object", "interface", "fun", "val", "var",
        "return", "if", "else", "when", "for", "while", "do", "try", "catch", "finally", "throw",
        "throws", "private", "public", "protected", "internal", "open", "final", "abstract",
        "override", "suspend", "inline", "data", "sealed", "enum", "companion", "init", "this",
        "super", "null", "true", "false", "is", "as", "in", "out", "by", "lazy", "lateinit",
        "const", "operator", "infix", "reified", "typealias", "constructor", "get", "set", "it"),
    "java" to setOf("package", "import", "class", "interface", "enum", "extends", "implements",
        "public", "private", "protected", "static", "final", "abstract", "void", "int", "long",
        "short", "byte", "boolean", "char", "float", "double", "new", "return", "if", "else",
        "for", "while", "do", "switch", "case", "default", "break", "continue", "try", "catch",
        "finally", "throw", "throws", "this", "super", "null", "true", "false", "instanceof",
        "synchronized", "volatile", "transient", "native", "var", "record", "sealed", "permits"),
    "javascript" to setOf("const", "let", "var", "function", "return", "if", "else", "for",
        "while", "do", "switch", "case", "default", "break", "continue", "try", "catch",
        "finally", "throw", "new", "class", "extends", "import", "export", "from", "default",
        "async", "await", "yield", "typeof", "instanceof", "in", "of", "this", "null",
        "undefined", "true", "false", "delete", "void"),
    "typescript" to setOf("const", "let", "var", "function", "return", "if", "else", "for",
        "while", "switch", "case", "break", "continue", "try", "catch", "finally", "throw",
        "new", "class", "extends", "implements", "import", "export", "from", "async", "await",
        "interface", "type", "enum", "namespace", "public", "private", "protected", "readonly",
        "abstract", "static", "typeof", "keyof", "in", "of", "this", "null", "undefined",
        "true", "false", "as", "satisfies", "infer", "is"),
    "python" to setOf("def", "class", "return", "if", "elif", "else", "for", "while", "try",
        "except", "finally", "raise", "import", "from", "as", "with", "lambda", "yield",
        "async", "await", "pass", "break", "continue", "and", "or", "not", "in", "is", "None",
        "True", "False", "global", "nonlocal", "assert", "del", "self"),
    "shell" to setOf("if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done",
        "case", "esac", "function", "return", "exit", "export", "local", "readonly", "declare",
        "echo", "cd", "source", "set", "unset", "shift", "in"),
    "css" to setOf("important", "media", "keyframes", "root", "hover", "focus", "active",
        "before", "after", "first-child", "last-child", "not", "and", "or", "from", "to"),
    "c" to setOf("int", "char", "void", "float", "double", "long", "short", "unsigned", "signed",
        "struct", "union", "enum", "typedef", "static", "const", "volatile", "extern", "return",
        "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
        "sizeof", "NULL", "true", "false", "inline", "restrict"),
    "cpp" to setOf("class", "struct", "namespace", "template", "typename", "public", "private",
        "protected", "virtual", "override", "final", "static", "const", "constexpr", "auto",
        "void", "int", "long", "short", "char", "bool", "float", "double", "unsigned", "new",
        "delete", "return", "if", "else", "for", "while", "do", "switch", "case", "break",
        "continue", "try", "catch", "throw", "this", "nullptr", "true", "false", "using",
        "typedef", "enum", "inline", "friend", "operator", "sizeof", "noexcept", "ref", "var",
        "string", "async", "await", "foreach", "in", "out", "internal", "sealed", "abstract"),
    "rust" to setOf("fn", "let", "mut", "const", "static", "struct", "enum", "impl", "trait",
        "pub", "use", "mod", "crate", "self", "Self", "super", "return", "if", "else", "match",
        "for", "while", "loop", "break", "continue", "in", "as", "ref", "move", "async", "await",
        "dyn", "where", "type", "unsafe", "true", "false", "Some", "None", "Ok", "Err"),
    "go" to setOf("package", "import", "func", "var", "const", "type", "struct", "interface",
        "map", "chan", "go", "defer", "return", "if", "else", "for", "range", "switch", "case",
        "default", "break", "continue", "select", "fallthrough", "nil", "true", "false"),
    "sql" to setOf("SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
        "DELETE", "CREATE", "TABLE", "DROP", "ALTER", "INDEX", "JOIN", "LEFT", "RIGHT",
        "INNER", "OUTER", "ON", "GROUP", "BY", "ORDER", "LIMIT", "OFFSET", "AND", "OR", "NOT",
        "NULL", "PRIMARY", "KEY", "AS", "DISTINCT", "COUNT", "HAVING", "UNION", "ALL"),
    "lua" to setOf("local", "function", "end", "if", "then", "else", "elseif", "for", "while",
        "do", "repeat", "until", "return", "break", "in", "and", "or", "not", "nil", "true",
        "false"),
    "script" to setOf("def", "end", "class", "module", "return", "if", "elsif", "else", "unless",
        "while", "until", "for", "in", "do", "begin", "rescue", "ensure", "require", "include",
        "function", "echo", "new", "public", "private", "protected", "static", "var", "global",
        "true", "false", "null", "nil", "my", "sub", "use", "print")
)

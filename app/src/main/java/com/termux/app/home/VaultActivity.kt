package com.termux.app.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.termux.R
import com.termux.app.TermuxActivity
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Brankas (Stitch design, Kaii 2026-12-18). AES-256-GCM + Android
 * Keystore via VaultStore, FLAG_SECURE, biometric gate on reveal when
 * the device supports it, sensitive clipboard with auto-clear.
 * Existing app secrets are shown masked with their real source; provider
 * key and GitHub token still live in their legacy prefs (reported
 * honestly, not claimed migrated), SFTP passwords are Keystore-encrypted.
 */
class VaultActivity : AppCompatActivity() {

    private data class Row(
        val id: String, val name: String, val project: String,
        val category: String, val masked: String, val vaultItem: VaultStore.Item?,
        val sftpPasswordEnc: String? = null
    )

    private var mRows by mutableStateOf<List<Row>>(emptyList())
    private var mShownRows by mutableStateOf<List<Row>>(emptyList())
    private var mRowsLoading by mutableStateOf(true)
    private var mSearch by mutableStateOf("")
    private var mFilter by mutableStateOf("Semua")
    private var mDetail by mutableStateOf<Row?>(null)
    private var mRevealed by mutableStateOf<String?>(null)
    private var mShowAdd by mutableStateOf(false)
    private var mEditItem by mutableStateOf<VaultStore.Item?>(null)
    private var mMoreOpen by mutableStateOf(false)
    private var mConfirmDelete by mutableStateOf<Row?>(null)
    private val mMain = Handler(Looper.getMainLooper())
    private val mIo = Executors.newSingleThreadExecutor()
    private var mRowsGen = 0
    private var mClipClearRunnable: Runnable? = null
    private var mRevealRunnable: Runnable? = null
    private var mLastCopied: String? = null
    private var mClipGen = 0

    private val textMain get() = Kaimux2026.TextMain
    private val textDim get() = Kaimux2026.TextDim

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE)
        setContent { Screen() }
        BlurFocus.enter(this)
    }

    override fun onResume() {
        super.onResume()
        loadRows()
    }

    override fun onDestroy() {
        cancelClipTimer()
        cancelRevealTimer()
        mIo.shutdownNow()
        super.onDestroy()
    }

    private fun runIo(block: () -> Unit) {
        if (isFinishing || isDestroyed) return
        try {
            mIo.execute(block)
        } catch (_: Exception) {
        }
    }

    private fun cancelClipTimer() {
        mClipClearRunnable?.let { mMain.removeCallbacks(it) }
        mClipClearRunnable = null
        mClipGen++
    }

    private fun cancelRevealTimer() {
        mRevealRunnable?.let { mMain.removeCallbacks(it) }
        mRevealRunnable = null
    }

    private fun loadRows() {
        val gen = ++mRowsGen
        val ctx = applicationContext
        mRowsLoading = true
        runIo {
            val items = VaultStore.list(ctx)
            val rows = runCatching { buildRows(ctx, items) }.getOrDefault(emptyList())
            mMain.post {
                if (gen != mRowsGen || isFinishing || isDestroyed) return@post
                mRows = rows
                mRowsLoading = false
            }
        }
    }

    /** Dijalankan di IO thread: semua dekripsi Keystore & SftpStore.list di sini. */
    private fun buildRows(ctx: Context, items: List<VaultStore.Item>): List<Row> {
        val out = ArrayList<Row>()
        items.forEach { item ->
            out.add(Row(item.id, item.name, item.project, item.category,
                VaultStore.mask(VaultStore.decrypt(item.valueEnc)), item))
        }
        // Existing app secrets, masked, with honest source labels.
        runCatching {
            val key = AgnesAi.apiKey(ctx)
            if (!key.isNullOrEmpty()) {
                out.add(Row("existing-provider", "API_KEY_PROVIDER",
                    "Provider agent · penyimpanan lama", "API Key",
                    VaultStore.mask(key), null))
            }
        }
        runCatching {
            if (GitHubAuth.isConnected(ctx)) {
                val token = GitHubAuth.getToken(ctx)
                if (!token.isNullOrEmpty()) {
                    out.add(Row("existing-github", "GITHUB_TOKEN",
                        "GitHub · penyimpanan lama", "Token",
                        VaultStore.mask(token), null))
                }
            }
        }
        SftpStore.list(ctx).filter { it.hasPassword() }.forEach { profile ->
            out.add(Row("existing-sftp-" + profile.id,
                "SFTP_" + profile.name.uppercase().replace(Regex("[^A-Z0-9]"), "_"),
                "Host SFTP/SSH · terenkripsi Keystore", "Token",
                VaultStore.mask(SftpStore.decryptPassword(profile.passwordEnc)), null,
                profile.passwordEnc))
        }
        return out
    }

    /** Selalu dipanggil dari IO thread; tidak pernah menyentuh UI. */
    private fun valueOf(ctx: Context, row: Row): String {
        row.vaultItem?.let { return VaultStore.decrypt(it.valueEnc) }
        return when {
            row.id == "existing-provider" -> runCatching { AgnesAi.apiKey(ctx) ?: "" }
                .getOrDefault("")
            row.id == "existing-github" -> runCatching { GitHubAuth.getToken(ctx) ?: "" }
                .getOrDefault("")
            row.id.startsWith("existing-sftp-") ->
                row.sftpPasswordEnc?.let { SftpStore.decryptPassword(it) } ?: ""
            else -> ""
        }
    }

    private fun biometricGate(onSuccess: () -> Unit) {
        val canAuth = BiometricManager.from(this).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            // No biometric/PIN on device: proceed, gate unavailable honestly.
            onSuccess()
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Toast.makeText(this@VaultActivity,
                        "Verifikasi dibatalkan", Toast.LENGTH_SHORT).show()
                }
            })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle("Verifikasi untuk membuka Brankas")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build())
    }

    private fun reveal(row: Row) {
        biometricGate {
            if (isFinishing || isDestroyed) return@biometricGate
            val ctx = applicationContext
            runIo {
                val value = valueOf(ctx, row)
                mMain.post {
                    if (isFinishing || isDestroyed) return@post
                    mRevealed = value
                    cancelRevealTimer()
                    val hide = Runnable {
                        if (isFinishing || isDestroyed) return@Runnable
                        mRevealed = null
                        mRevealRunnable = null
                    }
                    mRevealRunnable = hide
                    mMain.postDelayed(hide, 15000)
                }
            }
        }
    }

    private fun copyValue(row: Row) {
        biometricGate {
            if (isFinishing || isDestroyed) return@biometricGate
            val ctx = applicationContext
            runIo {
                val value = valueOf(ctx, row)
                mMain.post {
                    if (isFinishing || isDestroyed) return@post
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("secret", value)
                    clip.description.extras = android.os.PersistableBundle().apply {
                        putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                    clipboard.setPrimaryClip(clip)
                    mLastCopied = value
                    Toast.makeText(this,
                        "Nilai disalin, clipboard dibersihkan 30 detik lagi",
                        Toast.LENGTH_SHORT).show()
                    cancelClipTimer()
                    val gen = mClipGen
                    val clear = Runnable {
                        if (gen != mClipGen) return@Runnable
                        if (isFinishing || isDestroyed) return@Runnable
                        if (mLastCopied != value) return@Runnable
                        val currentText = runCatching {
                            clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.coerceToText(this)?.toString()
                        }.getOrNull()
                        // Jangan pernah menghapus clipboard yang sudah diganti app lain.
                        if (currentText != value) return@Runnable
                        runCatching {
                            if (android.os.Build.VERSION.SDK_INT >= 28) {
                                clipboard.clearPrimaryClip()
                            } else {
                                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                            }
                        }
                        mLastCopied = null
                        mClipClearRunnable = null
                    }
                    mClipClearRunnable = clear
                    mMain.postDelayed(clear, 30000)
                }
            }
        }
    }

    @Composable
    private fun Screen() {
        DisposableEffect(Unit) {
            onDispose {
                cancelClipTimer()
                cancelRevealTimer()
            }
        }
        LaunchedEffect(mRows, mSearch, mFilter) {
            val rows = mRows
            val query = mSearch
            val filter = mFilter
            val result = withContext(Dispatchers.IO) {
                rows.filter { row ->
                    val filterOk = filter == "Semua" || row.category == filter
                    val searchOk = query.isBlank() ||
                        row.name.contains(query, true) ||
                        row.project.contains(query, true)
                    filterOk && searchOk
                }
            }
            if (!isFinishing && !isDestroyed) mShownRows = result
        }
        MaterialTheme(colorScheme = Kaimux2026.ColorScheme, typography = Kaimux2026.Typography) {
            Box(Modifier.fillMaxSize().background(Color(0xFF0E0E0E))) {
                Kaimux2026.AmbientBackdrop()
                Column(
                    Modifier.fillMaxSize()
                        .blurFocusBackground(mMoreOpen || mDetail != null)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val allRows = mRows
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("TERENKRIPSI · AES-256 · ${allRows.size} ITEM",
                                color = textDim, fontSize = 12.sp,
                                fontFamily = Kaimux2026.Mono)
                            Text("Brankas", color = textMain, fontSize = 32.sp,
                                lineHeight = 36.sp, fontFamily = Kaimux2026.Sans,
                                fontWeight = FontWeight.Bold)
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(role = Role.Button) {
                                    mEditItem = null
                                    mShowAdd = true
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_plus),
                                contentDescription = null, tint = Color(0xFF141313),
                                modifier = Modifier.size(16.dp))
                            Text("Tambah", color = Color(0xFF141313), fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp))
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                            .glassSurface(RoundedCornerShape(999.dp), cornerRadius = 999.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painterResource(R.drawable.ic_kaimux_search),
                            contentDescription = null, tint = textDim,
                            modifier = Modifier.size(16.dp))
                        BasicTextField(
                            value = mSearch, onValueChange = { mSearch = it },
                            singleLine = true,
                            textStyle = TextStyle(color = textMain, fontSize = 14.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.weight(1f).padding(start = 8.dp),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (mSearch.isEmpty()) Text("Cari key, proyek, layanan…",
                                        color = textDim, fontSize = 14.sp)
                                    inner()
                                }
                            }
                        )
                    }

                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Semua", "API Key", ".env", "Token").forEach { filter ->
                            val active = mFilter == filter
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .then(if (active) Modifier.background(Color.White)
                                        else Modifier.glassSurface(
                                            RoundedCornerShape(999.dp), cornerRadius = 999.dp))
                                    .clickable(role = Role.Button) { mFilter = filter }
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Text(filter,
                                    color = if (active) Color(0xFF141313) else textDim,
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }

                    val shown = mShownRows
                    if (shown.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(painterResource(R.drawable.ic_kaimux_key_off),
                                contentDescription = null, tint = textDim,
                                modifier = Modifier.size(28.dp))
                            Text(
                                if (allRows.isEmpty())
                                    if (mRowsLoading) "Memuat brankas…"
                                    else "Brankas masih kosong."
                                else "Tidak ada item yang cocok.",
                                color = textDim, fontSize = 14.sp)
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth()
                                .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                                .padding(vertical = 4.dp)
                        ) {
                            shown.forEach { row ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            mRevealed = null
                                            mDetail = row
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(painterResource(R.drawable.ic_kaimux_key),
                                        contentDescription = null, tint = Color.White,
                                        modifier = Modifier.size(20.dp))
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(row.name, color = textMain, fontSize = 14.sp,
                                            fontFamily = Kaimux2026.Mono,
                                            fontWeight = FontWeight.Medium, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                        Text("${row.project} · ${row.category} · ${row.masked}",
                                            color = textDim, fontSize = 12.sp,
                                            fontFamily = Kaimux2026.Mono, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(painterResource(R.drawable.ic_kaimux_visibility),
                                        contentDescription = "Lihat nilai", tint = textDim,
                                        modifier = Modifier.size(20.dp)
                                            .clickable(role = Role.Button) {
                                                mDetail = row
                                                reveal(row)
                                            }
                                            .padding(2.dp))
                                    Icon(painterResource(R.drawable.ic_kaimux_content_copy),
                                        contentDescription = "Salin nilai", tint = textDim,
                                        modifier = Modifier.size(20.dp)
                                            .clickable(role = Role.Button) { copyValue(row) }
                                            .padding(2.dp))
                                }
                            }
                        }
                    }
                }
                BottomNav()
                if (mMoreOpen) MoreSheet()
            }

            if (mShowAdd) AddEditor(mEditItem)
            mDetail?.let { row -> DetailSheet(row) }
            mConfirmDelete?.let { row ->
                AlertDialog(
                    onDismissRequest = { mConfirmDelete = null },
                    containerColor = Kaimux2026.Surface,
                    title = { Text("Hapus ${row.name} dari Brankas?", color = textMain) },
                    text = { Text("Item terenkripsi dihapus permanen.", color = textDim) },
                    confirmButton = {
                        TextButton(onClick = {
                            val item = row.vaultItem
                            mConfirmDelete = null
                            mDetail = null
                            if (item != null) {
                                val ctx = applicationContext
                                runIo {
                                    VaultStore.delete(ctx, item.id)
                                    mMain.post {
                                        if (!isFinishing && !isDestroyed) loadRows()
                                    }
                                }
                            }
                        }) { Text("Hapus", color = Kaimux2026.Danger) }
                    },
                    dismissButton = {
                        TextButton(onClick = { mConfirmDelete = null }) {
                            Text("Batal", color = textDim)
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun DetailSheet(row: Row) {
        AlertDialog(
            onDismissRequest = {
                mDetail = null
                mRevealed = null
            },
            containerColor = Kaimux2026.Surface,
            title = { Text(row.name, color = textMain, fontFamily = Kaimux2026.Mono) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${row.project} · ${row.category}", color = textDim,
                        fontSize = 13.sp, fontFamily = Kaimux2026.Mono)
                    Text(mRevealed ?: row.masked, color = textMain, fontSize = 14.sp,
                        fontFamily = Kaimux2026.Mono)
                    if (mRevealed != null) {
                        Text("Nilai tersembunyi otomatis dalam 15 detik.",
                            color = textDim, fontSize = 12.sp)
                    }
                    DetailAction(if (mRevealed == null) "Lihat nilai" else "Sembunyikan") {
                        if (mRevealed == null) reveal(row) else mRevealed = null
                    }
                    DetailAction("Salin Nilai") { copyValue(row) }
                    DetailAction("Pakai di " + AgentSettings.agentName(this@VaultActivity)) {
                        val ctx = applicationContext
                        runIo {
                            val value = valueOf(ctx, row)
                            mMain.post {
                                if (isFinishing || isDestroyed) return@post
                                if (value.isEmpty()) {
                                    Toast.makeText(this@VaultActivity, "Nilai kosong",
                                        Toast.LENGTH_SHORT).show()
                                } else {
                                    AgnesAi.saveSettings(this@VaultActivity, value,
                                        AgnesAi.model(this@VaultActivity),
                                        AgnesAi.baseUrl(this@VaultActivity))
                                    Toast.makeText(this@VaultActivity,
                                        "API key provider agent terpasang (termasking)",
                                        Toast.LENGTH_SHORT).show()
                                    mDetail = null
                                    mRevealed = null
                                }
                            }
                        }
                    }
                    if (row.vaultItem != null) {
                        DetailAction("Edit") {
                            mEditItem = row.vaultItem
                            mDetail = null
                            mShowAdd = true
                        }
                        Text("Hapus dari Brankas", color = Kaimux2026.Danger,
                            fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { mConfirmDelete = row }
                                .padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    mDetail = null
                    mRevealed = null
                }) { Text("Tutup", color = textDim) }
            }
        )
    }

    @Composable
    private fun DetailAction(label: String, onClick: () -> Unit) {
        Text(label, color = textMain, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { onClick() }
                .padding(vertical = 12.dp))
    }

    @Composable
    private fun AddEditor(existing: VaultStore.Item?) {
        var name by remember { mutableStateOf(existing?.name ?: "") }
        var value by remember { mutableStateOf("") }
        var project by remember { mutableStateOf(existing?.project ?: "") }
        var category by remember { mutableStateOf(existing?.category ?: "API Key") }
        AlertDialog(
            onDismissRequest = { mShowAdd = false },
            containerColor = Kaimux2026.Surface,
            title = {
                Text(if (existing == null) "Tambah Secret" else "Edit Secret",
                    color = textMain)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nama key") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value, { value = it },
                        label = {
                            Text(if (existing != null) "Nilai (kosong = tidak diganti)"
                                else "Nilai")
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(project, { project = it },
                        label = { Text("Proyek / layanan") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("API Key", ".env", "Token").forEach { option ->
                            val active = category == option
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .then(if (active) Modifier.background(Color.White)
                                        else Modifier.glassSurface(
                                            RoundedCornerShape(999.dp), cornerRadius = 999.dp))
                                    .clickable(role = Role.Button) { category = option }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(option,
                                    color = if (active) Color(0xFF141313) else textDim,
                                    fontSize = 12.sp, fontFamily = Kaimux2026.Mono)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val normalized = name.trim().uppercase()
                        .replace(Regex("[^A-Z0-9]"), "_")
                    if (normalized.isEmpty() ||
                        (existing == null && value.isEmpty())) {
                        Toast.makeText(this@VaultActivity,
                            "Nama dan nilai wajib diisi", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    val existingId = existing?.id
                    val existingEnc = existing?.valueEnc ?: ""
                    val projectValue = project.trim().ifEmpty { "Umum" }
                    val categoryValue = category
                    val valueInput = value
                    val ctx = applicationContext
                    runIo {
                        val item = VaultStore.Item().apply {
                            id = existingId ?: UUID.randomUUID().toString()
                            name = normalized
                            project = projectValue
                            this.category = categoryValue
                            valueEnc = if (valueInput.isNotEmpty())
                                VaultStore.encrypt(valueInput) else existingEnc
                        }
                        if (item.valueEnc.isEmpty()) {
                            mMain.post {
                                if (isFinishing || isDestroyed) return@post
                                Toast.makeText(this@VaultActivity,
                                    "Enkripsi gagal, item tidak disimpan",
                                    Toast.LENGTH_LONG).show()
                            }
                            return@runIo
                        }
                        VaultStore.save(ctx, item)
                        mMain.post {
                            if (isFinishing || isDestroyed) return@post
                            mShowAdd = false
                            Toast.makeText(this@VaultActivity, "Tersimpan terenkripsi",
                                Toast.LENGTH_SHORT).show()
                            loadRows()
                        }
                    }
                }) { Text("Simpan Terenkripsi", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { mShowAdd = false }) {
                    Text("Batal", color = textDim)
                }
            }
        )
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
                                    0 -> BlurFocus.exitThen(this@VaultActivity) {
                                        startActivity(Intent(this@VaultActivity,
                                            TermuxActivity::class.java))
                                    }
                                    1 -> BlurFocus.exitThen(this@VaultActivity) {
                                        startActivity(Intent(this@VaultActivity,
                                            KaimuxHomeActivity::class.java))
                                    }
                                    else -> mMoreOpen = !mMoreOpen
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(icon), contentDescription = label,
                            tint = if (active) Color(0xFF141313) else textDim,
                            modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun MoreSheet() {
        Box(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
            contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.widthIn(max = 366.dp).fillMaxWidth()
                    .background(Color(0xF21C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("MENU LAINNYA", color = textDim, fontSize = 12.sp,
                        fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape)
                        .background(Color(0xFF201F1F))
                        .clickable { mMoreOpen = false }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_kaimux_close),
                            contentDescription = "Tutup menu lainnya", tint = textDim,
                            modifier = Modifier.size(16.dp))
                    }
                }
                val tiles = listOf(
                    Triple(R.drawable.ic_kaimux_folder, "File", false),
                    Triple(R.drawable.ic_kaimux_music_note, "Musik", false),
                    Triple(R.drawable.ic_kaimux_github, "GitHub", false),
                    Triple(R.drawable.ic_kaimux_smart_toy,
                        AgentSettings.agentName(this@VaultActivity), false),
                    Triple(R.drawable.ic_kaimux_dns, "SFTP", false),
                    Triple(R.drawable.ic_kaimux_terminal, "SSH", false),
                    Triple(R.drawable.ic_kaimux_key, "Brankas", true),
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
                                    .border(1.dp, Color(0xFF353434), RoundedCornerShape(20.dp))
                                    .clickable(role = Role.Button) {
                                        mMoreOpen = false
                                        when (label) {
                                            "File" -> startActivity(Intent(
                                                this@VaultActivity, FileBrowserActivity::class.java))
                                            "Musik" -> startActivity(Intent(
                                                this@VaultActivity, MusicActivity::class.java))
                                            "GitHub" -> startActivity(Intent(
                                                this@VaultActivity,
                                                if (GitHubAuth.isConnected(this@VaultActivity))
                                                    GitHubActivity::class.java
                                                else GitHubConnectActivity::class.java))
                                            "SFTP" -> startActivity(Intent(
                                                this@VaultActivity, SftpActivity::class.java))
                                            "SSH" -> startActivity(Intent(
                                                this@VaultActivity, SshManagerActivity::class.java))
                                            "Brankas" -> {}
                                            "Log" -> startActivity(Intent(
                                                this@VaultActivity, LogActivity::class.java))
                                            "Setelan" -> startActivity(Intent(
                                                this@VaultActivity,
                                                com.termux.app.activities.SettingsActivity::class.java))
                                            else -> startActivity(Intent(
                                                this@VaultActivity, AiActivity::class.java))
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
                                    color = if (active) Color(0xFF141313) else textMain,
                                    fontSize = 11.sp, fontFamily = Kaimux2026.Mono,
                                    maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

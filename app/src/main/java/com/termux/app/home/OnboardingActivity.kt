package com.termux.app.home

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.termux.R
import com.termux.shared.activity.media.AppCompatActivityUtils
import com.termux.shared.theme.NightMode
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Setup 2 langkah, persis desain Stitch Monochrome Glass: (1) nama panggilan
 * dengan preview slug shell + sapaan jam asli, (2) foto profil orb
 * monokrom dari galeri/kamera asli. Nama disimpan ke preferensi yang sama
 * dengan greeting Home/Musik (MusicProviders), foto ke portrait_uri yang
 * sama dengan Foto Home di Pengaturan (posisi/ukuran tidak direset).
 * Muncul sekali sebagai first-run (lihat KaimuxHomeActivity), bisa dibuka
 * ulang dari Pengaturan > Foto Home > Setup nama & foto.
 */
class OnboardingActivity : AppCompatActivity() {

    companion object {
        @JvmField
        val PREF_ONBOARDING_DONE: String = "onboarding_done"
        const val EXTRA_REENTRY = "com.termux.app.home.EXTRA_SETUP_REENTRY"
        private const val REQ_STORAGE = 41
    }

    private val bg = Color(0xFF0E0E0E)
    private val surfaceLow = Color(0xFF1C1B1B)
    private val surfaceContainer = Color(0xFF201F1F)
    private val onSurface = Color(0xFFF4F0EF)
    private val onVariant = Color(0xFFC4C7C7)
    private val outlineVariant = Color(0xFF353434)

    private var mStep by mutableStateOf(1)
    private var mName by mutableStateOf("")
    private var mPhoto by mutableStateOf<Bitmap?>(null)
    private var mPhotoChanged = false
    private var mPhotoUri: Uri? = null
    private var mPhotoLoadGen = 0
    private var mShowPermissions by mutableStateOf(false)
    private var mFinished = false
    private var mStorageRequested = false
    private val mExecutor = Executors.newSingleThreadExecutor()

    private val mGalleryPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val picked = uri ?: return@registerForActivityResult
            mPhotoUri = picked
            mPhotoChanged = true
            loadPhotoPreview(picked, fromPicker = true)
        }

    private val mCameraPicker =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
            if (bitmap != null) {
                mPhoto = bitmap
                mPhotoUri = null
                mPhotoChanged = true
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Kaimux2026.applyGlassOverlay(this)
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true)
        KaimuxSystemBars.apply(this)

        val savedName = MusicProviders.profileName(this)
        mName = savedInstanceState?.getString("name") ?: savedName
        mStep = savedInstanceState?.getInt("step", 1) ?: 1
        mPhotoChanged = savedInstanceState?.getBoolean("photo_changed", false) ?: false
        mPhotoUri = savedInstanceState?.getString("photo_uri")?.let {
            runCatching { Uri.parse(it) }.getOrNull()
        }
        val restoredUri = mPhotoUri
        if (mPhotoChanged && restoredUri != null) {
            loadPhotoPreview(restoredUri, fromPicker = false, restoring = true)
        } else {
            loadSavedPhoto()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (mShowPermissions) mShowPermissions = false
                else if (mStep == 2) mStep = 1
                else skip()
            }
        })

        setContent {
            MaterialTheme(colorScheme = Kaimux2026.ColorScheme,
                typography = Kaimux2026.Typography) {
                SetupScreen()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("name", mName)
        outState.putInt("step", mStep)
        outState.putBoolean("photo_changed", mPhotoChanged)
        mPhotoUri?.let { outState.putString("photo_uri", it.toString()) }
    }

    override fun onDestroy() {
        mExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun loadSavedPhoto() {
        val value = getSharedPreferences("kaimux_home", MODE_PRIVATE)
            .getString("portrait_uri", null)
        if (value.isNullOrEmpty()) return
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return
        loadPhotoPreview(uri, fromPicker = false)
    }

    private fun loadPhotoPreview(uri: Uri, fromPicker: Boolean, restoring: Boolean = false) {
        val gen = ++mPhotoLoadGen
        try {
            mExecutor.execute {
                val bitmap = decodeScaledBitmap(uri)
                runOnUiThread {
                    if (isFinishing || isDestroyed || gen != mPhotoLoadGen) return@runOnUiThread
                    if (bitmap != null) {
                        when {
                            fromPicker -> {
                                mPhotoUri = uri
                                mPhotoChanged = true
                                mPhoto = bitmap
                            }
                            restoring -> mPhoto = bitmap
                            !mPhotoChanged -> mPhoto = bitmap
                        }
                    } else if (fromPicker) {
                        Toast.makeText(this, "Foto tidak bisa dibaca",
                            Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (_: Exception) {
            // Executor sedang dimatikan karena activity sudah ditutup.
        }
    }

    /** Decode dengan bounds + inSampleSize agar foto 12MP+ tidak OOM di UI. */
    private fun decodeScaledBitmap(uri: Uri): Bitmap? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxSide / sample > 1080) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        } catch (_: OutOfMemoryError) {
            return null
        } catch (_: Exception) {
            return null
        }
    }

    private fun slug(name: String): String {
        val cleaned = name.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "")
        return cleaned.ifEmpty { "kaii" }
    }

    private fun greeting(name: String): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val base = when {
            hour in 5 until 11 -> "Selamat pagi"
            hour in 11 until 15 -> "Selamat siang"
            hour in 15 until 19 -> "Selamat sore"
            else -> "Selamat malam"
        }
        return "$base ${name.ifBlank { "Kaii" }}"
    }

    private fun next() {
        if (mName.trim().isEmpty()) {
            Toast.makeText(this, "Isi nama panggilan dulu, atau ketuk Lewati",
                Toast.LENGTH_SHORT).show()
            return
        }
        mStep = 2
    }

    private fun skip() {
        // Lewati: nama yang sudah terisi tetap disimpan, status selesai
        // dicatat supaya setup tidak muncul lagi tiap buka app.
        finishSetup(saveName = mName.trim().isNotEmpty(), savePhoto = false)
    }

    private fun finishSetup(saveName: Boolean, savePhoto: Boolean) {
        if (mFinished) return
        mFinished = true
        if (saveName && mName.trim().isNotEmpty())
            MusicProviders.saveProfileName(this, mName.trim())
        val photo = if (savePhoto && mPhotoChanged) mPhoto else null
        if (photo != null) {
            savePhoto(photo) {
                if (!isFinishing && !isDestroyed) finish()
            }
        } else {
            getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                .putBoolean(PREF_ONBOARDING_DONE, true).apply()
            finish()
        }
    }

    /** Foto disalin ke penyimpanan app di background; portrait_uri yang sama
     *  dengan Foto Home. Skala/offset yang sudah diatur user tidak disentuh. */
    private fun savePhoto(bitmap: Bitmap, onDone: () -> Unit) {
        try {
            mExecutor.execute {
                var error: String? = null
                try {
                    val file = File(filesDir, "profile_photo.jpg")
                    FileOutputStream(file).use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out))
                            error = "kompresi JPEG gagal"
                    }
                    val prefs = getSharedPreferences("kaimux_home", MODE_PRIVATE)
                    val edit = prefs.edit().putBoolean(PREF_ONBOARDING_DONE, true)
                    if (error == null) {
                        edit.putString("portrait_uri", Uri.fromFile(file).toString())
                    }
                    edit.apply()
                } catch (e: OutOfMemoryError) {
                    error = "memori tidak cukup"
                    getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                        .putBoolean(PREF_ONBOARDING_DONE, true).apply()
                } catch (e: Exception) {
                    error = e.message ?: "kesalahan tidak diketahui"
                    getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                        .putBoolean(PREF_ONBOARDING_DONE, true).apply()
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (error != null) {
                        Toast.makeText(this, "Foto gagal disimpan: $error",
                            Toast.LENGTH_LONG).show()
                    }
                    onDone()
                }
            }
        } catch (_: Exception) {
            // Executor sudah mati: jangan biarkan UI menggantung.
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this, "Foto gagal disimpan",
                    Toast.LENGTH_LONG).show()
                onDone()
            }
        }
    }

    // Izin dari onboarding lama dipertahankan aksesnya.
    private fun requestStorage() {
        val granted = ContextCompat.checkSelfPermission(this,
            Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            Toast.makeText(this, R.string.kaimux_onboarding_storage_granted,
                Toast.LENGTH_SHORT).show()
            return
        }
        val permanentDeny = mStorageRequested &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this,
                Manifest.permission.READ_EXTERNAL_STORAGE)
        if (permanentDeny) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")))
            return
        }
        mStorageRequested = true
        ActivityCompat.requestPermissions(this, arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
    }

    override fun onRequestPermissionsResult(requestCode: Int,
                                            permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            Toast.makeText(this,
                if (granted) R.string.kaimux_onboarding_storage_granted
                else R.string.kaimux_onboarding_storage_denied,
                if (granted) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
        }
    }

    private fun openNotifSettings() {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun notificationsEnabled(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        return manager?.areNotificationsEnabled() ?: true
    }

    private fun storageGranted(): Boolean =
        ContextCompat.checkSelfPermission(this,
            Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    // ---------- UI ----------

    @Composable
    private fun SetupScreen() {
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
                Modifier.fillMaxSize().systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Header()
                if (mStep == 1) StepName() else StepPhoto()
            }

            if (mShowPermissions) PermissionsDialog()
        }
    }

    @Composable
    private fun Header() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (mStep == 2) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .glassSurface(CircleShape, cornerRadius = 999.dp)
                        .clickable(role = Role.Button) { mStep = 1 },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(R.drawable.ic_kaimux_arrow_back),
                        contentDescription = "Kembali ke isian nama",
                        tint = onSurface, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
            }
            Text("$mStep / 2", color = onVariant, fontSize = 13.sp,
                fontFamily = Kaimux2026.Mono)
            Spacer(Modifier.width(12.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(if (mStep == 1) 2f else 1f).height(4.dp)
                    .clip(CircleShape)
                    .background(if (mStep == 1) Color.White
                        else Color.White.copy(alpha = 0.25f)))
                Box(Modifier.weight(if (mStep == 2) 2f else 1f).height(4.dp)
                    .clip(CircleShape)
                    .background(if (mStep == 2) Color.White
                        else Color.White.copy(alpha = 0.25f)))
            }
            Spacer(Modifier.width(12.dp))
            Text("Lewati", color = onSurface, fontSize = 13.sp,
                fontFamily = Kaimux2026.Mono,
                modifier = Modifier.clip(CircleShape)
                    .glassSurface(CircleShape, cornerRadius = 999.dp)
                    .clickable(role = Role.Button) { skip() }
                    .padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }

    @Composable
    private fun StepName() {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("KAIMUX OS", color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, letterSpacing = 1.sp)
                Text("Siapa namamu?", color = onSurface, fontSize = 36.sp,
                    lineHeight = 40.sp, fontFamily = Kaimux2026.Sans,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.75).sp)
                Text("Nama panggilan ini dipakai untuk sapaan di beranda dan musik, " +
                    "juga jadi identitas sesi terminalmu.",
                    color = onVariant, fontSize = 14.sp, lineHeight = 20.sp,
                    fontFamily = Kaimux2026.Sans)
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(R.drawable.ic_kaimux_person),
                    contentDescription = null, tint = onVariant,
                    modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (mName.isEmpty())
                        Text("Ketik nama panggilan...",
                            color = onVariant.copy(alpha = 0.7f), fontSize = 20.sp,
                            fontFamily = Kaimux2026.Sans)
                    BasicTextField(
                        value = mName,
                        onValueChange = { mName = it },
                        singleLine = true,
                        textStyle = TextStyle(color = onSurface, fontSize = 20.sp,
                            fontFamily = Kaimux2026.Sans,
                            fontWeight = FontWeight.SemiBold),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${slug(mName)}@kaimux:~$", color = onVariant, fontSize = 13.sp,
                    fontFamily = Kaimux2026.Mono, modifier = Modifier.weight(1f))
                Text(greeting(mName.trim()), color = onSurface, fontSize = 13.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
            }
            Text("Preview identitas — prompt shell aslimu tidak diubah.",
                color = onVariant.copy(alpha = 0.8f), fontSize = 11.sp,
                fontFamily = Kaimux2026.Mono)
            PrimaryButton("Lanjut", R.drawable.ic_kaimux_arrow_forward) { next() }
            Text("Izin penyimpanan & notifikasi",
                color = onVariant, fontSize = 13.sp, fontFamily = Kaimux2026.Mono,
                modifier = Modifier.clip(CircleShape)
                    .clickable(role = Role.Button) { mShowPermissions = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }

    @Composable
    private fun StepPhoto() {
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("KAIMUX OS", color = onVariant, fontSize = 12.sp,
                    fontFamily = Kaimux2026.Mono, letterSpacing = 1.sp)
                Text("Pasang fotomu", color = onSurface, fontSize = 36.sp,
                    lineHeight = 40.sp, fontFamily = Kaimux2026.Sans,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.75).sp)
                Text("Foto ini tampil monokrom di beranda, musik, dan GitHub. " +
                    "Avatar GitHub aslimu tetap dipakai saat akun terhubung.",
                    color = onVariant, fontSize = 14.sp, lineHeight = 20.sp,
                    fontFamily = Kaimux2026.Sans)
            }
            Box(
                Modifier.size(196.dp).clip(CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(176.dp).clip(CircleShape)
                        .glassSurface(CircleShape, cornerRadius = 999.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val photo = mPhoto
                    if (photo != null) {
                        Image(
                            bitmap = photo.asImageBitmap(),
                            contentDescription = "Foto profil",
                            contentScale = ContentScale.Crop,
                            colorFilter = ColorFilter.colorMatrix(
                                ColorMatrix().apply { setToSaturation(0f) }),
                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(painterResource(R.drawable.ic_kaimux_person),
                                contentDescription = null, tint = onVariant,
                                modifier = Modifier.size(48.dp))
                            Icon(painterResource(R.drawable.ic_kaimux_plus),
                                contentDescription = null, tint = onVariant,
                                modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassButton("Galeri", R.drawable.ic_kaimux_photo_library,
                    Modifier.weight(1f)) {
                    mGalleryPicker.launch(arrayOf("image/*"))
                }
                GlassButton("Kamera", R.drawable.ic_kaimux_camera,
                    Modifier.weight(1f)) {
                    try {
                        mCameraPicker.launch(null)
                    } catch (e: Exception) {
                        Toast.makeText(this@OnboardingActivity,
                            "Kamera tidak tersedia di perangkat ini",
                            Toast.LENGTH_LONG).show()
                    }
                }
            }
            PrimaryButton("Selesai & Masuk", R.drawable.ic_kaimux_check) {
                finishSetup(saveName = true, savePhoto = true)
            }
        }
    }

    @Composable
    private fun PrimaryButton(label: String, icon: Int, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clip(CircleShape)
                .background(Color.White, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = Color(0xFF141313), fontSize = 16.sp,
                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(icon), contentDescription = null,
                tint = Color(0xFF141313), modifier = Modifier.size(20.dp))
        }
    }

    @Composable
    private fun GlassButton(label: String, icon: Int, modifier: Modifier,
                            onClick: () -> Unit) {
        Row(
            modifier.clip(CircleShape)
                .glassSurface(CircleShape, cornerRadius = 999.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), contentDescription = null,
                tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, color = onSurface, fontSize = 15.sp,
                fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    private fun PermissionsDialog() {
        Dialog(onDismissRequest = { mShowPermissions = false }) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF1C1B1B), RoundedCornerShape(24.dp))
                    .glassSurface(RoundedCornerShape(24.dp), cornerRadius = 24.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Izin", color = onSurface, fontSize = 16.sp,
                    fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold)
                Text(
                    if (storageGranted()) "Penyimpanan: sudah diizinkan"
                    else "Penyimpanan: belum diizinkan — untuk akses file di luar folder Kaimux.",
                    color = onVariant, fontSize = 13.sp, fontFamily = Kaimux2026.Sans)
                if (!storageGranted())
                    GlassButton("Izinkan penyimpanan", R.drawable.ic_kaimux_folder,
                        Modifier.fillMaxWidth()) { requestStorage() }
                Text(
                    if (notificationsEnabled()) "Notifikasi: aktif"
                    else "Notifikasi: mati — untuk status sesi dan unduhan.",
                    color = onVariant, fontSize = 13.sp, fontFamily = Kaimux2026.Sans)
                if (!notificationsEnabled())
                    GlassButton("Atur notifikasi", R.drawable.ic_kaimux_check,
                        Modifier.fillMaxWidth()) { openNotifSettings() }
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End) {
                    Text("Tutup", color = Color(0xFF141313), fontSize = 14.sp,
                        fontFamily = Kaimux2026.Sans, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(CircleShape)
                            .background(Color.White, CircleShape)
                            .clickable(role = Role.Button) { mShowPermissions = false }
                            .padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
        }
    }
}

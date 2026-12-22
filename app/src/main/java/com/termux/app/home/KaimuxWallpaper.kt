package com.termux.app.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.InputStream

/**
 * User wallpaper shared by every Kaimux page. The picked URI lives in the
 * existing "kaimux_home" prefs so old installs keep their wallpaper.
 */
object KaimuxWallpaper {
    fun interface Callback {
        fun run()
    }

    const val PREFS = "kaimux_home"
    const val KEY = "wallpaper_uri"
    const val SCRIM_ALPHA = 0.62f
    private const val TAG = "kaimux_wallpaper"
    private const val TAG_SCRIM = "kaimux_wallpaper_scrim"
    private const val MAX_DIM = 1600

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val pending = ArrayList<Callback>()
    private var loading = false
    private var loadingUri: String? = null
    private var loadedUri: String? = null
    private var generation = 0

    private var bitmapState by mutableStateOf<Bitmap?>(null)
    private val originalBackgrounds = java.util.WeakHashMap<View, android.graphics.drawable.Drawable?>()

    val bitmap: Bitmap? get() = bitmapState

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun uri(context: Context): String? =
        prefs(context).getString(KEY, null)?.takeIf { it.isNotBlank() }

    fun isSet(context: Context): Boolean = uri(context) != null

    fun displayName(context: Context, value: String): String {
        try {
            context.contentResolver.query(Uri.parse(value), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return Uri.parse(value).lastPathSegment?.substringAfterLast('/') ?: "Wallpaper"
    }

    /** Store a newly picked image and refresh every visible page. */
    @JvmOverloads
    fun set(context: Context, uri: Uri, onDone: Callback? = null) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
        val previous = uri(context)
        if (previous != null && previous != uri.toString()) releasePermission(context, previous)
        prefs(context).edit().putString(KEY, uri.toString()).apply()
        refresh(context, force = true, onDone = onDone)
    }

    @JvmOverloads
    fun clear(context: Context, onDone: Callback? = null) {
        val previous = uri(context)
        prefs(context).edit().remove(KEY).apply()
        if (previous != null) releasePermission(context, previous)
        refresh(context, force = true, onDone = onDone)
    }

    private fun releasePermission(context: Context, value: String) {
        try {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(value), Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
    }

    /**
     * Decode the current wallpaper if needed. Safe to call from every
     * composition/resume: the decoded bitmap is cached per URI.
     */
    @JvmOverloads
    fun refresh(context: Context, force: Boolean = false, onDone: Callback? = null) {
        val requested = uri(context)
        synchronized(lock) {
            if (!force && requested == loadedUri && (requested == null || bitmapState != null)) {
                if (onDone != null) main.post { onDone.run() }
                return
            }
            if (loading && requested == loadingUri) {
                if (onDone != null) pending.add(onDone)
                return
            }
            generation++
            val gen = generation
            loadedUri = requested
            loadingUri = requested
            if (requested == null) {
                bitmapState = null
                loading = false
                if (onDone != null) main.post { onDone.run() }
                return
            }
            loading = true
            if (onDone != null) pending.add(onDone)
            val appContext = context.applicationContext
            Thread({
                val decoded = decode(appContext, Uri.parse(requested), MAX_DIM)
                main.post {
                    val callbacks: List<Callback>
                    synchronized(lock) {
                        if (gen != generation) return@post
                        loading = false
                        if (decoded == null) {
                            if (uri(appContext) == requested) {
                                prefs(appContext).edit().remove(KEY).apply()
                            }
                            loadedUri = null
                            bitmapState = null
                        } else {
                            bitmapState = decoded
                        }
                        callbacks = pending.toList()
                        pending.clear()
                    }
                    callbacks.forEach { it.run() }
                }
            }, "kaimux-wallpaper").start()
        }
    }

    private fun decode(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * View-based pages (Settings, editor, GitHub connect, Monochrome check):
     * insert wallpaper + scrim behind the content root. Compose pages render
     * WallpaperLayer themselves instead.
     */
    fun attach(activity: Activity) {
        if (activity == null || activity.isFinishing) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (activity.javaClass.name == "com.termux.app.TermuxActivity") return
        var image = content.findViewWithTag<ImageView>(TAG)
        val root = if (image == null) {
            content.getChildAt(0)
        } else {
            content.getChildAt(2)
        } ?: return
        if (root is androidx.compose.ui.platform.ComposeView) return

        if (image == null) {
            val scrim = View(activity).apply {
                tag = TAG_SCRIM
                visibility = View.GONE
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.argb((SCRIM_ALPHA * 255).toInt(), 0, 0, 0))
            }
            image = ImageView(activity).apply {
                tag = TAG
                scaleType = ImageView.ScaleType.CENTER_CROP
                visibility = View.GONE
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            originalBackgrounds[root] = root.background
            content.addView(image, 0)
            content.addView(scrim, 1)
        }
        val scrim = content.findViewWithTag<View>(TAG_SCRIM)
        val current = bitmapState
        if (current != null) {
            image.setImageBitmap(current)
            image.visibility = View.VISIBLE
            scrim?.visibility = View.VISIBLE
            root.background = null
        } else if (uri(activity) != null) {
            // Decode in flight/first attach: re-attach once the bitmap lands.
            refresh(activity, onDone = Callback { attach(activity) })
            image.visibility = View.GONE
            scrim?.visibility = View.GONE
        } else {
            image.visibility = View.GONE
            scrim?.visibility = View.GONE
            originalBackgrounds.remove(root)?.let { root.background = it }
        }
    }
}

/** Wallpaper + dark scrim drawn behind a Compose screen. */
@Composable
fun KaimuxWallpaperLayer(
    scrimAlpha: Float = KaimuxWallpaper.SCRIM_ALPHA,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bitmap = KaimuxWallpaper.bitmap
    LaunchedEffect(context) { KaimuxWallpaper.refresh(context) }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
        )
    }
}

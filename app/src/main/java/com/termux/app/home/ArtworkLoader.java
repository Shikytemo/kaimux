package com.termux.app.home;

import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loads album art from MediaStore or the file's embedded picture. */
public final class ArtworkLoader {

    public interface Callback {
        void onArtwork(Bitmap bitmap);
    }

    private static final int MAX_PIXELS = 720;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> CACHE =
        new LruCache<String, Bitmap>(12 * 1024 * 1024) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount();
            }
        };

    private ArtworkLoader() {}

    // Cache key includes the artwork source, not just track identity:
    // a provider updating artUrl, a different album, or a replaced local
    // file must not keep serving the old cover until process death.
    private static String cacheKey(Track track) {
        StringBuilder key = new StringBuilder(track.stableKey()).append('|');
        if (!TextUtils.isEmpty(track.artUrl)) key.append(track.artUrl);
        key.append('|').append(track.albumId);
        if (!TextUtils.isEmpty(track.path)) {
            java.io.File file = new java.io.File(track.path);
            if (file.exists()) key.append('|').append(file.lastModified()).append(':').append(file.length());
        }
        return key.toString();
    }

    public static Bitmap getCached(Track track) {
        return track == null ? null : CACHE.get(cacheKey(track));
    }

    public static void load(Context context, Track track, Callback callback) {
        if (track == null) {
            callback.onArtwork(null);
            return;
        }
        String key = cacheKey(track);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            callback.onArtwork(cached);
            return;
        }
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            Bitmap bitmap = loadBlocking(app, track);
            if (bitmap != null) {
                // Drop stale variants of the same track (old artUrl/mtime).
                String prefix = track.stableKey() + "|";
                for (String old : CACHE.snapshot().keySet())
                    if (old.startsWith(prefix) && !old.equals(key)) CACHE.remove(old);
                CACHE.put(key, bitmap);
            }
            Bitmap result = bitmap;
            MAIN.post(() -> callback.onArtwork(result));
        });
    }

    private static Bitmap loadBlocking(Context context, Track track) {
        Bitmap bitmap = null;
        if (!TextUtils.isEmpty(track.artUrl)) {
            try {
                java.net.HttpURLConnection connection =
                    (java.net.HttpURLConnection) new java.net.URL(track.artUrl).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(10000);
                connection.setRequestProperty("User-Agent", "Kaimux/1.0");
                try (InputStream in = connection.getInputStream()) {
                    bitmap = decode(in);
                } finally {
                    connection.disconnect();
                }
            } catch (Exception ignored) {}
        }
        if (bitmap != null) return bitmap;
        if (track.albumId > 0) {
            try {
                Uri art = ContentUris.withAppendedId(
                    Uri.parse("content://media/external/audio/albumart"), track.albumId);
                try (InputStream in = context.getContentResolver().openInputStream(art)) {
                    bitmap = decode(in);
                }
            } catch (Exception ignored) {}
        }
        if (bitmap != null) return bitmap;

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            if (!TextUtils.isEmpty(track.path)) {
                retriever.setDataSource(track.path);
            } else {
                retriever.setDataSource(context, Uri.parse(track.uri));
            }
            byte[] embedded = retriever.getEmbeddedPicture();
            if (embedded != null && embedded.length > 0) bitmap = decode(embedded);
        } catch (Exception ignored) {
        } finally {
            try { retriever.release(); } catch (Exception ignored) {}
        }
        return bitmap;
    }

    private static Bitmap decode(InputStream stream) throws Exception {
        if (stream == null) return null;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = stream.read(buffer)) != -1) out.write(buffer, 0, read);
        return decode(out.toByteArray());
    }

    private static Bitmap decode(byte[] data) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        int sample = 1;
        while (bounds.outWidth / sample > MAX_PIXELS || bounds.outHeight / sample > MAX_PIXELS)
            sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, options);
    }
}

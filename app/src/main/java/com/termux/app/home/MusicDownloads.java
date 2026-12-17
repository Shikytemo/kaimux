package com.termux.app.home;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** Saves a track into the public Music folder (Music/Kaimux). */
public final class MusicDownloads {

    private MusicDownloads() {}

    public static void download(Context context, Track track) {
        final Context app = context.getApplicationContext();
        final String name = fileName(track);
        final Handler main = new Handler(Looper.getMainLooper());
        Toast.makeText(context, context.getString(
            R.string.kaimux_music_download_started, track.displayTitle()),
            Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            Sink sink = null;
            try {
                String path = track.path;
                if (path != null && !path.isEmpty()) {
                    sink = open(app, name);
                    copy(new FileInputStream(new File(path)), sink.stream);
                } else {
                    String uri = track.uri;
                    if (uri == null || !uri.startsWith("http")) throw new Exception("no source");
                    if (MusicProviders.SOUNDCLOUD.equals(track.provider)) {
                        // uri is a transcoding endpoint; only progressive MP3
                        // can be saved as a file, HLS is stream-only
                        uri = SoundCloudProvider.resolveStream(app, uri);
                        if (uri.contains(".m3u8")) throw new Exception("stream only");
                    }
                    File cached = MusicPlayerService.cachedStreamFile(app, uri);
                    sink = open(app, name);
                    if (cached != null && cached.isFile()) {
                        copy(new FileInputStream(cached), sink.stream);
                    } else {
                        fetch(uri, sink.stream);
                    }
                }
                sink.finish();
                remember(app, track, name);
                main.post(() -> Toast.makeText(app, app.getString(
                    R.string.kaimux_music_download_done, name), Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                if (sink != null) sink.abort();
                // Stream-only tracks will never download; say so instead of
                // sending the user to check their connection and retry.
                int message = "stream only".equals(e.getMessage())
                    ? R.string.kaimux_music_download_stream_only
                    : R.string.kaimux_music_download_failed;
                main.post(() -> Toast.makeText(app,
                    message, Toast.LENGTH_LONG).show());
            }
        }, "kaimux-download").start();
    }

    private static String fileName(Track track) {
        String artist = track.displayArtist();
        String base = (artist.isEmpty() ? "" : artist + " - ") + track.displayTitle();
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = "track";
        if (base.length() > 80) base = base.substring(0, 80);
        String extension = ".mp3";
        if (MusicProviders.MONOCHROME.equals(track.provider)) extension = ".flac";
        return base + extension;
    }

    private static String mimeType(String name) {
        if (name.endsWith(".flac")) return "audio/flac";
        if (name.endsWith(".m4a")) return "audio/mp4";
        return "audio/mpeg";
    }

    /** MediaStore entry on modern Android, plain file on the older ones. */
    private static Sink open(Context context, String name) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Audio.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Audio.Media.MIME_TYPE, mimeType(name));
            values.put(MediaStore.Audio.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MUSIC + "/Kaimux");
            values.put(MediaStore.Audio.Media.IS_PENDING, 1);
            Uri uri = context.getContentResolver().insert(
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
            if (uri == null) throw new Exception("no media store uri");
            OutputStream stream = context.getContentResolver().openOutputStream(uri);
            if (stream == null) throw new Exception("no stream");
            return new Sink(context, uri, null, stream);
        }
        File dir = new File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Kaimux");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("no dir");
        File target = new File(dir, name);
        return new Sink(context, null, target, new FileOutputStream(target));
    }

    private static final class Sink {
        final Context context;
        final Uri uri;
        final File file;
        final OutputStream stream;

        Sink(Context context, Uri uri, File file, OutputStream stream) {
            this.context = context;
            this.uri = uri;
            this.file = file;
            this.stream = stream;
        }

        void finish() throws Exception {
            stream.close();
            if (uri != null) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Audio.Media.IS_PENDING, 0);
                context.getContentResolver().update(uri, values, null, null);
            }
        }

        void abort() {
            try { stream.close(); } catch (Exception ignored) {}
            try {
                if (uri != null) context.getContentResolver().delete(uri, null, null);
                if (file != null) file.delete();
            } catch (Exception ignored) {}
        }
    }

    private static long copy(InputStream input, OutputStream output) throws Exception {
        long written = 0;
        try (InputStream in = input) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                output.write(buffer, 0, read);
                written += read;
            }
        }
        if (written == 0) throw new Exception("empty download");
        return written;
    }

    /**
     * Streams the track to disk, following redirects by hand because
     * HttpURLConnection does not follow a 308.
     */
    private static void fetch(String uri, OutputStream output) throws Exception {
        String current = uri;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(current).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", "Kaimux");
            try {
                int code = connection.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new Exception("redirect without location");
                    current = new URL(new URL(current), location).toString();
                    continue;
                }
                if (code < 200 || code >= 300) throw new Exception("http " + code);
                long expected = connection.getContentLengthLong();
                long written = copy(connection.getInputStream(), output);
                // Early EOF: a partial file must fail (and be aborted by the
                // caller), never be finished and remembered as downloaded.
                if (expected > 0 && written != expected) {
                    throw new Exception("partial download " + written + "/" + expected);
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new Exception("too many redirects");
    }

    // ------------------------------------------------------------ downloads list

    private static final String KEY = "downloaded_tracks";

    private static void remember(Context context, Track track, String name) {
        JSONArray array = read(context);
        JSONArray next = new JSONArray();
        String key = MusicFavorites.key(track);
        JSONObject item = new JSONObject();
        try {
            item.put("key", key);
            item.put("id", track.id);
            item.put("title", track.title);
            item.put("artist", track.artist);
            item.put("album", track.album);
            item.put("uri", track.uri == null ? "" : track.uri.split("\\?")[0]);
            item.put("durationMs", track.durationMs);
            item.put("artUrl", track.artUrl);
            item.put("provider", track.provider);
            item.put("file", name);
        } catch (Exception ignored) {
        }
        next.put(item);
        for (int i = 0; i < array.length(); i++) {
            JSONObject old = array.optJSONObject(i);
            if (old == null || key.equals(old.optString("key"))) continue;
            next.put(old);
        }
        MusicProviders.prefs(context).edit().putString(KEY, next.toString()).apply();
    }

    /** Entries pruned by the last downloaded() call (file deleted outside). */
    public static int lastPrunedCount = 0;

    /**
     * Saved tracks whose file still exists, newest first. Entries whose
     * file was deleted from the Music folder are pruned from prefs so the
     * list and its empty state never claim downloads that are gone.
     */
    public static List<Track> downloaded(Context context) {
        List<Track> out = new ArrayList<>();
        JSONArray array = read(context);
        JSONArray kept = new JSONArray();
        int pruned = 0;
        File dir = new File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Kaimux");
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            File file = new File(dir, item.optString("file"));
            if (!file.isFile() || file.length() == 0) {
                pruned++;
                continue;
            }
            kept.put(item);
            Track track = MusicFavorites.fromRecord(item);
            track.path = file.getAbsolutePath();
            track.uri = Uri.fromFile(file).toString();
            out.add(track);
        }
        // Sticky: downloaded() may run before the empty state is shown;
        // a later clean call must not erase the stale-file explanation.
        if (pruned > 0) lastPrunedCount = pruned;
        else if (!out.isEmpty()) lastPrunedCount = 0;
        if (pruned > 0) {
            MusicProviders.prefs(context).edit()
                .putString(KEY, kept.toString()).apply();
        }
        return out;
    }

    private static JSONArray read(Context context) {
        try {
            return new JSONArray(MusicProviders.prefs(context).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }
}

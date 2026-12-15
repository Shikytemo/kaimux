package com.termux.app.home;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;

import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Builds the local music queue from MediaStore, with a direct folder fallback. */
public final class MusicLibrary {

    private static final String[] AUDIO_EXTENSIONS = {
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wave", "amr", "3gp", "mid", "midi"
    };

    private MusicLibrary() {}

    public static boolean hasAudioPermission(Context context) {
        if (Build.VERSION.SDK_INT < 23) return true;
        if (Build.VERSION.SDK_INT >= 33) {
            if (context.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO)
                == PackageManager.PERMISSION_GRANTED) return true;
        }
        if (context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
            == PackageManager.PERMISSION_GRANTED) return true;
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true;
        return false;
    }

    public static List<Track> load(Context context) {
        List<Track> tracks = queryMediaStore(context);
        if (tracks.isEmpty()) tracks = scanFolders(context);
        return tracks;
    }

    private static List<Track> queryMediaStore(Context context) {
        List<Track> tracks = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String[] projection = {
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DISPLAY_NAME
        };
        String selection = MediaStore.Audio.Media.IS_MUSIC + " != 0";
        String sort = MediaStore.Audio.Media.DATE_ADDED + " DESC";

        try (Cursor cursor = context.getContentResolver().query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, null, sort)) {
            if (cursor == null) return tracks;
            int idIndex = cursor.getColumnIndex(MediaStore.Audio.Media._ID);
            int titleIndex = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int artistIndex = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int albumIndex = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM);
            int albumIdIndex = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
            int durationIndex = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int dataIndex = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
            int nameIndex = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME);

            while (cursor.moveToNext()) {
                Track track = new Track();
                track.id = cursor.getLong(idIndex);
                track.title = value(cursor, titleIndex);
                track.artist = value(cursor, artistIndex);
                track.album = value(cursor, albumIndex);
                track.albumId = albumIdIndex >= 0 ? cursor.getLong(albumIdIndex) : -1;
                track.durationMs = durationIndex >= 0 ? cursor.getLong(durationIndex) : 0;
                track.path = value(cursor, dataIndex);
                if (TextUtils.isEmpty(track.title)) {
                    String name = value(cursor, nameIndex);
                    track.title = stripExtension(name);
                }
                track.uri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, track.id).toString();
                if (seen.add(track.stableKey())) tracks.add(track);
            }
        } catch (Exception ignored) {}
        return tracks;
    }

    private static List<Track> scanFolders(Context context) {
        List<Track> tracks = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        List<File> roots = new ArrayList<>();
        File termuxMusic = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "Music");
        if (termuxMusic.isDirectory()) roots.add(termuxMusic);
        try {
            File external = Environment.getExternalStorageDirectory();
            File music = new File(external, "Music");
            File download = new File(external, "Download");
            if (music.isDirectory()) roots.add(music);
            if (download.isDirectory()) roots.add(download);
        } catch (Exception ignored) {}

        for (File root : roots) scan(root, tracks, seen, 0);
        Collections.sort(tracks, (left, right) -> Long.compare(right.id, left.id));
        return tracks;
    }

    private static void scan(File dir, List<Track> tracks, Set<String> seen, int depth) {
        if (depth > 6 || tracks.size() >= 1000 || dir == null) return;
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (children == null) return;
        for (File child : children) {
            if (child.isHidden()) continue;
            if (child.isDirectory()) {
                scan(child, tracks, seen, depth + 1);
            } else if (isAudio(child.getName())) {
                Track track = fromFile(child);
                if (track != null && seen.add(track.stableKey())) tracks.add(track);
            }
            if (tracks.size() >= 1000) return;
        }
    }

    private static Track fromFile(File file) {
        Track track = new Track();
        track.title = stripExtension(file.getName());
        track.uri = Uri.fromFile(file).toString();
        track.path = file.getAbsolutePath();
        track.albumId = -1;
        track.id = file.lastModified();

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (!TextUtils.isEmpty(title)) track.title = title;
            if (!TextUtils.isEmpty(artist)) track.artist = artist;
            if (!TextUtils.isEmpty(album)) track.album = album;
            if (!TextUtils.isEmpty(duration)) {
                try { track.durationMs = Long.parseLong(duration); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            try { retriever.release(); } catch (Exception ignored) {}
        }
        return track;
    }

    private static boolean isAudio(String name) {
        String lower = name.toLowerCase(Locale.US);
        for (String extension : AUDIO_EXTENSIONS) {
            if (lower.endsWith("." + extension)) return true;
        }
        return false;
    }

    private static String value(Cursor cursor, int index) {
        if (index < 0 || cursor.isNull(index)) return "";
        String value = cursor.getString(index);
        return value == null ? "" : value;
    }

    private static String stripExtension(String name) {
        if (TextUtils.isEmpty(name)) return "";
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    public static String formatDuration(long ms) {
        if (ms <= 0) return "--:--";
        long totalSeconds = ms / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0)
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }
}

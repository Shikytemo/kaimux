package com.termux.app.home;

import android.text.TextUtils;

import com.termux.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Minimal LRC reader for sidecar lyric files. */
public final class LyricsParser {

    public static final class Line {
        public final long timeMs;
        public final String text;

        Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    private static final Pattern TIMESTAMP =
        Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[\\.:](\\d{1,3}))?\\]");

    private LyricsParser() {}

    public static File findLyricsFile(Track track) {
        if (track == null) return null;
        if (!TextUtils.isEmpty(track.path)) {
            String path = track.path;
            int dot = path.lastIndexOf('.');
            File sidecar = new File(dot > 0 ? path.substring(0, dot) + ".lrc" : path + ".lrc");
            if (sidecar.isFile()) return sidecar;
            File appended = new File(path + ".lrc");
            if (appended.isFile()) return appended;
        }
        String title = track.displayTitle();
        if (!TextUtils.isEmpty(title)) {
            File musicDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "Music");
            File candidate = new File(musicDir, title + ".lrc");
            if (candidate.isFile()) return candidate;
        }
        return null;
    }

    public static List<Line> load(Track track) {
        File file = findLyricsFile(track);
        if (file == null) return Collections.emptyList();

        List<Line> synced = new ArrayList<>();
        List<Line> plain = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
            new FileInputStream(file), StandardCharsets.UTF_8))) {
            String raw;
            while ((raw = reader.readLine()) != null) {
                String line = raw.replace("\uFEFF", "").trim();
                if (line.isEmpty()) continue;
                Matcher matcher = TIMESTAMP.matcher(line);
                List<Long> times = new ArrayList<>();
                int lastEnd = 0;
                while (matcher.find()) {
                    times.add(toMillis(matcher));
                    lastEnd = matcher.end();
                }
                if (!times.isEmpty()) {
                    String text = line.substring(lastEnd).trim();
                    for (long time : times) synced.add(new Line(time, text));
                } else if (!line.startsWith("[") && !line.startsWith("#")) {
                    plain.add(new Line(-1, line));
                }
            }
        } catch (Exception e) {
            return Collections.emptyList();
        }

        if (!synced.isEmpty()) {
            Collections.sort(synced, (left, right) -> Long.compare(left.timeMs, right.timeMs));
            return synced;
        }
        return plain;
    }

    private static long toMillis(Matcher matcher) {
        long minutes = parse(matcher.group(1));
        long seconds = parse(matcher.group(2));
        String fraction = matcher.group(3);
        long millis = 0;
        if (fraction != null) {
            if (fraction.length() == 1) millis = parse(fraction) * 100;
            else if (fraction.length() == 2) millis = parse(fraction) * 10;
            else millis = parse(fraction);
        }
        return minutes * 60000 + seconds * 1000 + millis;
    }

    private static long parse(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            return 0;
        }
    }
}

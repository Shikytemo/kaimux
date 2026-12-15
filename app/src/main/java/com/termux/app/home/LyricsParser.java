package com.termux.app.home;

import android.text.TextUtils;

import com.termux.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** LRC reader: synced timestamps, plain text, [offset:] and ti/ar/al metadata. */
public final class LyricsParser {

    public static final class Line {
        public final long timeMs;
        public final String text;

        Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    public static final class Parsed {
        public final List<Line> lines;
        public final boolean synced;
        public final Map<String, String> tags;
        public final long offsetMs;

        Parsed(List<Line> lines, boolean synced, Map<String, String> tags, long offsetMs) {
            this.lines = lines;
            this.synced = synced;
            this.tags = tags;
            this.offsetMs = offsetMs;
        }
    }

    private static final Pattern TIMESTAMP =
        Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[\\.:](\\d{1,3}))?\\]");
    private static final Pattern WORD_TAG =
        Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[\\.:]\\d{1,3})?>");
    private static final Pattern META_LINE =
        Pattern.compile("^\\[\\s*([A-Za-z]+)\\s*:\\s*(.*?)\\s*]$");

    private LyricsParser() {}

    public static File findLyricsFile(Track track) {
        if (track == null) return null;
        if (!TextUtils.isEmpty(track.path)) {
            String path = track.path;
            int slash = path.lastIndexOf('/');
            int dot = path.lastIndexOf('.');
            String base = (dot > slash && dot > 0) ? path.substring(0, dot) : path;
            String[] candidates = {base + ".lrc", base + ".LRC", path + ".lrc", path + ".LRC"};
            for (String candidate : candidates) {
                File file = new File(candidate);
                if (file.isFile()) return file;
            }
        }
        // title fallback only for device files; streaming titles collide across artists
        if ("local".equals(track.provider) && track.title != null) {
            String title = track.title.trim();
            if (!title.isEmpty() && !"Untitled".equalsIgnoreCase(title)) {
                String safe = title.replaceAll("[\\\\/:*?\"<>|]", "_");
                File musicDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "Music");
                File lower = new File(musicDir, safe + ".lrc");
                if (lower.isFile()) return lower;
                File upper = new File(musicDir, safe + ".LRC");
                if (upper.isFile()) return upper;
            }
        }
        return null;
    }

    /** Parse any LRC or plain-lyrics text (file content or network payload). */
    public static Parsed parse(String content) {
        Map<String, String> tags = new HashMap<>();
        List<Line> synced = new ArrayList<>();
        List<Line> plain = new ArrayList<>();
        long offset = 0;
        if (content == null) return new Parsed(plain, false, tags, 0);
        if (content.startsWith("\uFEFF")) content = content.substring(1);
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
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
                    String text = WORD_TAG.matcher(line.substring(lastEnd).trim()).replaceAll("").trim();
                    for (long time : times) synced.add(new Line(time, text));
                    continue;
                }
                Matcher meta = META_LINE.matcher(line);
                if (meta.matches()) {
                    String key = meta.group(1).toLowerCase();
                    String value = meta.group(2);
                    if ("offset".equals(key)) {
                        try {
                            offset = Math.max(-60000L, Math.min(60000L, Long.parseLong(value.trim())));
                        } catch (Exception ignored) {}
                    } else {
                        tags.put(key, value);
                    }
                } else if (!line.startsWith("[") && !line.startsWith("#")) {
                    plain.add(new Line(-1, line));
                }
            }
        } catch (Exception e) {
            return new Parsed(plain, false, tags, offset);
        }
        if (!synced.isEmpty()) {
            List<Line> adjusted = new ArrayList<>(synced.size());
            for (Line line : synced) {
                adjusted.add(new Line(Math.max(0, line.timeMs - offset), line.text));
            }
            Collections.sort(adjusted, (left, right) -> Long.compare(left.timeMs, right.timeMs));
            return new Parsed(adjusted, true, tags, offset);
        }
        return new Parsed(plain, false, tags, offset);
    }

    public static Parsed load(File file) throws IOException {
        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
            new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (!first) content.append('\n');
                first = false;
                content.append(line);
            }
        }
        return parse(content.toString());
    }

    /** Legacy sidecar-only entry point kept for existing callers. */
    public static List<Line> load(Track track) {
        File file = findLyricsFile(track);
        if (file == null) return Collections.emptyList();
        try {
            return load(file).lines;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static long toMillis(Matcher matcher) {
        long minutes = parseLongValue(matcher.group(1));
        long seconds = parseLongValue(matcher.group(2));
        String fraction = matcher.group(3);
        long millis = 0;
        if (fraction != null) {
            if (fraction.length() == 1) millis = parseLongValue(fraction) * 100;
            else if (fraction.length() == 2) millis = parseLongValue(fraction) * 10;
            else millis = parseLongValue(fraction);
        }
        return minutes * 60000 + seconds * 1000 + millis;
    }

    private static long parseLongValue(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            return 0;
        }
    }
}

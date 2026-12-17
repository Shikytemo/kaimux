package com.termux.app.home;

import java.io.Serializable;

/** One playable audio item. Serializable so the service can receive a whole queue. */
public class Track implements Serializable {

    private static final long serialVersionUID = 1L;

    public long id;
    public String title = "";
    public String artist = "";
    public String album = "";
    public String uri = "";
    public String path = "";
    public long albumId = -1;
    public long durationMs;
    public String provider = "local";
    public String artUrl = "";
    /** Why this track was recommended; empty when there is no honest reason. */
    public String reason = "";

    public Track() {}

    public String displayTitle() {
        String value = clean(title, 80);
        return value.isEmpty() ? "Untitled" : value;
    }

    /** Provider/restored metadata can carry newlines, control chars, or
     *  overlong text that breaks cards and the home tile: one clean line. */
    static String clean(String raw, int cap) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < raw.length() && out.length() < cap; i++) {
            char c = raw.charAt(i);
            int type = Character.getType(c);
            if (type == Character.CONTROL || type == Character.FORMAT) {
                space = out.length() > 0;
                continue;
            }
            if (Character.isWhitespace(c)) { space = out.length() > 0; continue; }
            if (space) { out.append(' '); space = false; }
            out.append(c);
        }
        return out.toString().trim();
    }

    public String displayArtist() {
        if (artist == null) return "";
        String value = clean(artist, 60);
        if (value.isEmpty() || "null".equalsIgnoreCase(value)
                || "<unknown>".equalsIgnoreCase(value) || "unknown".equalsIgnoreCase(value))
            return "";
        return value;
    }

    public String displayAlbum() {
        if (album == null) return "";
        String value = clean(album, 60);
        if (value.isEmpty() || "null".equalsIgnoreCase(value)
                || "<unknown>".equalsIgnoreCase(value)) return "";
        return value;
    }

    public String stableKey() {
        if (uri != null && !uri.isEmpty()) {
            int query = uri.indexOf('?');
            return query >= 0 ? uri.substring(0, query) : uri;
        }
        return "path:" + path;
    }
}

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

    public org.json.JSONObject toJson() {
        org.json.JSONObject obj = new org.json.JSONObject();
        try {
            obj.put("id", id);
            obj.put("title", title == null ? "" : title);
            obj.put("artist", artist == null ? "" : artist);
            obj.put("album", album == null ? "" : album);
            obj.put("uri", uri == null ? "" : uri);
            obj.put("path", path == null ? "" : path);
            obj.put("albumId", albumId);
            obj.put("durationMs", durationMs);
            obj.put("provider", provider == null ? "local" : provider);
            obj.put("artUrl", artUrl == null ? "" : artUrl);
            obj.put("reason", reason == null ? "" : reason);
        } catch (Exception ignored) {
        }
        return obj;
    }

    public static Track fromJson(org.json.JSONObject obj) {
        if (obj == null) return null;
        Track t = new Track();
        t.id = obj.optLong("id", 0);
        t.title = obj.optString("title", "");
        t.artist = obj.optString("artist", "");
        t.album = obj.optString("album", "");
        t.uri = obj.optString("uri", "");
        t.path = obj.optString("path", "");
        t.albumId = obj.optLong("albumId", -1);
        t.durationMs = obj.optLong("durationMs", 0);
        t.provider = obj.optString("provider", "local");
        t.artUrl = obj.optString("artUrl", "");
        t.reason = obj.optString("reason", "");
        return t;
    }
}

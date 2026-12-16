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
        return title == null || title.trim().isEmpty() ? "Untitled" : title;
    }

    public String displayArtist() {
        if (artist == null) return "";
        String value = artist.trim();
        if (value.isEmpty() || "null".equalsIgnoreCase(value)
                || "<unknown>".equalsIgnoreCase(value) || "unknown".equalsIgnoreCase(value))
            return "";
        return value;
    }

    public String displayAlbum() {
        if (album == null) return "";
        String value = album.trim();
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

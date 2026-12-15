package com.termux.app.home;

import android.content.Context;

import java.util.List;

/**
 * A music source. Kaimux keeps the local library as the default provider and
 * ships network providers that resolve a stream URL directly: Navidrome/Subsonic,
 * JioSaavn, Audius, Monochrome, Openverse, and Radio Browser.
 */
public abstract class MusicProvider {

    public interface Result {
        /** Either tracks or error is non-null. Called on a background thread. */
        void onResult(List<Track> tracks, String error);
    }

    public abstract String id();

    public abstract String label(Context context);

    public abstract String summary(Context context);

    public abstract boolean isConfigured(Context context);

    /** Providers that can return something without a query (charts, recents). */
    public boolean supportsBrowse() {
        return false;
    }

    public abstract void search(Context context, String query, Result callback);

    public void browse(Context context, Result callback) {
        search(context, "", callback);
    }
}

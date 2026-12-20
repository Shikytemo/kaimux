package com.termux.app.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression tests for session caching: after the app is closed or its process
 * is killed, the queue, track index, minute and player modes must come back so
 * play continues from where it stopped.
 */
@RunWith(RobolectricTestRunner.class)
public class MusicPlaybackStateTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        MusicPlaybackState.clear(context);
    }

    private static Track track(long id, String title, String artist) {
        Track t = new Track();
        t.id = id;
        t.title = title;
        t.artist = artist;
        t.provider = MusicProviders.SOUNDCLOUD;
        t.uri = "https://api-v2.soundcloud.com/media/soundcloud:tracks:" + id + "/stream";
        t.durationMs = 200000L;
        return t;
    }

    private static List<Track> queue(int size) {
        List<Track> out = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            out.add(track(i + 1, "Lagu " + i, "Artis " + i));
        }
        return out;
    }

    @Test
    public void roundTripKeepsQueueIndexPositionAndModes() {
        List<Track> tracks = queue(5);
        MusicPlaybackState.save(context, tracks, 2, 83000L, "jj",
            MusicPlayerService.REPEAT_ALL, true, 1.25f);

        MusicPlaybackState.State state = MusicPlaybackState.load(context);
        assertNotNull(state);
        assertTrue(state.isUsable());
        assertEquals(5, state.tracks.size());
        assertEquals(2, state.index);
        assertEquals(83000L, state.positionMs);
        assertEquals("jj", state.theme);
        assertEquals(MusicPlayerService.REPEAT_ALL, state.repeat);
        assertTrue(state.shuffle);
        assertEquals(1.25f, state.speed, 0.001f);
        // track metadata survives for the restored mini player / queue
        assertEquals("Lagu 2", state.tracks.get(2).displayTitle());
        assertEquals("Artis 2", state.tracks.get(2).displayArtist());
        assertEquals(tracks.get(2).stableKey(), state.tracks.get(2).stableKey());
    }

    @Test
    public void emptyQueueClearsSavedSession() {
        MusicPlaybackState.save(context, queue(3), 1, 1000L, "", 0, false, 1f);
        assertTrue(MusicPlaybackState.hasSaved(context));

        MusicPlaybackState.save(context, new ArrayList<>(), 0, 0L, "", 0, false, 1f);
        assertFalse(MusicPlaybackState.hasSaved(context));
        assertNull(MusicPlaybackState.load(context));
    }

    @Test
    public void invalidIndexClearsSavedSession() {
        MusicPlaybackState.save(context, queue(2), 9, 1000L, "", 0, false, 1f);
        assertNull(MusicPlaybackState.load(context));
    }

    @Test
    public void clearDropsSavedSession() {
        MusicPlaybackState.save(context, queue(2), 0, 1000L, "", 0, false, 1f);
        MusicPlaybackState.clear(context);
        assertFalse(MusicPlaybackState.hasSaved(context));
    }

    @Test
    public void hugeQueueIsTrimmedKeepingCurrentTrackIndex() {
        List<Track> tracks = queue(MusicPlaybackState.MAX_TRACKS + 40);
        int index = tracks.size() - 1;
        MusicPlaybackState.save(context, tracks, index, 5000L, "", 0, false, 1f);

        MusicPlaybackState.State state = MusicPlaybackState.load(context);
        assertNotNull(state);
        assertEquals(MusicPlaybackState.MAX_TRACKS, state.tracks.size());
        assertEquals(MusicPlaybackState.MAX_TRACKS - 1, state.index);
        assertEquals(tracks.get(index).stableKey(), state.tracks.get(state.index).stableKey());
        // a middle track keeps its own index valid after trimming
        int middle = 150;
        MusicPlaybackState.save(context, tracks, middle, 5000L, "", 0, false, 1f);
        MusicPlaybackState.State mid = MusicPlaybackState.load(context);
        assertNotNull(mid);
        assertEquals(tracks.get(middle).stableKey(), mid.tracks.get(mid.index).stableKey());
    }

    @Test
    public void negativePositionAndBadSpeedAreNormalised() {
        MusicPlaybackState.save(context, queue(2), 0, -50L, null, 0, false, 0f);
        MusicPlaybackState.State state = MusicPlaybackState.load(context);
        assertNotNull(state);
        assertEquals(0L, state.positionMs);
        assertEquals("", state.theme);
        assertEquals(1.0f, state.speed, 0.001f);
    }
}

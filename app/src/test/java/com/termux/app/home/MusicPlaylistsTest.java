package com.termux.app.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.List;

/**
 * Regression tests for custom playlists: create, add/remove tracks with
 * de-duplication, rename, delete and persistence across reads.
 */
@RunWith(RobolectricTestRunner.class)
public class MusicPlaylistsTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("kaimux_music_playlists", Context.MODE_PRIVATE)
            .edit().clear().commit();
    }

    private static Track track(long id, String title, String artist) {
        Track t = new Track();
        t.id = id;
        t.title = title;
        t.artist = artist;
        t.provider = MusicProviders.SOUNDCLOUD;
        t.uri = "https://api-v2.soundcloud.com/media/soundcloud:tracks:" + id + "/stream";
        t.durationMs = 180000L;
        return t;
    }

    @Test
    public void createUsesDefaultNameAndPersistsEmptyPlaylist() {
        MusicPlaylists.Playlist pl = MusicPlaylists.create(context, "   ");
        assertEquals("Playlist Baru", pl.name);
        List<MusicPlaylists.Playlist> all = MusicPlaylists.all(context);
        assertEquals(1, all.size());
        assertEquals(pl.id, all.get(0).id);
        assertTrue(all.get(0).tracks.isEmpty());
    }

    @Test
    public void newestPlaylistComesFirst() {
        MusicPlaylists.create(context, "Satu");
        MusicPlaylists.create(context, "Dua");
        List<MusicPlaylists.Playlist> all = MusicPlaylists.all(context);
        assertEquals(2, all.size());
        assertEquals("Dua", all.get(0).name);
        assertEquals("Satu", all.get(1).name);
    }

    @Test
    public void addTrackDeduplicatesAndContainsReportsIt() {
        MusicPlaylists.Playlist pl = MusicPlaylists.create(context, "Campuran");
        Track t = track(1, "Lagu A", "Artis A");
        assertTrue(MusicPlaylists.addTrack(context, pl.id, t));
        assertFalse(MusicPlaylists.addTrack(context, pl.id, t));
        assertTrue(MusicPlaylists.contains(context, pl.id, t));
        MusicPlaylists.Playlist reloaded = MusicPlaylists.all(context).get(0);
        assertEquals(1, reloaded.tracks.size());
        assertEquals("Lagu A", reloaded.tracks.get(0).title);
    }

    @Test
    public void addTrackToMissingPlaylistFails() {
        assertFalse(MusicPlaylists.addTrack(context, "pl-missing", track(1, "Lagu", "Artis")));
    }

    @Test
    public void removeTrackDeletesOnlyThatTrack() {
        MusicPlaylists.Playlist pl = MusicPlaylists.create(context, "Dua Lagu");
        Track a = track(1, "Lagu A", "Artis A");
        Track b = track(2, "Lagu B", "Artis B");
        MusicPlaylists.addTrack(context, pl.id, a);
        MusicPlaylists.addTrack(context, pl.id, b);
        MusicPlaylists.removeTrack(context, pl.id, a.stableKey());
        MusicPlaylists.Playlist reloaded = MusicPlaylists.all(context).get(0);
        assertEquals(1, reloaded.tracks.size());
        assertEquals("Lagu B", reloaded.tracks.get(0).title);
        assertFalse(MusicPlaylists.contains(context, pl.id, a));
        assertTrue(MusicPlaylists.contains(context, pl.id, b));
    }

    @Test
    public void renameKeepsTracksAndRejectsBlankName() {
        MusicPlaylists.Playlist pl = MusicPlaylists.create(context, "Lama");
        MusicPlaylists.addTrack(context, pl.id, track(1, "Lagu A", "Artis A"));
        assertTrue(MusicPlaylists.rename(context, pl.id, "  Baru  "));
        MusicPlaylists.Playlist reloaded = MusicPlaylists.all(context).get(0);
        assertEquals("Baru", reloaded.name);
        assertEquals(1, reloaded.tracks.size());
        assertFalse(MusicPlaylists.rename(context, pl.id, "   "));
        assertEquals("Baru", MusicPlaylists.all(context).get(0).name);
        assertFalse(MusicPlaylists.rename(context, "pl-missing", "Apa"));
    }

    @Test
    public void deleteRemovesPlaylistAndKeepsOthers() {
        MusicPlaylists.Playlist a = MusicPlaylists.create(context, "A");
        MusicPlaylists.Playlist b = MusicPlaylists.create(context, "B");
        MusicPlaylists.delete(context, a.id);
        List<MusicPlaylists.Playlist> all = MusicPlaylists.all(context);
        assertEquals(1, all.size());
        assertEquals(b.id, all.get(0).id);
        assertTrue(all.get(0).tracks.isEmpty());
    }

    @Test
    public void tracksSurvivePrefsRoundTripInOrder() {
        MusicPlaylists.Playlist pl = MusicPlaylists.create(context, "Urut");
        MusicPlaylists.addTrack(context, pl.id, track(1, "Satu", "Artis 1"));
        MusicPlaylists.addTrack(context, pl.id, track(2, "Dua", "Artis 2"));
        MusicPlaylists.addTrack(context, pl.id, track(3, "Tiga", "Artis 3"));
        MusicPlaylists.Playlist reloaded = MusicPlaylists.all(context).get(0);
        assertNotNull(reloaded);
        assertEquals(3, reloaded.tracks.size());
        assertEquals("Satu", reloaded.tracks.get(0).title);
        assertEquals("Dua", reloaded.tracks.get(1).title);
        assertEquals("Tiga", reloaded.tracks.get(2).title);
        assertEquals("Artis 1", reloaded.tracks.get(0).artist);
        assertEquals(MusicProviders.SOUNDCLOUD, reloaded.tracks.get(0).provider);
    }

    @Test
    public void idsStayUniqueWhenCreatedInTheSameMillisecond() {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < 20; i++) {
            ids.add(MusicPlaylists.create(context, "Cepat " + i).id);
        }
        assertEquals(20, ids.size());
        assertEquals(20, MusicPlaylists.all(context).size());
    }

    @Test
    public void corruptedJsonFallsBackToEmptyList() {
        context.getSharedPreferences("kaimux_music_playlists", Context.MODE_PRIVATE)
            .edit().putString("playlists_json", "not json").commit();
        assertTrue(MusicPlaylists.all(context).isEmpty());
    }
}

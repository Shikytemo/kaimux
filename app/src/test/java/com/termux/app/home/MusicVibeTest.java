package com.termux.app.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Regression tests for "play a DJ remix, next song is random English pop":
 * queues keep the seed first and same-vibe tracks right after it, and radio
 * never dilutes a real remix/drill lane with unrelated originals.
 */
public class MusicVibeTest {

    private static Track track(long id, String title, String artist, String genre) {
        Track t = new Track();
        t.id = id;
        t.title = title;
        t.artist = artist;
        t.album = genre;
        t.provider = MusicProviders.SOUNDCLOUD;
        t.uri = "https://api-v2.soundcloud.com/media/soundcloud:tracks:" + id + "/stream";
        return t;
    }

    private static final Track DRILL_SEED = track(1,
        "Ariana Grande - 7 Rings [Cris Taylor DRILL remix]", "CRIS TAYLOR", "Pop");
    private static final Track DRILL_2 = track(2,
        "Drake - One Dance (drill remix)", "DJ Indo", "Hip-hop & Rap");
    private static final Track SLOWED = track(3,
        "The Weeknd - Blinding Lights (slowed + reverb)", "night drive", "Pop");
    private static final Track REMIX_2 = track(4,
        "Sial - Mahalini (DJ remix)", "DJ Remix Indo", "Dangdut");
    private static final Track REMIX_3 = track(5,
        "Kesempurnaan Cinta (remix)", "DJ Koplo", "Dangdut");
    private static final Track POP_1 = track(6,
        "Taylor Swift - Love Story", "Taylor Swift", "Pop");
    private static final Track POP_2 = track(7,
        "Anne Wilson - My Jesus", "Anne Wilson", "Christian");
    private static final Track POP_3 = track(8,
        "Ed Sheeran - Perfect", "Ed Sheeran", "Pop");

    @Test
    public void detectsDrillRemixAndSlowedTags() {
        Set<String> tags = MusicVibe.tags(DRILL_SEED);
        assertTrue(tags.contains("drill"));
        assertTrue(tags.contains("remix"));
        assertTrue(MusicVibe.isEditLike(DRILL_SEED));
        assertTrue(MusicVibe.tags(SLOWED).contains("slowed"));
        assertTrue(MusicVibe.tags(REMIX_2).contains("dj"));
        assertFalse(MusicVibe.isEditLike(POP_1));
    }

    @Test
    public void vibeQueriesStayInDrillLane() {
        List<String> queries = MusicVibe.vibeQueries(DRILL_SEED);
        assertFalse(queries.isEmpty());
        assertEquals("drill remix", queries.get(0));
        assertTrue(queries.size() <= 2);
    }

    @Test
    public void orderQueuePutsSeedThenSameVibeThenUnrelated() {
        List<Track> queue = Arrays.asList(POP_1, POP_2, DRILL_SEED, SLOWED, POP_3, DRILL_2);
        List<Track> ordered = MusicVibe.orderQueue(queue, 2);
        assertEquals(DRILL_SEED.stableKey(), ordered.get(0).stableKey());
        assertTrue(MusicVibe.isEditLike(ordered.get(1)));
        assertTrue(MusicVibe.isEditLike(ordered.get(2)));
        assertFalse(MusicVibe.isEditLike(ordered.get(ordered.size() - 1)));
        // every track preserved exactly once
        assertEquals(queue.size(), ordered.size());
        Set<String> keys = new HashSet<>();
        for (Track t : ordered) assertTrue(keys.add(t.stableKey()));
        // untouched originals keep their list order relative to each other
        List<String> pops = new ArrayList<>();
        for (Track t : ordered) if (!MusicVibe.isEditLike(t)) pops.add(t.title);
        assertEquals(Arrays.asList(POP_1.title, POP_2.title, POP_3.title), pops);
    }

    @Test
    public void radioKeepsRemixLaneAndDropsRandomPop() {
        List<Track> candidates = Arrays.asList(
            POP_1, DRILL_2, POP_2, SLOWED, POP_3, REMIX_2, REMIX_3, DRILL_SEED);
        Set<String> related = new HashSet<>(Collections.singletonList("https://api-v2.soundcloud.com/media/soundcloud:tracks:2/stream"));
        List<Track> radio = MusicVibe.rankRadio(DRILL_SEED, candidates,
            new HashSet<String>(), related, null, 25);
        assertEquals(4, radio.size());
        for (Track t : radio) {
            assertTrue("unrelated pop leaked: " + t.title, MusicVibe.isEditLike(t));
            assertFalse(t.stableKey().equals(DRILL_SEED.stableKey()));
        }
        // related graph candidate from the same edit lane ranks first
        assertEquals(DRILL_2.stableKey(), radio.get(0).stableKey());
    }

    @Test
    public void radioBorrowsFallbackOnlyWhenLaneIsBare() {
        List<Track> candidates = Arrays.asList(POP_1, POP_2, POP_3, REMIX_2);
        List<Track> radio = MusicVibe.rankRadio(DRILL_SEED, candidates,
            new HashSet<String>(), new HashSet<String>(), null, 25);
        // 1 themed + 3 fallbacks to reach the minimum of 4
        assertEquals(4, radio.size());
        assertEquals(REMIX_2.stableKey(), radio.get(0).stableKey());
    }

    @Test
    public void radioExcludesSeedAndAlreadyQueued() {
        List<Track> candidates = Arrays.asList(DRILL_SEED, DRILL_2, SLOWED, REMIX_2, REMIX_3);
        Set<String> exclude = new HashSet<>(Collections.singletonList(SLOWED.stableKey()));
        List<Track> radio = MusicVibe.rankRadio(DRILL_SEED, candidates,
            exclude, new HashSet<String>(), null, 25);
        assertEquals(3, radio.size());
        for (Track t : radio) {
            assertFalse(t.stableKey().equals(DRILL_SEED.stableKey()));
            assertFalse(t.stableKey().equals(SLOWED.stableKey()));
        }
    }

    @Test
    public void radioUsesUserAffinityWithinSameLane() {
        Track a = track(21, "Lagu A (remix)", "DJ Alpha", "Dangdut");
        Track b = track(22, "Lagu B (remix)", "DJ Beta", "Dangdut");
        List<Track> candidates = Arrays.asList(a, b);
        Map<String, Double> affinity = new HashMap<>();
        affinity.put("dj beta", 3.0);
        List<Track> radio = MusicVibe.rankRadio(DRILL_SEED, candidates,
            new HashSet<String>(), new HashSet<String>(), affinity, 25);
        assertEquals(2, radio.size());
        assertEquals(b.stableKey(), radio.get(0).stableKey());
    }

    // ---- queue theme: a search for "jj" keeps playing "jj" picks ----

    private static final Track JJ_SEED = track(31, "Janji Jiwa", "JJ", "");
    private static final Track JJ_1 = track(32, "JJ Lin - River", "JJ Lin", "");
    private static final Track JJ_2 = track(33, "JJ - Selamanya", "JJ", "");
    private static final Track JJ_3 = track(34, "DJ Indo - JJ Remix", "DJ Indo", "");
    private static final Track JJ_4 = track(35, "JJ Cinta", "JJ Official", "");

    @Test
    public void matchesThemeHandlesShortQueries() {
        assertTrue(MusicVibe.matchesTheme("jj", JJ_SEED));
        assertTrue(MusicVibe.matchesTheme("jj", JJ_1));
        assertTrue(MusicVibe.matchesTheme("JJ", JJ_3));
        assertTrue(MusicVibe.matchesTheme("jj", JJ_4));
        assertFalse(MusicVibe.matchesTheme("jj", POP_1));
        assertFalse(MusicVibe.matchesTheme("", JJ_SEED));
        assertFalse(MusicVibe.matchesTheme("jj", null));
        // longer themes match anywhere in title, artist or album
        assertTrue(MusicVibe.matchesTheme("taylor", POP_1));
        assertTrue(MusicVibe.matchesTheme("cris taylor", DRILL_SEED));
        assertFalse(MusicVibe.matchesTheme("taylor", DRILL_2));
    }

    @Test
    public void orderQueueWithThemeKeepsQueryTracksRightAfterSeed() {
        List<Track> queue = Arrays.asList(POP_1, POP_2, JJ_1, JJ_SEED, POP_3, JJ_2, JJ_3);
        List<Track> ordered = MusicVibe.orderQueue(queue, 3, "jj");
        assertEquals(JJ_SEED.stableKey(), ordered.get(0).stableKey());
        // the three remaining "jj" tracks follow the seed, unrelated pop last
        for (int i = 1; i <= 3; i++) {
            assertTrue("off-theme track leaked at " + i + ": " + ordered.get(i).title,
                MusicVibe.matchesTheme("jj", ordered.get(i)));
        }
        assertFalse(MusicVibe.matchesTheme("jj", ordered.get(ordered.size() - 1)));
        assertEquals(queue.size(), ordered.size());
    }

    @Test
    public void orderQueueWithoutThemeKeepsOldBehaviour() {
        List<Track> queue = Arrays.asList(POP_1, POP_2, DRILL_SEED, SLOWED, POP_3, DRILL_2);
        List<Track> withNull = MusicVibe.orderQueue(queue, 2, null);
        List<Track> legacy = MusicVibe.orderQueue(queue, 2);
        assertEquals(legacy.size(), withNull.size());
        for (int i = 0; i < legacy.size(); i++) {
            assertEquals(legacy.get(i).stableKey(), withNull.get(i).stableKey());
        }
    }

    @Test
    public void radioWithThemeStaysOnThemeEvenWithRelatedAndAffinity() {
        // related graph and user affinity both point at unrelated pop: the
        // search theme still wins, and no off-theme pick is mixed in.
        List<Track> candidates = Arrays.asList(
            POP_1, JJ_1, POP_2, JJ_2, POP_3, JJ_3, JJ_4, JJ_SEED);
        Set<String> related = new HashSet<>();
        related.add(POP_1.stableKey());
        related.add(POP_2.stableKey());
        Map<String, Double> affinity = new HashMap<>();
        affinity.put("taylor swift", 5.0);
        affinity.put("ed sheeran", 5.0);
        List<Track> radio = MusicVibe.rankRadio(JJ_SEED, candidates,
            new HashSet<String>(), related, affinity, 25, "jj");
        assertEquals(4, radio.size());
        for (Track t : radio) {
            assertTrue("off-theme pick leaked: " + t.title, MusicVibe.matchesTheme("jj", t));
            assertFalse(t.stableKey().equals(JJ_SEED.stableKey()));
        }
    }

    @Test
    public void radioWithThemeBorrowsFallbackOnlyWhenThemeIsBare() {
        List<Track> candidates = Arrays.asList(POP_1, JJ_1, POP_2, POP_3);
        List<Track> radio = MusicVibe.rankRadio(JJ_SEED, candidates,
            new HashSet<String>(), new HashSet<String>(), null, 25, "jj");
        assertEquals(4, radio.size());
        assertEquals(JJ_1.stableKey(), radio.get(0).stableKey());
    }
}

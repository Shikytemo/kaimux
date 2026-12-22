package com.termux.app.home;

import android.content.Context;

import com.termux.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The one Kaimux catalog: Monochrome (FLAC) and SoundCloud merged into a
 * single search and a single home feed, Spotify-style. Duplicates keep the
 * Monochrome copy. The home feed is personalised from loved songs and play
 * history; with no history it falls back to chart seeds. Radio extends a
 * queue from the seed track's artist and SoundCloud's related graph.
 */
public class UnifiedMusicProvider extends MusicProvider {

    private static final String[] CHART_SEEDS = {"Taylor Swift", "Drake",
        "Billie Eilish", "Ed Sheeran", "The Weeknd", "Bruno Mars"};

    private final MonochromeProvider mMonochrome = new MonochromeProvider();
    private final SoundCloudProvider mSoundCloud = new SoundCloudProvider();

    @Override public String id() { return MusicProviders.KAIMUX; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_kaimux);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_kaimux_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        String needle = MusicProviders.value(query).trim();
        try {
            List<Track> tracks = needle.isEmpty()
                ? homeFeed(context)
                : mergedSearch(context, needle);
            callback.onResult(tracks, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            callback.onResult(null, context.getString(
                R.string.kaimux_music_unified_error));
        }
    }

    /** One search box over both catalogs, ranked, duplicates removed. */
    public List<Track> mergedSearch(Context context, String query) throws Exception {
        List<List<Track>> results = parallel(
            () -> monoSearch(context, query, 40),
            () -> scSearch(context, query, 50));
        List<Track> merged = dedupe(concat(results));
        String needle = query.toLowerCase(Locale.US);
        merged.sort((a, b) -> Double.compare(
            searchScore(b, needle), searchScore(a, needle)));
        return merged;
    }

    private double searchScore(Track track, String needle) {
        String title = track.displayTitle().toLowerCase(Locale.US);
        String artist = track.displayArtist().toLowerCase(Locale.US);
        double score = 0;
        if (title.equals(needle)) score += 100;
        else if (title.startsWith(needle)) score += 60;
        else if (title.contains(needle)) score += 40;
        if (artist.equals(needle)) score += 50;
        else if (artist.contains(needle)) score += 25;
        if (MusicProviders.MONOCHROME.equals(track.provider)) score += 2;
        return score;
    }

    /**
     * Personalised home feed. Seeds are the artists the user actually plays
     * and loves; recently played tracks are held back so the feed feels new,
     * the way Spotify's home does. Cold start uses chart seeds.
     */
    public List<Track> homeFeed(Context context) throws Exception {
        List<Track> loved = MusicFavorites.all(context);
        List<Track> history = MusicHistory.all(context);
        Map<String, Double> affinity = artistAffinity(loved, history);
        List<String> seeds = topArtists(affinity, 4);
        boolean personalised = !seeds.isEmpty();
        if (!personalised) {
            seeds = new ArrayList<>();
            for (int i = 0; i < 4 && i < CHART_SEEDS.length; i++) seeds.add(CHART_SEEDS[i]);
        }

        // Agent AI seeds (user's own key) or local taste lanes come first,
        // adapted to Indo/western/DJ/boxing/breakbeat picks and history.
        // Every lane carries the honest reason its tracks were picked, so
        // the card can say why instead of pretending to be personal.
        List<String> tasteSeeds = AgnesAi.homeSeeds(context, loved, history);
        boolean agentSeeds = !tasteSeeds.isEmpty();
        if (!agentSeeds) tasteSeeds = AgnesAi.localTasteSeeds(context);
        String tasteReason = agentSeeds
            ? context.getString(R.string.kaimux_music_reason_agent)
            : context.getString(R.string.kaimux_music_reason_taste,
                titleCase(android.text.TextUtils.join(", ", AgnesAi.tastes(context))));
        List<String> allSeeds = new ArrayList<>();
        List<String> seedReasons = new ArrayList<>();
        for (String seed : tasteSeeds) {
            allSeeds.add(seed);
            seedReasons.add(tasteReason);
        }
        for (String seed : seeds) {
            if (allSeeds.size() >= 7) break;
            if (!allSeeds.contains(seed)) {
                allSeeds.add(seed);
                seedReasons.add(personalised
                    ? context.getString(R.string.kaimux_music_reason_because_artist,
                        titleCase(seed))
                    : context.getString(R.string.kaimux_music_picks_honest));
            }
        }

        List<Callable<List<Track>>> tasks = new ArrayList<>();
        List<String> laneReasons = new ArrayList<>();
        for (int i = 0; i < allSeeds.size(); i++) {
            final String seed = allSeeds.get(i);
            tasks.add(() -> monoSearch(context, seed, 15));
            laneReasons.add(seedReasons.get(i));
            tasks.add(() -> scSearch(context, seed, 15));
            laneReasons.add(seedReasons.get(i));
        }
        // chart lanes always run so a narrow history cannot starve the feed;
        // the seeds are hard-coded, so the reason stays neutral, never
        // dressed up as trending or personal
        String starterReason = context.getString(R.string.kaimux_music_picks_honest);
        for (int i = 0; i < 3; i++) {
            final String chart = CHART_SEEDS[i];
            if (seeds.contains(chart.toLowerCase(Locale.US))) continue;
            tasks.add(() -> monoSearch(context, chart, 10));
            laneReasons.add(starterReason);
            tasks.add(() -> scSearch(context, chart, 10));
            laneReasons.add(starterReason);
        }
        Track relatedSeed = firstSoundCloud(loved);
        boolean relatedFromLoved = relatedSeed != null;
        if (relatedSeed == null) relatedSeed = firstSoundCloud(history);
        if (relatedSeed != null) {
            final long seedId = relatedSeed.id;
            tasks.add(() -> scRelated(context, seedId, 20));
            laneReasons.add(context.getString(relatedFromLoved
                ? R.string.kaimux_music_reason_related_loved
                : R.string.kaimux_music_reason_related_history));
        }
        if (personalised) {
            // one discovery lane so the feed is not only the same four artists
            String discovery = CHART_SEEDS[(int) (System.currentTimeMillis() / 86400000L)
                % CHART_SEEDS.length];
            String discoveryReason = context.getString(
                R.string.kaimux_music_reason_discovery);
            tasks.add(() -> monoSearch(context, discovery, 8));
            laneReasons.add(discoveryReason);
            tasks.add(() -> scSearch(context, discovery, 8));
            laneReasons.add(discoveryReason);
        }

        List<List<Track>> results = parallel(tasks);
        // stamp reasons in lane order: the first (most personal) lane that
        // surfaced a track owns its reason
        for (int i = 0; i < results.size() && i < laneReasons.size(); i++) {
            if (results.get(i) == null) continue;
            for (Track track : results.get(i)) {
                if (track.reason == null || track.reason.isEmpty())
                    track.reason = laneReasons.get(i);
            }
        }
        // tracks that came from taste/AI seeds outrank familiar-artist filler
        Set<String> tasteKeys = new HashSet<>();
        int tasteTaskCount = Math.min(results.size(), tasteSeeds.size() * 2);
        for (int i = 0; i < tasteTaskCount; i++) {
            if (results.get(i) == null) continue;
            for (Track track : results.get(i)) tasteKeys.add(key(track));
        }
        List<Track> merged = dedupe(concat(results));
        Set<String> recent = recentKeys(history, 10);
        Set<String> lovedKeys = new HashSet<>();
        for (Track track : loved) lovedKeys.add(key(track));

        List<Track> feed = new ArrayList<>();
        for (Track track : merged) {
            if (recent.contains(key(track)) && !lovedKeys.contains(key(track))) continue;
            feed.add(track);
        }
        feed.sort((a, b) -> Double.compare(
            feedScore(b, affinity) + (tasteKeys.contains(key(b)) ? 6.0 : 0.0),
            feedScore(a, affinity) + (tasteKeys.contains(key(a)) ? 6.0 : 0.0)));
        List<Track> mixed = diversify(feed);
        return mixed.size() > 60 ? new ArrayList<>(mixed.subList(0, 60)) : mixed;
    }

    private static String titleCase(String value) {
        StringBuilder out = new StringBuilder();
        for (String word : value.trim().split("\\s+")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) out.append(word.substring(1));
        }
        return out.toString();
    }

    private double feedScore(Track track, Map<String, Double> affinity) {
        double score = affinity.getOrDefault(
            track.displayArtist().toLowerCase(Locale.US), 0.0);
        if (MusicProviders.MONOCHROME.equals(track.provider)) score += 1.5;
        return score;
    }

    /**
     * Autoplay radio: more like the seed track, from SoundCloud's related
     * graph, same-artist tracks, style-matched queries and the user's
     * loved/history artists. Candidates are ranked by MusicVibe so a
     * DJ/drill remix stays in the remix lane instead of drifting into
     * unrelated pop songs; queue keys are excluded so nothing repeats.
     */
    public List<Track> radio(Context context, Track seed, Set<String> excludeKeys)
            throws Exception {
        return radio(context, seed, excludeKeys, null);
    }

    /**
     * Autoplay radio that also honours the queue theme (the search query or
     * artist page the queue was started from). The theme is searched in both
     * catalogs and ranked first, so a queue started from a search for "jj"
     * keeps playing "jj" picks instead of drifting to unrelated songs.
     */
    public List<Track> radio(Context context, Track seed, Set<String> excludeKeys,
            String theme) throws Exception {
        List<Callable<List<Track>>> tasks = new ArrayList<>();
        final String trimmedTheme = theme == null ? "" : theme.trim();
        final List<Track>[] relatedHolder = new List[1];
        if (MusicProviders.SOUNDCLOUD.equals(seed.provider)) {
            tasks.add(() -> {
                List<Track> related = scRelated(context, seed.id, 40);
                relatedHolder[0] = related;
                return related;
            });
        }
        String artist = seed.displayArtist();
        if (!artist.isEmpty()) {
            tasks.add(() -> monoSearch(context, artist, 12));
            tasks.add(() -> scSearch(context, artist, 12));
        }
        String title = seed.displayTitle();
        if (!title.isEmpty()) {
            tasks.add(() -> scSearch(context, title, 15));
        }
        // Style queries inferred from the seed's own tags (drill remix,
        // slowed reverb, dj remix, breakbeat, ...) keep the lane coherent.
        for (String vibeQuery : MusicVibe.vibeQueries(seed)) {
            tasks.add(() -> scSearch(context, vibeQuery, 20));
            tasks.add(() -> monoSearch(context, vibeQuery, 10));
        }
        for (String aiSeed : AgnesAi.radioSeeds(context, seed)) {
            tasks.add(() -> scSearch(context, aiSeed, 10));
            tasks.add(() -> monoSearch(context, aiSeed, 10));
        }
        if (!trimmedTheme.isEmpty()) {
            tasks.add(() -> monoSearch(context, trimmedTheme, 30));
            tasks.add(() -> scSearch(context, trimmedTheme, 30));
        }
        if (tasks.isEmpty()) {
            tasks.add(() -> monoSearch(context, title, 12));
        }
        List<List<Track>> results = parallel(tasks);
        List<Track> merged = dedupe(concat(results));
        Set<String> relatedKeys = new HashSet<>();
        if (relatedHolder[0] != null) {
            for (Track track : relatedHolder[0]) relatedKeys.add(track.stableKey());
        }
        Map<String, Double> affinity = artistAffinity(
            MusicFavorites.all(context), MusicHistory.all(context));
        return MusicVibe.rankRadio(seed, merged, excludeKeys, relatedKeys, affinity, 25,
            trimmedTheme);
    }

    /** Artist weight from loved songs (stronger) and recent history. */
    static Map<String, Double> artistAffinity(List<Track> loved, List<Track> history) {
        Map<String, Double> affinity = new HashMap<>();
        if (loved != null) {
            for (Track t : loved) {
                String a = MusicVibe.normalize(t.displayArtist());
                if (!a.isEmpty()) affinity.merge(a, 2.0, Double::sum);
            }
        }
        if (history != null) {
            for (Track t : history) {
                String a = MusicVibe.normalize(t.displayArtist());
                if (!a.isEmpty()) affinity.merge(a, 1.0, Double::sum);
            }
        }
        return affinity;
    }

    /**
     * Round-robin by artist so no artist plays twice in a row when the pool
     * allows it, keeping the incoming order inside each artist bucket.
     */
    static List<Track> diversify(List<Track> tracks) {
        Map<String, List<Track>> buckets = new java.util.LinkedHashMap<>();
        for (Track track : tracks) {
            String artist = track.displayArtist().toLowerCase(Locale.US);
            buckets.computeIfAbsent(artist, k -> new ArrayList<>()).add(track);
        }
        List<Track> mixed = new ArrayList<>();
        boolean progressed = true;
        while (mixed.size() < tracks.size() && progressed) {
            progressed = false;
            for (List<Track> bucket : buckets.values()) {
                if (!bucket.isEmpty()) {
                    mixed.add(bucket.remove(0));
                    progressed = true;
                }
            }
        }
        return mixed;
    }

    /**
     * One source switched off in Music settings is skipped here, so search,
     * home feed and radio never bring tracks back from a disabled provider.
     */
    private List<Track> scSearch(Context context, String query, int limit)
            throws Exception {
        if (!MusicProviders.isSoundCloudEnabled(context)) return new ArrayList<>();
        return mSoundCloud.searchTracks(context, query, limit);
    }

    private List<Track> scRelated(Context context, long seedId, int limit)
            throws Exception {
        if (!MusicProviders.isSoundCloudEnabled(context)) return new ArrayList<>();
        return mSoundCloud.related(context, seedId, limit);
    }

    private List<Track> monoSearch(Context context, String query, int limit)
            throws Exception {
        if (!MusicProviders.isMonochromeEnabled(context)) return new ArrayList<>();
        final List<Track>[] holder = new List[1];
        final String[] error = new String[1];
        // Monochrome search with a query returns the full result set; browse
        // seeds are trimmed by the caller through dedupe and ranking.
        mMonochrome.search(context, query, (tracks, err) -> {
            holder[0] = tracks;
            error[0] = err;
        });
        if (holder[0] == null) throw new Exception(error[0] == null ? "monochrome" : error[0]);
        List<Track> tracks = holder[0];
        return tracks.size() > limit
            ? new ArrayList<>(tracks.subList(0, limit)) : tracks;
    }

    private List<String> topArtists(Map<String, Double> affinity, int limit) {
        List<Map.Entry<String, Double>> entries = new ArrayList<>(affinity.entrySet());
        entries.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<String> seeds = new ArrayList<>();
        for (Map.Entry<String, Double> entry : entries) {
            if (seeds.size() >= limit) break;
            seeds.add(entry.getKey());
        }
        return seeds;
    }

    private Track firstSoundCloud(List<Track> tracks) {
        for (Track track : tracks) {
            if (MusicProviders.SOUNDCLOUD.equals(track.provider)) return track;
        }
        return null;
    }

    private Set<String> recentKeys(List<Track> history, int limit) {
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < history.size() && i < limit; i++) {
            keys.add(key(history.get(i)));
        }
        return keys;
    }

    static String key(Track track) {
        return (track.displayTitle() + "|" + track.displayArtist())
            .toLowerCase(Locale.US).replaceAll("[^a-z0-9|]", "");
    }

    /** Dedupe by title+artist, keeping the Monochrome (FLAC) copy. */
    static List<Track> dedupe(List<Track> tracks) {
        Map<String, Track> byKey = new HashMap<>();
        List<Track> order = new ArrayList<>();
        for (Track track : tracks) {
            String key = key(track);
            Track existing = byKey.get(key);
            if (existing == null) {
                byKey.put(key, track);
                order.add(track);
            } else if (!MusicProviders.MONOCHROME.equals(existing.provider)
                && MusicProviders.MONOCHROME.equals(track.provider)) {
                byKey.put(key, track);
                order.set(order.indexOf(existing), track);
            }
        }
        return order;
    }

    private List<Track> concat(List<List<Track>> results) {
        List<Track> all = new ArrayList<>();
        for (List<Track> result : results) {
            if (result != null) all.addAll(result);
        }
        return all;
    }

    @SuppressWarnings("unchecked")
    private List<List<Track>> parallel(Callable<List<Track>>... tasks) throws Exception {
        List<Callable<List<Track>>> list = new ArrayList<>();
        for (Callable<List<Track>> task : tasks) list.add(task);
        return parallel(list);
    }

    /** One source failing must not blank the merged catalog. */
    private List<List<Track>> parallel(List<Callable<List<Track>>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<List<Track>> results = new ArrayList<>();
            Exception firstError = null;
            for (Future<List<Track>> future : pool.invokeAll(tasks)) {
                try {
                    results.add(future.get());
                } catch (Exception e) {
                    // keep the slot: callers attribute results by lane index
                    results.add(null);
                    if (firstError == null) {
                        firstError = e.getCause() instanceof Exception
                            ? (Exception) e.getCause() : e;
                    }
                }
            }
            boolean anyTracks = false;
            for (List<Track> result : results) {
                if (result != null && !result.isEmpty()) anyTracks = true;
            }
            if (!anyTracks && firstError != null) throw firstError;
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}

package com.termux.app.home;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight "vibe" detection from track metadata (title, artist, genre).
 * Queues and radio use it so the next track stays in the same lane as the
 * seed: a DJ/drill remix is followed by another remix/drill/slowed pick,
 * never a random pop song just because it shared a search page.
 */
public final class MusicVibe {

    private MusicVibe() {}

    // tag -> keywords matched as whole words/phrases in normalized metadata
    private static final String[][] RULES = {
        {"drill", "drill", "uk drill", "ny drill", "drill remix"},
        {"slowed", "slowed", "reverb", "slowed reverb", "slowed and reverb"},
        {"spedup", "sped up", "spedup", "speed up", "speedup", "nightcore"},
        {"remix", "remix", "rmx", "bootleg", "mashup", "rework", "flip", "vip mix", "dj edit"},
        {"dj", "dj", "joget", "koplo", "remix indo", "mix indo", "dj indo", "tiktok", "fyp"},
        {"phonk", "phonk", "drift phonk", "sigma", "gym", "workout", "boxing"},
        {"breakbeat", "breakbeat", "break beat", "jungle", "drum and bass", "dnb"},
        {"house", "house", "tech house", "deep house", "afro house", "melodic house"},
        {"techno", "techno", "hard techno", "melodic techno", "acid"},
        {"hardstyle", "hardstyle", "hardcore", "gabber", "rawstyle"},
        {"dangdut", "dangdut", "campursari", "tarling"},
        {"lofi", "lofi", "lo fi", "chillhop", "chill beats", "lofi beats"},
        {"acoustic", "acoustic", "unplugged", "piano version"},
        {"instrumental", "instrumental", "inst", "karaoke", "minus one"},
        {"live", "live", "concert", "festival"},
        {"extended", "extended", "long mix", "full version", "megamix"},
    };

    /** Tags that mark a transformed/remixed edit rather than an original song. */
    private static final Set<String> EDIT_TAGS = new HashSet<>(Arrays.asList(
        "drill", "slowed", "spedup", "remix", "dj", "phonk", "breakbeat", "hardstyle"));

    private static final Set<String> STOPWORDS = new HashSet<>(Arrays.asList(
        "remix", "drill", "slowed", "reverb", "sped", "speed", "version", "official",
        "audio", "video", "lyrics", "lyric", "feat", "ft", "the", "and", "with", "from",
        "this", "that", "full", "original", "edit", "bootleg", "mashup", "extended",
        "radio", "music", "song", "lagu", "yang", "dan", "untuk", "dengan", "aku",
        "kamu", "ini", "itu", "tak", "tidak", "dari", "dj", "mix", "viral", "tiktok",
        "free", "download", "dl", "prod", "by"));

    private static final Set<String> GENERIC_GENRES = new HashSet<>(Arrays.asList(
        "", "music", "other", "all", "unknown", "none"));

    /** Lowercase, punctuation collapsed to single spaces, padded for token checks. */
    static String normalize(String raw) {
        if (raw == null) return "";
        String lower = raw.toLowerCase(Locale.US);
        StringBuilder out = new StringBuilder(lower.length());
        boolean space = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(c);
                space = false;
            } else if (!space) {
                out.append(' ');
                space = true;
            }
        }
        return out.toString().trim();
    }

    private static boolean hasPhrase(String padded, String phrase) {
        return padded.contains(" " + phrase + " ");
    }

    /** Vibe tags inferred from title, artist and genre, in deterministic order. */
    public static Set<String> tags(Track track) {
        Set<String> out = new LinkedHashSet<>();
        if (track == null) return out;
        String hay = " " + normalize(track.displayTitle() + " "
            + track.displayArtist() + " " + track.displayAlbum()) + " ";
        for (String[] rule : RULES) {
            for (int i = 1; i < rule.length; i++) {
                if (hasPhrase(hay, rule[i])) {
                    out.add(rule[0]);
                    break;
                }
            }
        }
        return out;
    }

    /** Normalized primary genre (SoundCloud exposes it as the genre field). */
    public static String genre(Track track) {
        if (track == null) return "";
        String g = normalize(track.displayAlbum());
        return GENERIC_GENRES.contains(g) ? "" : g;
    }

    public static boolean isEditLike(Set<String> tags) {
        for (String tag : tags) {
            if (EDIT_TAGS.contains(tag)) return true;
        }
        return false;
    }

    public static boolean isEditLike(Track track) {
        return isEditLike(tags(track));
    }

    /** Distinctive title words, used to match remixes/variants of the same song. */
    public static Set<String> titleTokens(Track track) {
        Set<String> out = new HashSet<>();
        if (track == null) return out;
        for (String word : normalize(track.displayTitle()).split(" ")) {
            if (word.length() >= 4 && !STOPWORDS.contains(word)) out.add(word);
        }
        return out;
    }

    /**
     * Positive means the candidate belongs in the same lane as the seed.
     * Edit seeds strongly reject untouched originals; shared edit tags are
     * the strongest signal, followed by same genre, same song words, artist.
     */
    public static double similarity(Track seed, Track candidate) {
        if (seed == null || candidate == null) return 0;
        if (seed.stableKey().equals(candidate.stableKey())) return 0;
        Set<String> a = tags(seed);
        Set<String> b = tags(candidate);
        double score = 0;
        for (String tag : a) {
            if (b.contains(tag)) score += EDIT_TAGS.contains(tag) ? 3.0 : 2.0;
        }
        boolean aEdit = isEditLike(a);
        boolean bEdit = isEditLike(b);
        if (aEdit && !bEdit) score -= 6.0;
        if (!aEdit && bEdit) score -= 1.5;
        // edits live in one remix culture: drill -> slowed/dj remix is a
        // closer match than any untouched original
        if (aEdit && bEdit) score += 1.5;
        String ga = genre(seed);
        String gb = genre(candidate);
        if (!ga.isEmpty() && ga.equals(gb)) score += 2.0;
        String aa = normalize(seed.displayArtist());
        String ab = normalize(candidate.displayArtist());
        if (!aa.isEmpty() && aa.equals(ab)) score += 1.0;
        Set<String> ta = titleTokens(seed);
        int shared = 0;
        for (String word : titleTokens(candidate)) {
            if (ta.contains(word)) shared++;
        }
        score += shared * 0.75;
        return score;
    }

    /**
     * True when the track carries the search or artist theme the queue was
     * started from. Short themes ("jj") need a word boundary so they do not
     * match random substrings, longer ones match anywhere in title, artist or
     * album. The queue theme is what keeps autoplay on the query the listener
     * actually typed instead of drifting to unrelated picks.
     */
    public static boolean matchesTheme(String theme, Track track) {
        if (track == null) return false;
        String needle = normalize(theme);
        if (needle.isEmpty()) return false;
        String hay = normalize(track.displayTitle() + " "
            + track.displayArtist() + " " + track.displayAlbum());
        if (hay.isEmpty()) return false;
        if (needle.length() <= 2) {
            for (String word : hay.split(" ")) {
                if (word.startsWith(needle)) return true;
            }
            return false;
        }
        return hay.contains(needle);
    }

    /**
     * Queue order for a tapped track: the seed first, then the most similar
     * tracks from the same list, unrelated ones only at the end. Ties keep
     * their original list order so nothing becomes randomly shuffled. When a
     * theme (the search query or artist the queue came from) is given, tracks
     * matching it lead the queue before the similarity lane.
     */
    public static List<Track> orderQueue(List<Track> queue, int index) {
        return orderQueue(queue, index, null);
    }

    public static List<Track> orderQueue(List<Track> queue, int index, String theme) {
        List<Track> result = new ArrayList<>();
        if (queue == null || queue.isEmpty()) return result;
        int safe = Math.max(0, Math.min(index, queue.size() - 1));
        final Track seed = queue.get(safe);
        result.add(seed);
        List<Track> rest = new ArrayList<>(queue);
        rest.remove(safe);
        boolean hasTheme = theme != null && !normalize(theme).isEmpty();
        List<Track> themed = new ArrayList<>();
        List<Track> sameLane = new ArrayList<>();
        List<Track> others = new ArrayList<>();
        for (Track track : rest) {
            if (hasTheme && matchesTheme(theme, track)) themed.add(track);
            else if (similarity(seed, track) >= 1.0) sameLane.add(track);
            else others.add(track);
        }
        // List.sort is stable, so equal scores keep the original order.
        Collections.sort(themed, (x, y) -> Double.compare(
            similarity(seed, y), similarity(seed, x)));
        Collections.sort(sameLane, (x, y) -> Double.compare(
            similarity(seed, y), similarity(seed, x)));
        result.addAll(themed);
        result.addAll(sameLane);
        result.addAll(others);
        return result;
    }

    /** Extra search queries matching the seed's own lane. */
    public static List<String> vibeQueries(Track seed) {
        List<String> queries = new ArrayList<>();
        if (seed == null) return queries;
        Set<String> tags = tags(seed);
        if (tags.contains("drill")) addQuery(queries, "drill remix");
        if (tags.contains("slowed")) addQuery(queries, "slowed reverb");
        if (tags.contains("spedup")) addQuery(queries, "sped up reverb");
        if (tags.contains("remix") && !tags.contains("drill")) addQuery(queries, "remix");
        if (tags.contains("dj")) addQuery(queries, "dj remix");
        if (tags.contains("breakbeat")) addQuery(queries, "breakbeat");
        if (tags.contains("phonk")) addQuery(queries, "phonk");
        if (tags.contains("house")) addQuery(queries, "house remix");
        if (tags.contains("techno")) addQuery(queries, "techno");
        if (tags.contains("hardstyle")) addQuery(queries, "hardstyle");
        if (tags.contains("dangdut")) addQuery(queries, "dangdut koplo");
        if (tags.contains("lofi")) addQuery(queries, "lofi beats");
        return queries.size() > 2 ? new ArrayList<>(queries.subList(0, 2)) : queries;
    }

    private static void addQuery(List<String> queries, String query) {
        if (!queries.contains(query) && queries.size() < 2) queries.add(query);
    }

    /** True when candidate shares at least one concrete lane signal with seed. */
    static boolean sameLane(Track seed, Track candidate, boolean related) {
        double sim = similarity(seed, candidate);
        Set<String> a = tags(seed);
        Set<String> b = tags(candidate);
        boolean seedEdit = isEditLike(a);
        boolean candEdit = isEditLike(b);
        if (seedEdit && !candEdit) return false;
        if (sim >= 1.0) return true;
        if (related && !seedEdit) return true;
        if (related && seedEdit && candEdit) return true;
        return false;
    }

    /**
     * Rank radio candidates for the seed. Candidates from the same lane are
     * kept (ordered by similarity + related graph + user affinity); unrelated
     * ones are only used as a last resort when the lane yields almost nothing.
     * Returns no duplicates and never includes the seed.
     */
    public static List<Track> rankRadio(Track seed, List<Track> candidates,
                                        Set<String> excludeKeys, Set<String> relatedKeys,
                                        Map<String, Double> artistAffinity, int limit) {
        return rankRadio(seed, candidates, excludeKeys, relatedKeys, artistAffinity, limit, null);
    }

    /**
     * Same as the five-argument overload, plus the queue theme (search query
     * or artist page the queue came from). Theme matches outrank every other
     * signal and, once the theme lane is healthy, unrelated picks are never
     * mixed in: a queue started from a search keeps playing that search.
     */
    public static List<Track> rankRadio(Track seed, List<Track> candidates,
                                        Set<String> excludeKeys, Set<String> relatedKeys,
                                        Map<String, Double> artistAffinity, int limit,
                                        String theme) {
        List<Track> empty = new ArrayList<>();
        if (seed == null || candidates == null) return empty;
        Set<String> seenKeys = new HashSet<>();
        Set<String> excluded = excludeKeys == null ? new HashSet<String>() : excludeKeys;
        seenKeys.add(seed.stableKey());
        seenKeys.add(UnifiedMusicProvider.key(seed));
        boolean hasTheme = theme != null && !normalize(theme).isEmpty();
        List<Track> onTheme = new ArrayList<>();
        List<Track> themed = new ArrayList<>();
        List<Track> others = new ArrayList<>();
        Set<String> seedVibe = tags(seed);
        boolean seedHasVibe = !seedVibe.isEmpty();
        for (Track candidate : candidates) {
            if (candidate == null) continue;
            String stable = candidate.stableKey();
            String key = UnifiedMusicProvider.key(candidate);
            if (excluded.contains(stable) || excluded.contains(key)) continue;
            if (!seenKeys.add(stable)) continue;
            if (!seenKeys.add(key)) continue;
            boolean related = relatedKeys != null && relatedKeys.contains(stable);
            boolean themedCandidate = hasTheme && matchesTheme(theme, candidate);
            if (themedCandidate) onTheme.add(candidate);
            else if (sameLane(seed, candidate, related)) themed.add(candidate);
            else others.add(candidate);
        }
        sortByScore(seed, onTheme, relatedKeys, artistAffinity, theme);
        sortByScore(seed, themed, relatedKeys, artistAffinity, theme);
        sortByScore(seed, others, relatedKeys, artistAffinity, theme);
        List<Track> pool = new ArrayList<>(onTheme);
        if (pool.size() < 4) pool.addAll(themed);
        if (hasTheme && pool.size() >= 4) {
            // The theme lane is healthy: never dilute it with off-theme picks.
        } else if (seedHasVibe) {
            // A DJ/remix/drill lane with a real pool must never be diluted
            // with unrelated pop songs; only borrow fallbacks if it is bare.
            if (pool.size() < 4) {
                for (Track t : others) {
                    if (pool.size() >= 4) break;
                    pool.add(t);
                }
            }
        } else {
            pool.addAll(others);
        }
        List<Track> mixed = UnifiedMusicProvider.diversify(pool);
        return mixed.size() > limit ? new ArrayList<>(mixed.subList(0, limit)) : mixed;
    }

    public static List<Track> rankRadio(Track seed, List<Track> candidates,
                                        Set<String> excludeKeys, Set<String> relatedKeys) {
        return rankRadio(seed, candidates, excludeKeys, relatedKeys, null, 25);
    }

    private static void sortByScore(final Track seed, List<Track> tracks,
                                    final Set<String> relatedKeys,
                                    final Map<String, Double> affinity) {
        sortByScore(seed, tracks, relatedKeys, affinity, null);
    }

    private static void sortByScore(final Track seed, List<Track> tracks,
                                    final Set<String> relatedKeys,
                                    final Map<String, Double> affinity,
                                    final String theme) {
        Collections.sort(tracks, (a, b) -> {
            double sa = similarity(seed, a) + (
                relatedKeys != null && relatedKeys.contains(a.stableKey()) ? 1.5 : 0.0)
                + (matchesTheme(theme, a) ? 6.0 : 0.0);
            double sb = similarity(seed, b) + (
                relatedKeys != null && relatedKeys.contains(b.stableKey()) ? 1.5 : 0.0)
                + (matchesTheme(theme, b) ? 6.0 : 0.0);
            if (affinity != null) {
                String aa = normalize(a.displayArtist());
                String ab = normalize(b.displayArtist());
                if (!aa.isEmpty()) sa += Math.min(1.2, affinity.getOrDefault(aa, 0.0) * 0.5);
                if (!ab.isEmpty()) sb += Math.min(1.2, affinity.getOrDefault(ab, 0.0) * 0.5);
            }
            return Double.compare(sb, sa);
        });
    }

}

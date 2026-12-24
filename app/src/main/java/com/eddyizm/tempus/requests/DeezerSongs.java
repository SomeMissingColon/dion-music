package com.eddyizm.tempus.requests;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the gate's Deezer hits into song rows (B37). Hits of the same song are grouped into one row, kept in
 * Deezer's (popularity) order; a plain song's row names its first album that is neither the song's own single
 * or EP nor a compilation. Versions such as remixes or live takes stay rows of their own. Rows with a cover
 * marker go last. Plain Java so it can be unit tested.
 */
public final class DeezerSongs {
    /** Version words (whole words). "mix", "version" and "radio" phrases are handled in {@link #isVariant}. */
    private static final String[] VARIANT_WORDS = {
            "remix", "rmx", "mix", "dub", "live", "acoustic", "instrumental", "demo", "sped up", "slowed", "reverb",
            "nightcore", "rework", "bootleg", "a cappella", "acapella", "version",
    };
    /** Not versions of a song: these phrases are removed before the word check. */
    private static final String[] NOT_VARIANT_PHRASES = {
            "radio mix", "single version", "album version", "radio version",
    };
    private static final String[] COMPILATION_WORDS = {
            "hits", "best of", "greatest", "collection", "anthology", "essential", "essentials", "workout", "party",
            "mixtape", "now thats", "vol", "volume", "playlist", "back to school",
    };
    /** Trailing words of a single's or EP's title ("Midnight City Remix EP"), after normalising. */
    private static final Pattern RELEASE_SUFFIX = Pattern.compile("(?:\\s+(?:remix ep|remixes|ep|single))+$");

    /** Bracketed parts and a " - suffix" of a title: where Deezer puts versions it leaves in the short title. */
    private static final Pattern SEGMENT = Pattern.compile("\\(([^)]*)\\)|\\[([^\\]]*)]");
    private static final Pattern DASH_SUFFIX = Pattern.compile("\\s[-\u2013\u2014]\\s(.*)$");

    /** Builds the absolute cover URL from the gate's relative path (null when there is none). */
    public interface CoverUrl {
        String of(String relativePath);
    }

    private DeezerSongs() {
    }

    /** One row per song, in Deezer order, cover-marker rows last. Hits without title or artist are skipped. */
    public static List<RequestModels.SearchResult> rows(List<RequestModels.GateSong> hits, String term, CoverUrl cover) {
        Map<String, List<RequestModels.GateSong>> groups = new LinkedHashMap<>();
        Map<String, Boolean> variants = new LinkedHashMap<>();
        if (hits != null) {
            for (RequestModels.GateSong hit : hits) {
                if (hit == null || isBlank(hit.title) || isBlank(hit.artist)) continue;
                boolean variant = isVariant(hit.titleShort, hit.titleVersion);
                String key = groupKey(hit, variant);
                List<RequestModels.GateSong> group = groups.get(key);
                if (group == null) {
                    group = new ArrayList<>();
                    groups.put(key, group);
                    variants.put(key, variant);
                }
                group.add(hit);
            }
        }

        SongQuery.Parsed parsed = SongQuery.parse(term);
        String query = SongQuery.normalize(term);
        List<RequestModels.SearchResult> plain = new ArrayList<>();
        List<RequestModels.SearchResult> covers = new ArrayList<>();
        for (Map.Entry<String, List<RequestModels.GateSong>> e : groups.entrySet()) {
            List<RequestModels.GateSong> group = e.getValue();
            RequestModels.GateSong first = group.get(0);
            RequestModels.GateSong albumHit = Boolean.TRUE.equals(variants.get(e.getKey())) ? first : pickAlbum(group);
            RequestModels.SearchResult row = new RequestModels.SearchResult();
            row.type = "track";
            row.deezer = true;
            row.title = first.title;
            row.artist = first.artist;
            row.foreignId = first.id;
            row.albumTitle = albumHit.album;
            row.imageUrl = isBlank(albumHit.cover) || cover == null ? null : cover.of(albumHit.cover);
            row.deezerArtistId = albumHit.artistId;
            row.deezerAlbumId = albumHit.albumId;
            (SongRanker.isCover(row, query, parsed.splits) ? covers : plain).add(row);
        }
        plain.addAll(covers);
        return plain;
    }

    /**
     * The first hit, in Deezer order, whose album is neither the song's own single or EP nor a compilation;
     * the first hit when none passes.
     */
    static RequestModels.GateSong pickAlbum(List<RequestModels.GateSong> group) {
        for (RequestModels.GateSong hit : group) {
            if (!isOwnRelease(hit.album, songTitle(hit)) && !isCompilation(hit.album)) return hit;
        }
        return group.get(0);
    }

    /** "Nightcall", "Midnight City (Remix EP)", "Get Lucky (feat. ...)" for those songs. */
    static boolean isOwnRelease(String album, String song) {
        String a = RELEASE_SUFFIX.matcher(SongQuery.normalizeTitle(album)).replaceFirst("");
        String s = SongQuery.normalizeTitle(song);
        return !a.isEmpty() && SongQuery.key(a).equals(SongQuery.key(s));
    }

    static boolean isCompilation(String album) {
        return containsAny(SongQuery.normalize(album), COMPILATION_WORDS);
    }

    /**
     * True for remixes, live takes, sped-up edits and the like: the version words appear in {@code titleVersion}
     * or in a bracketed or " - " part of {@code titleShort}. Remasters, radio edits, mono/stereo, explicit and
     * feat. credits are the same song.
     */
    static boolean isVariant(String titleShort, String titleVersion) {
        StringBuilder text = new StringBuilder();
        if (titleVersion != null) text.append(titleVersion).append(' ');
        if (titleShort != null) {
            Matcher m = SEGMENT.matcher(titleShort);
            while (m.find()) text.append(m.group(1) != null ? m.group(1) : m.group(2)).append(' ');
            Matcher d = DASH_SUFFIX.matcher(titleShort);
            if (d.find()) text.append(d.group(1));
        }
        String padded = " " + SongQuery.normalize(text.toString()) + " ";
        for (String phrase : NOT_VARIANT_PHRASES) padded = padded.replace(" " + phrase + " ", " ");
        return containsAny(padded.trim(), VARIANT_WORDS);
    }

    /** artist + title (+ the version, for variants). */
    static String groupKey(RequestModels.GateSong hit, boolean variant) {
        String key = SongQuery.key(SongQuery.normalize(hit.artist)) + "|" + SongQuery.key(SongQuery.normalizeTitle(songTitle(hit)));
        if (variant) key += "|" + SongQuery.key(SongQuery.normalize(hit.titleShort + " " + nullToEmpty(hit.titleVersion)));
        return key;
    }

    private static String songTitle(RequestModels.GateSong hit) {
        return isBlank(hit.titleShort) ? hit.title : hit.titleShort;
    }

    /** Whole-word (or whole-phrase) match on normalised text. */
    private static boolean containsAny(String normalized, String[] words) {
        String padded = " " + normalized + " ";
        for (String w : words) {
            if (padded.contains(" " + w + " ")) return true;
        }
        return false;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}

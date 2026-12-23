package com.eddyizm.tempus.requests;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Orders song search rows: verified artist + title rows first (exact titles first, earliest year first, then
 * versions such as "(radio edit)"), then rows by an artist named in the query, then the rest, and covers,
 * tributes, karaoke and the like last. Inside a tier, titles equal to the whole query come first; server
 * order is kept otherwise. Plain Java so it can be unit tested.
 */
public final class SongRanker {
    public static final int TIER_VERIFIED = 0;
    public static final int TIER_ARTIST_IN_QUERY = 1;
    public static final int TIER_PLAIN = 2;
    public static final int TIER_COVER = 3;

    /** Marker words and phrases (whole words, case-insensitive). */
    private static final String[] MARKERS = {
            "cover", "covers", "covered", "tribute", "tributes", "karaoke", "lullaby", "lullabies", "rockabye",
            "in the style of", "made famous", "originally performed", "8-bit", "8 bit", "string quartet",
            "mashup", "mash-up", "mash up", "vs", "vs.",
    };
    private static final Pattern[] MARKER_PATTERNS = new Pattern[MARKERS.length];

    static {
        for (int i = 0; i < MARKERS.length; i++) {
            MARKER_PATTERNS[i] = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(MARKERS[i])
                    + (MARKERS[i].endsWith(".") ? "" : "(?![\\p{L}\\p{N}])"));
        }
    }

    /** Bracketed or quoted parts of a title: (...), [...], "...", “...”, '...' and ‘...’ (not apostrophes). */
    private static final Pattern SEGMENT = Pattern.compile(
            "\\(([^)]*)\\)|\\[([^\\]]*)]|\"([^\"]*)\"|\u201C([^\u201D]*)\u201D"
                    + "|(?<![\\p{L}\\p{N}])'([^']+)'(?![\\p{L}\\p{N}])|\u2018([^\u2019]*)\u2019");
    private static final Pattern DASH = Pattern.compile("\\s+[-\u2013\u2014]\\s+");

    private SongRanker() {
    }

    /**
     * Returns a new list in tier order. {@code splits} come from {@link SongQuery#parse} and feed the bracket
     * rule; {@code verify} is true for phase-A (artist + title) results, whose verified rows go first.
     */
    public static List<RequestModels.SearchResult> rank(List<RequestModels.SearchResult> rows, String term,
                                                        List<SongQuery.Split> splits, boolean verify) {
        List<List<RequestModels.SearchResult>> tiers = new ArrayList<>();
        for (int i = 0; i <= TIER_COVER; i++) tiers.add(new ArrayList<>());
        List<RequestModels.SearchResult> exact = new ArrayList<>();
        String query = SongQuery.normalize(term);
        for (RequestModels.SearchResult row : rows) {
            int tier = tier(row, query, splits, verify);
            if (tier == TIER_VERIFIED && SongQuery.verifiedExact(row.artist, row.title, splits)) exact.add(row);
            else tiers.get(tier).add(row);
        }
        // the same song on several releases: the earliest is most likely the original (stable sort)
        exact.sort(Comparator.comparingInt(r -> r.year != null ? r.year : Integer.MAX_VALUE));
        List<RequestModels.SearchResult> out = new ArrayList<>(rows.size());
        out.addAll(exact);
        String queryKey = SongQuery.key(SongQuery.normalizeTitle(term));
        for (List<RequestModels.SearchResult> tier : tiers) {
            // inside a tier, titles that are the whole query ("Hey Ya!" for "hey ya") before "Hey-Ya Hey-Ya"
            List<RequestModels.SearchResult> rest = new ArrayList<>();
            for (RequestModels.SearchResult row : tier) {
                if (!queryKey.isEmpty() && queryKey.equals(SongQuery.key(SongQuery.normalizeTitle(row.title)))) out.add(row);
                else rest.add(row);
            }
            out.addAll(rest);
        }
        return out;
    }

    /** True when a row (not a cover) matches artist + title. */
    public static boolean anyVerified(List<RequestModels.SearchResult> rows, String term, List<SongQuery.Split> splits) {
        String query = SongQuery.normalize(term);
        for (RequestModels.SearchResult row : rows) {
            if (tier(row, query, splits, true) == TIER_VERIFIED) return true;
        }
        return false;
    }

    static int tier(RequestModels.SearchResult row, String normalizedQuery, List<SongQuery.Split> splits, boolean verify) {
        // covers first: a karaoke or tribute album credited to the original artist is still not the original
        if (isCover(row, normalizedQuery, splits)) return TIER_COVER;
        if (verify && SongQuery.verified(row.artist, row.title, splits)) return TIER_VERIFIED;
        String artist = SongQuery.normalize(row.artist);
        if (!artist.isEmpty() && (" " + normalizedQuery + " ").contains(" " + artist + " ")) return TIER_ARTIST_IN_QUERY;
        return TIER_PLAIN;
    }

    static boolean isCover(RequestModels.SearchResult row, String normalizedQuery, List<SongQuery.Split> splits) {
        String paddedQuery = " " + normalizedQuery + " ";
        for (String field : new String[]{row.title, row.artist, row.albumTitle}) {
            String text = lower(field);
            if (text.isEmpty()) continue;
            for (int i = 0; i < MARKERS.length; i++) {
                // a marker the user typed ("cover me") is part of the song, not a sign of a cover
                String typed = SongQuery.normalize(MARKERS[i]);
                if (!typed.isEmpty() && paddedQuery.contains(" " + typed + " ")) continue;
                if (MARKER_PATTERNS[i].matcher(text).find()) return true;
            }
        }
        return namesOtherArtist(row, splits);
    }

    /**
     * "Bohemian Rhapsody (Queen)" or "Daft Punk 'Around The World'" by someone else: one part of the query
     * sits in brackets, quotes or after " - ", the other part in the rest of the title.
     */
    static boolean namesOtherArtist(RequestModels.SearchResult row, List<SongQuery.Split> splits) {
        if (row.title == null || splits.isEmpty()) return false;
        List<String> inside = new ArrayList<>();
        StringBuilder rest = new StringBuilder();
        Matcher m = SEGMENT.matcher(row.title);
        int last = 0;
        while (m.find()) {
            for (int g = 1; g <= m.groupCount(); g++) {
                if (m.group(g) != null) inside.add(m.group(g));
            }
            rest.append(row.title, last, m.start()).append(' ');
            last = m.end();
        }
        rest.append(row.title.substring(last));
        String[] sides = DASH.split(rest.toString(), 2);
        String outside = sides[0];
        if (sides.length == 2) inside.add(sides[1]);
        if (inside.isEmpty()) return false;

        String artistKey = SongQuery.key(SongQuery.normalize(row.artist));
        String paddedOutside = " " + SongQuery.normalize(outside) + " ";
        for (SongQuery.Split s : splits) {
            String a = SongQuery.normalize(s.first);
            String b = SongQuery.normalize(s.second);
            if (a.isEmpty() || b.isEmpty()) continue;
            if (artistKey.equals(SongQuery.key(a)) || artistKey.equals(SongQuery.key(b))) continue;
            for (String segment : inside) {
                String paddedInside = " " + SongQuery.normalize(segment) + " ";
                if (paddedInside.contains(" " + a + " ") && paddedOutside.contains(" " + b + " ")) return true;
                if (paddedInside.contains(" " + b + " ") && paddedOutside.contains(" " + a + " ")) return true;
            }
        }
        return false;
    }

    private static String lower(String text) {
        if (text == null) return "";
        String s = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return s.toLowerCase(Locale.ROOT);
    }
}

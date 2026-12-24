package com.eddyizm.tempus.requests;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * REQUEST on a Deezer song row (B37): finds the row's album on the request server before anything is requested.
 * One Lidseeker album search for "artist album"; the first row with the same artist and the same album title
 * (edition words left out) is the match. With no match, one more search on the album title alone gives
 * candidates to pick from. This class never requests: the caller acts on the {@link Outcome}. Plain Java so it
 * can be unit tested.
 */
public final class AlbumResolver {
    public interface Api {
        /** A Lidseeker {@code type=album} search. */
        List<RequestModels.SearchResult> searchAlbums(String term) throws Exception;
    }

    public enum Kind {
        /** A confident match that still has to be requested. */
        REQUEST,
        /** A confident match that is already in the library: nothing to request. */
        IN_LIBRARY,
        /** A confident match that was already requested. */
        REQUESTED,
        /** No confident match: {@code candidates} to pick from. */
        CANDIDATES,
        ERROR,
    }

    public static final class Outcome {
        public final Kind kind;
        /** The matched album (REQUEST, IN_LIBRARY, REQUESTED). */
        public final RequestModels.SearchResult match;
        public final List<RequestModels.SearchResult> candidates;
        public final Exception error;
        /** The album search terms used, in order. */
        public final List<String> terms;

        Outcome(Kind kind, RequestModels.SearchResult match, List<RequestModels.SearchResult> candidates,
                Exception error, List<String> terms) {
            this.kind = kind;
            this.match = match;
            this.candidates = candidates;
            this.error = error;
            this.terms = terms;
        }

        /** Kind of a confident match, read again from its flags (they change once it is requested). */
        public Kind current() {
            if (match == null) return kind;
            if (match.inLibrary) return Kind.IN_LIBRARY;
            if (match.requested) return Kind.REQUESTED;
            return Kind.REQUEST;
        }
    }

    private static final Pattern SEARCH_PUNCTUATION = Pattern.compile("[/()\\[\\]]");
    private static final Pattern TRAILING_BRACKET = Pattern.compile("\\s*[(\\[][^()\\[\\]]*[)\\]]\\s*$");
    private static final Pattern TRAILING_DASH = Pattern.compile("\\s+[-\u2013\u2014]\\s+[^-\u2013\u2014]*$");
    private static final Pattern ORDINAL = Pattern.compile("\\d+(st|nd|rd|th)");
    private static final Pattern YEAR = Pattern.compile("(19|20)\\d\\d");
    private static final Set<String> EDITION_WORDS = new HashSet<>(Arrays.asList(
            "deluxe", "edition", "expanded", "remaster", "remastered", "anniversary", "special", "bonus", "track",
            "tracks", "version", "collectors", "super", "legacy", "reissue", "mono", "stereo", "oknotok"));

    private AlbumResolver() {
    }

    public static Outcome resolve(String artist, String album, Api api) {
        List<String> terms = new ArrayList<>();
        String first = term(artist, album);
        List<RequestModels.SearchResult> firstRows;
        try {
            terms.add(first);
            firstRows = nonNull(api.searchAlbums(first));
        } catch (Exception e) {
            return new Outcome(Kind.ERROR, null, null, e, terms);
        }
        RequestModels.SearchResult match = match(artist, album, firstRows);
        if (match != null) {
            Kind kind = match.inLibrary ? Kind.IN_LIBRARY : (match.requested ? Kind.REQUESTED : Kind.REQUEST);
            return new Outcome(kind, match, null, null, terms);
        }

        // never request blindly: the album title alone (renamed artists, e.g. "Kanye West" vs "Ye"), then pick
        String second = term(null, album);
        List<RequestModels.SearchResult> secondRows;
        try {
            terms.add(second);
            secondRows = nonNull(api.searchAlbums(second));
        } catch (Exception e) {
            return new Outcome(Kind.ERROR, null, null, e, terms);
        }
        return new Outcome(Kind.CANDIDATES, null, candidates(album, firstRows, secondRows), null, terms);
    }

    /** "artist album" with / ( ) [ ] as spaces and single spaces. */
    public static String term(String artist, String album) {
        String raw = (artist == null ? "" : artist) + " " + (album == null ? "" : album);
        return SEARCH_PUNCTUATION.matcher(raw).replaceAll(" ").trim().replaceAll("\\s+", " ");
    }

    /** The first row, in server order, with the same artist and the same title after {@link #editionStrip}. */
    public static RequestModels.SearchResult match(String artist, String album, List<RequestModels.SearchResult> rows) {
        String a = SongQuery.key(SongQuery.normalize(artist));
        String t = SongQuery.key(editionStrip(album));
        if (a.isEmpty() || t.isEmpty()) return null;
        for (RequestModels.SearchResult row : rows) {
            if (a.equals(SongQuery.key(SongQuery.normalize(row.artist))) && t.equals(SongQuery.key(editionStrip(row.title)))) {
                return row;
            }
        }
        return null;
    }

    /** Second-search rows with the album's title (any artist) first, then the first search's rows; no duplicates. */
    static List<RequestModels.SearchResult> candidates(String album, List<RequestModels.SearchResult> first,
                                                       List<RequestModels.SearchResult> second) {
        String t = SongQuery.key(editionStrip(album));
        List<RequestModels.SearchResult> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RequestModels.SearchResult row : second) {
            if (!t.isEmpty() && t.equals(SongQuery.key(editionStrip(row.title))) && seen.add(id(row))) out.add(row);
        }
        for (RequestModels.SearchResult row : first) {
            if (seen.add(id(row))) out.add(row);
        }
        return out;
    }

    /**
     * Normalised album title without edition marks: trailing "(...)", "[...]" and " - suffix" go, then trailing
     * edition words, ordinals and years ("OK Computer OKNOTOK 1997 2017" -> "ok computer"). One word always stays.
     */
    public static String editionStrip(String title) {
        if (title == null) return "";
        String s = title.trim();
        while (true) {
            String next = TRAILING_BRACKET.matcher(s).replaceFirst("");
            next = TRAILING_DASH.matcher(next).replaceFirst("");
            if (next.equals(s) || next.trim().isEmpty()) break;
            s = next.trim();
        }
        List<String> words = new ArrayList<>(Arrays.asList(SongQuery.normalize(s).split(" ")));
        while (words.size() > 1 && isEditionWord(words.get(words.size() - 1))) words.remove(words.size() - 1);
        return String.join(" ", words).trim();
    }

    private static boolean isEditionWord(String word) {
        return EDITION_WORDS.contains(word) || ORDINAL.matcher(word).matches() || YEAR.matcher(word).matches();
    }

    private static String id(RequestModels.SearchResult row) {
        return row.foreignId != null ? row.foreignId
                : SongQuery.normalize(row.artist) + "|" + SongQuery.normalize(row.title);
    }

    private static List<RequestModels.SearchResult> nonNull(List<RequestModels.SearchResult> rows) {
        return rows != null ? rows : new ArrayList<>();
    }
}

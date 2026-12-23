package com.eddyizm.tempus.requests;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns a song search term into MusicBrainz field queries and checks rows against it.
 * "daft punk around the world" is tried as every artist / title split, both ways round, with live and
 * compilation releases left out; a row only counts as a match when its artist equals one part and its
 * title the other. Plain Java so it can be unit tested.
 */
public final class SongQuery {
    public static final int MIN_WORDS = 2;
    public static final int MAX_WORDS = 6;
    static final String EXCLUDE = " AND NOT secondarytype:live AND NOT secondarytype:compilation";

    private static final Pattern SEPARATOR = Pattern.compile("\\s+[-\u2013\u2014]\\s+");
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");
    private static final Pattern APOSTROPHES = Pattern.compile("['\u2018\u2019`]");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern TRAILING_BRACKET = Pattern.compile("\\s*[(\\[][^()\\[\\]]*[)\\]]\\s*$");
    private static final Pattern TRAILING_DASH = Pattern.compile("\\s+[-\u2013\u2014]\\s+[^-\u2013\u2014]*$");

    /** One way to cut the term in two: {@code first} words, then {@code second} words (as typed). */
    public static final class Split {
        public final String first;
        public final String second;

        Split(String first, String second) {
            this.first = first;
            this.second = second;
        }
    }

    /**
     * Splits of the term, plus the phase-A field queries when they apply (null otherwise): {@code fieldQuery}
     * leaves out live and compilation releases; {@code looseFieldQuery} is the same without that filter.
     */
    public static final class Parsed {
        public final List<Split> splits;
        public final String fieldQuery;
        public final String looseFieldQuery;

        Parsed(List<Split> splits, String fieldQuery, String looseFieldQuery) {
            this.splits = splits;
            this.fieldQuery = fieldQuery;
            this.looseFieldQuery = looseFieldQuery;
        }

        public boolean hasPhaseA() {
            return fieldQuery != null;
        }
    }

    private SongQuery() {
    }

    public static Parsed parse(String term) {
        String t = term == null ? "" : term.trim();
        // power-user syntax goes to the server unchanged
        if (t.indexOf(':') >= 0 || t.indexOf('"') >= 0) return new Parsed(Collections.emptyList(), null, null);
        List<String> words = words(t);
        if (words.size() < MIN_WORDS || words.size() > MAX_WORDS) return new Parsed(Collections.emptyList(), null, null);

        List<Split> splits = new ArrayList<>();
        String[] sides = SEPARATOR.split(t, 2);
        if (sides.length == 2 && !words(sides[0]).isEmpty() && !words(sides[1]).isEmpty()) {
            splits.add(new Split(String.join(" ", words(sides[0])), String.join(" ", words(sides[1]))));
        } else {
            for (int i = 1; i < words.size(); i++) {
                splits.add(new Split(String.join(" ", words.subList(0, i)),
                        String.join(" ", words.subList(i, words.size()))));
            }
        }

        return new Parsed(Collections.unmodifiableList(splits), fieldQuery(splits, EXCLUDE), fieldQuery(splits, ""));
    }

    private static String fieldQuery(List<Split> splits, String filter) {
        StringBuilder q = new StringBuilder();
        for (Split s : splits) {
            if (q.length() > 0) q.append(" OR ");
            q.append(clause(s.first, s.second, filter)).append(" OR ").append(clause(s.second, s.first, filter));
        }
        return q.toString();
    }

    static String clause(String artist, String recording, String filter) {
        return "(artist:\"" + phrase(artist) + "\" AND recording:\"" + phrase(recording) + "\"" + filter + ")";
    }

    /** Text safe inside a Lucene phrase: quotes and backslashes are dropped. */
    static String phrase(String text) {
        return text.replace("\"", " ").replace("\\", " ").trim().replaceAll("\\s+", " ");
    }

    /** Whitespace tokens of the term, without tokens that are only punctuation (e.g. "-"). */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        for (String token : text.trim().split("\\s+")) {
            String clean = phrase(token);
            if (!clean.isEmpty() && !NON_WORD.matcher(clean).replaceAll("").isEmpty()) out.add(clean);
        }
        return out;
    }

    /** Lower case, no accents, "&" as "and", no punctuation, single spaces, no leading "the". */
    public static String normalize(String text) {
        if (text == null) return "";
        String s = Normalizer.normalize(text, Normalizer.Form.NFD);
        s = ACCENTS.matcher(s).replaceAll("").toLowerCase(Locale.ROOT);
        s = s.replace("&", " and ");
        s = APOSTROPHES.matcher(s).replaceAll("");
        s = NON_WORD.matcher(s).replaceAll(" ").trim();
        if (s.startsWith("the ")) s = s.substring(4);
        return s;
    }

    /** {@link #normalize} after dropping a trailing "(...)", "[...]" or " - suffix" (e.g. "(radio edit)"). */
    public static String normalizeTitle(String title) {
        if (title == null) return "";
        String s = title.trim();
        while (true) {
            String next = TRAILING_BRACKET.matcher(s).replaceFirst("");
            next = TRAILING_DASH.matcher(next).replaceFirst("");
            if (next.equals(s) || next.trim().isEmpty()) break;
            s = next.trim();
        }
        return normalize(s);
    }

    /** Compares letters and digits only, so "AC/DC" equals "acdc". */
    static String key(String normalized) {
        return normalized.replace(" ", "");
    }

    /** True when the row's artist equals one part of a split and its title the other (version suffix dropped). */
    public static boolean verified(String artist, String title, List<Split> splits) {
        return matches(artist, title, splits, false);
    }

    /** Like {@link #verified}, but the title must match without dropping a version suffix ("(remix)"). */
    public static boolean verifiedExact(String artist, String title, List<Split> splits) {
        return matches(artist, title, splits, true);
    }

    private static boolean matches(String artist, String title, List<Split> splits, boolean exact) {
        String a = key(normalize(artist));
        String t = key(exact ? normalize(title) : normalizeTitle(title));
        if (a.isEmpty() || t.isEmpty()) return false;
        for (Split s : splits) {
            if (a.equals(key(normalize(s.first))) && t.equals(key(normalizeTitle(s.second)))) return true;
            if (a.equals(key(normalize(s.second))) && t.equals(key(normalizeTitle(s.first)))) return true;
        }
        return false;
    }
}

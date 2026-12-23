package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RunWith(JUnit4.class)
public class SongQueryTest {

    private static final Pattern CLAUSE = Pattern.compile(
            "\\(artist:\"([^\"]*)\" AND recording:\"([^\"]*)\" AND NOT secondarytype:live AND NOT secondarytype:compilation\\)");

    /** The (artist, recording) pairs of a field query; fails if anything else is in it. */
    private static List<String[]> clauses(String query) {
        List<String[]> out = new ArrayList<>();
        Matcher m = CLAUSE.matcher(query);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        while (m.find()) {
            out.add(new String[]{m.group(1), m.group(2)});
            rest.append(query, last, m.start());
            last = m.end();
        }
        rest.append(query.substring(last));
        assertEquals("only clauses joined by OR", "", rest.toString().replace(" OR ", ""));
        return out;
    }

    @Test
    public void fourWordsGiveEightClausesWithBothExclusions() {
        SongQuery.Parsed p = SongQuery.parse("daft punk around the world");
        assertTrue(p.hasPhaseA());
        List<String[]> c = clauses(p.fieldQuery);
        assertEquals(8, c.size());
        assertEquals(4, p.splits.size());
        assertEquals(8, p.fieldQuery.split("AND NOT secondarytype:live", -1).length - 1);
        assertEquals(8, p.fieldQuery.split("AND NOT secondarytype:compilation", -1).length - 1);
        // split 1, both orders
        assertEquals("daft", c.get(0)[0]);
        assertEquals("punk around the world", c.get(0)[1]);
        assertEquals("punk around the world", c.get(1)[0]);
        assertEquals("daft", c.get(1)[1]);
        // split 2 is the right one
        assertEquals("daft punk", c.get(2)[0]);
        assertEquals("around the world", c.get(2)[1]);
    }

    @Test
    public void looseQueryHasTheSameClausesWithoutTheFilter() {
        SongQuery.Parsed p = SongQuery.parse("daft punk around the world");
        assertFalse(p.looseFieldQuery.contains("secondarytype"));
        String[] parts = p.looseFieldQuery.split(" OR ");
        assertEquals(8, parts.length);
        assertEquals("(artist:\"daft punk\" AND recording:\"around the world\")", parts[2]);
        assertNull(SongQuery.parse("teardrop").looseFieldQuery);
    }

    @Test
    public void exactVerifierDoesNotDropVersionSuffixes() {
        List<SongQuery.Split> splits = SongQuery.parse("kavinsky nightcall").splits;
        assertTrue(SongQuery.verifiedExact("Kavinsky", "Nightcall", splits));
        assertFalse(SongQuery.verifiedExact("Kavinsky", "Nightcall (DECIDE Remix)", splits));
        assertTrue(SongQuery.verified("Kavinsky", "Nightcall (DECIDE Remix)", splits));
    }

    @Test
    public void oneWordSkipsPhaseA() {
        SongQuery.Parsed p = SongQuery.parse("teardrop");
        assertFalse(p.hasPhaseA());
        assertNull(p.fieldQuery);
        assertTrue(p.splits.isEmpty());
    }

    @Test
    public void sevenWordsSkipPhaseA() {
        assertFalse(SongQuery.parse("one two three four five six seven").hasPhaseA());
        assertTrue(SongQuery.parse("one two three four five six").hasPhaseA());
    }

    @Test
    public void punctuationOnlyTokensDontCountAsWords() {
        assertFalse(SongQuery.parse("teardrop - !").hasPhaseA());
    }

    @Test
    public void colonOrQuoteSkipsPhaseA() {
        assertFalse(SongQuery.parse("recording:\"one more time\" AND artist:\"daft punk\"").hasPhaseA());
        assertFalse(SongQuery.parse("artist:queen bohemian").hasPhaseA());
        assertFalse(SongQuery.parse("\"one more time\" daft punk").hasPhaseA());
    }

    @Test
    public void separatorGivesExactlyTwoClauses() {
        SongQuery.Parsed p = SongQuery.parse("queen - bohemian rhapsody");
        List<String[]> c = clauses(p.fieldQuery);
        assertEquals(2, c.size());
        assertEquals(1, p.splits.size());
        assertEquals("queen", p.splits.get(0).first);
        assertEquals("bohemian rhapsody", p.splits.get(0).second);
        assertEquals("queen", c.get(0)[0]);
        assertEquals("bohemian rhapsody", c.get(0)[1]);
        assertEquals("bohemian rhapsody", c.get(1)[0]);
        assertEquals("queen", c.get(1)[1]);
        // en dash too
        assertEquals(2, clauses(SongQuery.parse("bohemian rhapsody \u2013 queen").fieldQuery).size());
    }

    @Test
    public void backslashNeverEndsUpInsideAPhrase() {
        SongQuery.Parsed p = SongQuery.parse("ac\\dc back\\ in black\\");
        assertTrue(p.hasPhaseA());
        assertFalse(p.fieldQuery.contains("\\"));
        List<String[]> c = clauses(p.fieldQuery);   // every phrase is closed properly
        assertFalse(c.isEmpty());
        for (String[] pair : c) {
            assertFalse(pair[0].contains("\"") || pair[1].contains("\""));
        }
        assertEquals("a b", SongQuery.phrase("a\" \\b"));
    }

    @Test
    public void normalizeHandlesCaseAccentsAmpersandPunctuationAndThe() {
        assertEquals("beyonce", SongQuery.normalize("Beyoncé"));
        assertEquals("simon and garfunkel", SongQuery.normalize("Simon & Garfunkel"));
        assertEquals("beatles", SongQuery.normalize("The Beatles"));
        assertEquals("dont stop me now", SongQuery.normalize("Don't Stop Me Now!"));
        assertEquals("ac dc", SongQuery.normalize("AC/DC"));
        assertEquals("", SongQuery.normalize(null));
    }

    @Test
    public void normalizeTitleDropsTrailingVersionInfo() {
        assertEquals("around the world", SongQuery.normalizeTitle("Around the World (radio edit)"));
        assertEquals("paranoid android", SongQuery.normalizeTitle("Paranoid Android - 2011 Remaster"));
        assertEquals("hey ya", SongQuery.normalizeTitle("Hey Ya! [Radio Mix] (Clean)"));
        assertEquals("i cant get no satisfaction", SongQuery.normalizeTitle("(I Can't Get No) Satisfaction"));
        assertEquals("intro", SongQuery.normalizeTitle("(Intro)"));
    }

    @Test
    public void verifierAcceptsArtistAndTitleWithVersionSuffix() {
        List<SongQuery.Split> splits = SongQuery.parse("daft punk around the world").splits;
        assertTrue(SongQuery.verified("Daft Punk", "Around the World (radio edit)", splits));
        // title first works too
        assertTrue(SongQuery.verified("Daft Punk", "Around the World", SongQuery.parse("around the world daft punk").splits));
        assertTrue(SongQuery.verified("AC/DC", "Thunderstruck", SongQuery.parse("acdc thunderstruck").splits));
        assertTrue(SongQuery.verified("The Beatles", "Yesterday", SongQuery.parse("beatles yesterday").splits));
    }

    @Test
    public void verifierRejectsLooseOneWordMatches() {
        List<SongQuery.Split> splits = SongQuery.parse("hey ya").splits;
        assertFalse(SongQuery.verified("Move-Ya!", "Hey Hey Guy", splits));
        assertFalse(SongQuery.verified("Kyle Landry", "Queen - Bohemian Rhapsody",
                SongQuery.parse("queen bohemian rhapsody").splits));
        assertFalse(SongQuery.verified(null, "Hey", splits));
    }
}

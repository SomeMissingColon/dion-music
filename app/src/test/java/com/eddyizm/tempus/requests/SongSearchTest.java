package com.eddyizm.tempus.requests;

import static com.eddyizm.tempus.requests.SongRankerTest.row;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

@RunWith(JUnit4.class)
public class SongSearchTest {

    private static final List<RequestModels.SearchResult> EMPTY = Collections.emptyList();

    /** Answers from a script and records the terms it was asked for. */
    private static class Api implements SongSearch.Api {
        final LinkedList<Object> answers = new LinkedList<>();
        final List<String> terms = new ArrayList<>();

        Api(Object... answers) {
            this.answers.addAll(Arrays.asList(answers));
        }

        @SuppressWarnings("unchecked")
        @Override
        public List<RequestModels.SearchResult> search(String term) throws Exception {
            terms.add(term);
            Object next = answers.isEmpty() ? EMPTY : answers.poll();
            if (next instanceof Exception) throw (Exception) next;
            return (List<RequestModels.SearchResult>) next;
        }
    }

    private final List<Long> sleeps = new ArrayList<>();
    private final List<Integer> attemptLines = new ArrayList<>();
    private final SongSearchRetry.Sleeper sleeper = sleeps::add;
    private final SongSearchRetry.Listener listener = (attempt, max) -> attemptLines.add(attempt);
    private static final SongSearchRetry.Cancelled NEVER = () -> false;

    private SongSearch.Result run(String term, Api api) {
        return SongSearch.run(term, api, sleeper, listener, NEVER);
    }

    private static RequestModels.SearchResult rowY(String title, String artist, String album, Integer year, String albumId) {
        RequestModels.SearchResult r = SongRankerTest.row(title, artist, album);
        r.year = year;
        r.albumForeignId = albumId;
        return r;
    }

    @Test
    public void verifiedPhaseAIsTheAnswerAndTheUnfilteredQueryCompletesIt() {
        RequestModels.SearchResult other = row("Da Funk", "Daft Punk", "Homework");
        RequestModels.SearchResult real = row("Around the World", "Daft Punk", "Homework");
        Api api = new Api(Arrays.asList(other, real), EMPTY);
        SongSearch.Result r = run("daft punk around the world", api);
        assertEquals(SongSearchRetry.Kind.RESULTS, r.outcome.kind);
        assertTrue(r.exact);
        assertEquals(2, r.calls);
        assertEquals(Arrays.asList(real, other), r.outcome.items);
        SongQuery.Parsed p = SongQuery.parse("daft punk around the world");
        assertEquals(Arrays.asList(p.fieldQuery, p.looseFieldQuery), api.terms);
        assertEquals(Arrays.asList(1500L), sleeps);
        assertTrue(attemptLines.isEmpty());
    }

    @Test
    public void unfilteredRowsAreMergedAndTheEarliestExactMatchWins() {
        // filtered: only a mislabelled hits album and a remix; unfiltered: the studio album
        RequestModels.SearchResult hits = rowY("One More Time", "Daft Punk", "HIts of the 00s", 2011, "rg-hits");
        RequestModels.SearchResult remix = rowY("One More Time (Stare remix)", "Daft Punk", "Remixes", 2001, "rg-remix");
        RequestModels.SearchResult discovery = rowY("One More Time", "Daft Punk", "Discovery", 2001, "rg-disc");
        RequestModels.SearchResult remixAgain = rowY("One More Time (Stare remix)", "Daft Punk", "Remixes", 2001, "rg-remix");
        Api api = new Api(Arrays.asList(hits, remix), Arrays.asList(remixAgain, discovery));
        SongSearch.Result r = run("daft punk one more time", api);
        assertTrue(r.exact);
        assertEquals(2, r.calls);
        assertEquals(Arrays.asList(discovery, hits, remix), r.outcome.items);   // duplicate remix dropped
    }

    @Test
    public void verifiedOnSecondFilteredAttemptMakesNoThirdPhaseACall() {
        RequestModels.SearchResult real = row("Paranoid Android", "Radiohead", "OK Computer");
        Api api = new Api(EMPTY, Arrays.asList(real), Arrays.asList(row("x", "y", "z")));
        SongSearch.Result r = run("radiohead paranoid android", api);
        assertTrue(r.exact);
        assertEquals(2, r.calls);
        assertEquals(Arrays.asList(real), r.outcome.items);
    }

    @Test
    public void unfilteredCallFailingKeepsTheFilteredRows() {
        RequestModels.SearchResult real = row("Bohemian Rhapsody", "Queen", "A Night at the Opera");
        Api api = new Api(Arrays.asList(real), new IOException("HTTP 502"));
        SongSearch.Result r = run("queen bohemian rhapsody", api);
        assertEquals(SongSearchRetry.Kind.RESULTS, r.outcome.kind);
        assertTrue(r.exact);
        assertEquals(Arrays.asList(real), r.outcome.items);
    }

    @Test
    public void verifiedKaraokeRowAloneCountsAsUnverified() {
        RequestModels.SearchResult karaoke = row("Hey Ya", "Outkast", "The Smash! Hits Chart Karaoke Album!");
        RequestModels.SearchResult plain = row("Hey Ya!", "OutKast", "Speakerboxxx/The Love Below");
        RequestModels.SearchResult cover = row("Hey Ya (Outkast)", "The Suburbanites", "Covers");
        Api api = new Api(Arrays.asList(karaoke), Arrays.asList(cover, plain));
        SongSearch.Result r = run("outkast hey ya", api);
        assertEquals(2, r.calls);   // filtered phase A (karaoke only), then plain phase B
        assertEquals("outkast hey ya", api.terms.get(1));
        // the plain results hold the real song: verified there too, first, and no hint
        assertTrue(r.exact);
        assertEquals(Arrays.asList(plain, cover), r.outcome.items);
    }

    @Test
    public void plainResultsWithoutAMatchKeepTheHint() {
        RequestModels.SearchResult cover = row("Hey Ya (Outkast)", "The Suburbanites", "Covers");
        RequestModels.SearchResult other = row("Hey-Ya Hey-Ya", "Andreas Lundstedt", "Absolute Stars");
        Api api = new Api(EMPTY, EMPTY, Arrays.asList(cover, other));
        SongSearch.Result r = run("outkast hey ya", api);
        assertFalse(r.exact);
        assertEquals(3, r.calls);
        assertEquals(Arrays.asList(other, cover), r.outcome.items);
    }

    @Test
    public void unverifiedPhaseARunsPhaseB() {
        RequestModels.SearchResult junk = row("Hey Hey Guy", "Move-Ya!", "Move-Ya!");
        RequestModels.SearchResult real = row("Hey Ya!", "OutKast", "Speakerboxxx/The Love Below");
        Api api = new Api(Arrays.asList(junk), EMPTY, Arrays.asList(real));
        SongSearch.Result r = run("hey ya", api);
        assertEquals(SongSearchRetry.Kind.RESULTS, r.outcome.kind);
        assertFalse(r.exact);
        assertEquals(1 + 2, r.calls);           // 1 phase A call + n = 2 phase B calls
        assertEquals(2, r.outcome.attempts);    // attempts count phase B only
        assertEquals(Arrays.asList(real), r.outcome.items);   // phase A's junk isn't shown
        assertEquals(Arrays.asList(SongQuery.parse("hey ya").fieldQuery, "hey ya", "hey ya"), api.terms);
        assertEquals(Arrays.asList(2), attemptLines);           // phase B attempt line only
    }

    @Test
    public void emptyPhaseATwiceThenPhaseBStaysWithinFiveCalls() {
        Api api = new Api(EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, Arrays.asList(row("x", "y", "z")));
        SongSearch.Result r = run("zzqxjvkwpqhh xkcdq", api);
        assertEquals(SongSearchRetry.Kind.EMPTY, r.outcome.kind);
        assertEquals(5, r.calls);
        assertTrue(r.calls <= SongSearch.MAX_CALLS);
        assertEquals(3, r.outcome.attempts);
        assertEquals(Long.valueOf(1500), sleeps.get(0));                 // between the phase A attempts
        assertEquals(Arrays.asList(1500L, 1500L, 3000L), sleeps);        // A, then B, B
        assertEquals(Arrays.asList(2, 3), attemptLines);
    }

    @Test
    public void phaseAOnSecondAttempt() {
        RequestModels.SearchResult real = row("Nightcall", "Kavinsky", "OutRun");
        Api api = new Api(EMPTY, Arrays.asList(real));
        SongSearch.Result r = run("kavinsky nightcall", api);
        assertTrue(r.exact);
        assertEquals(2, r.calls);
        assertEquals(Arrays.asList(1500L), sleeps);
        assertTrue(attemptLines.isEmpty());
    }

    @Test
    public void skippedPhaseASendsTheTermUnchangedAndRanks() {
        String term = "recording:\"one more time\" AND artist:\"daft punk\"";
        RequestModels.SearchResult real = row("One More Time", "Daft Punk", "One More Time");
        Api api = new Api(Arrays.asList(real));
        SongSearch.Result r = run(term, api);
        assertEquals(Arrays.asList(term), api.terms);
        assertEquals(1, r.calls);
        assertFalse(r.exact);

        RequestModels.SearchResult cover = row("Teardrop", "Rockabye Baby!", "Lullaby Renditions");
        RequestModels.SearchResult orig = row("Teardrop", "Massive Attack", "Mezzanine");
        Api one = new Api(Arrays.asList(cover, orig));
        SongSearch.Result t = run("teardrop", one);
        assertEquals(Arrays.asList("teardrop"), one.terms);
        assertEquals(Arrays.asList(orig, cover), t.outcome.items);
    }

    @Test
    public void errorInPhaseAStopsAtOnce() {
        IOException boom = new IOException("HTTP 502");
        Api api = new Api(boom, Arrays.asList(row("a", "b", "c")));
        SongSearch.Result r = run("queen bohemian rhapsody", api);
        assertEquals(SongSearchRetry.Kind.ERROR, r.outcome.kind);
        assertSame(boom, r.outcome.error);
        assertEquals(1, r.calls);
    }

    @Test
    public void cancelDuringPhaseAStopsBeforePhaseB() {
        boolean[] cancelled = {false};
        Api api = new Api(EMPTY, EMPTY, Arrays.asList(row("a", "b", "c")));
        SongSearch.Result r = SongSearch.run("queen bohemian rhapsody", api,
                millis -> cancelled[0] = true, listener, () -> cancelled[0]);
        assertEquals(SongSearchRetry.Kind.CANCELLED, r.outcome.kind);
        assertEquals(1, r.calls);
    }

    @Test
    public void cancelBetweenPhasesStopsBeforePhaseB() {
        boolean[] cancelled = {false};
        Api api = new Api(Arrays.asList(row("Hey Hey Guy", "Move-Ya!", "x")), Arrays.asList(row("a", "b", "c"))) {
            @Override
            public List<RequestModels.SearchResult> search(String term) throws Exception {
                cancelled[0] = true;   // a type switch while phase A's call runs
                return super.search(term);
            }
        };
        SongSearch.Result r = SongSearch.run("hey ya", api, sleeper, listener, () -> cancelled[0]);
        assertEquals(SongSearchRetry.Kind.CANCELLED, r.outcome.kind);
        assertEquals(1, r.calls);
        assertTrue(attemptLines.isEmpty());
    }
}

package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** AC7 cases 8 and 9: when the gate is used, and when the MusicBrainz path runs instead. */
@RunWith(JUnit4.class)
public class SongSourcesTest {
    private static final String SERVER = "https://req.example";
    private static final String HTML = "<!doctype html><html><head><title>Lidseeker</title></head><body></body></html>";
    private static final String ONE_ITEM = "{\"source\":\"deezer\",\"cached\":false,\"items\":[{\"id\":3135556,"
            + "\"title\":\"Teardrop\",\"titleShort\":\"Teardrop\",\"titleVersion\":\"\",\"artist\":\"Massive Attack\","
            + "\"artistId\":5,\"album\":\"Mezzanine\",\"albumId\":301,\"cover\":\"/dion/cover/0123456789abcdef0123456789abcdef\","
            + "\"rank\":800000,\"duration\":330,\"isrc\":\"GBAAA9800001\"}]}";
    private static final SongSearchRetry.Cancelled NEVER = () -> false;
    private static final DeezerSongs.CoverUrl COVER = path -> SERVER + path;

    /** Scripted gate: each call takes the next answer (a GateResponse or an Exception). */
    private static class Gate implements SongSources.Gate {
        final List<Object> answers = new ArrayList<>();
        final List<String> terms = new ArrayList<>();

        Gate(Object... answers) {
            Collections.addAll(this.answers, answers);
        }

        @Override
        public SongSources.GateResponse fetch(String term) throws Exception {
            terms.add(term);
            Object next = answers.isEmpty() ? new SongSources.GateResponse(200, "{\"items\":[]}") : answers.remove(0);
            if (next instanceof Exception) throw (Exception) next;
            return (SongSources.GateResponse) next;
        }
    }

    /** Stands in for SongSearch.run and counts runs. */
    private static class Fallback implements SongSources.Fallback {
        int runs;
        final SongSearch.Result result = new SongSearch.Result(new SongSearchRetry.Outcome<>(
                SongSearchRetry.Kind.EMPTY, Collections.emptyList(), 3, null), false, 3);

        @Override
        public SongSearch.Result run() {
            runs++;
            return result;
        }
    }

    private final Set<String> noGate = new HashSet<>();

    private SongSources.Result run(String term, Gate gate, Fallback fallback) {
        return SongSources.run(term, SERVER, gate, COVER, fallback, NEVER, noGate);
    }

    private static SongSources.GateResponse answer(int code, String body) {
        return new SongSources.GateResponse(code, body);
    }

    @Test
    public void gateRowsAreShownWithoutTheMusicBrainzPath() {
        Gate gate = new Gate(answer(200, ONE_ITEM));
        Fallback fallback = new Fallback();
        SongSources.Result r = run("teardrop", gate, fallback);
        assertTrue(r.deezer);
        assertEquals(1, r.gateCalls);
        assertEquals(0, fallback.runs);
        assertEquals(SongSearchRetry.Kind.RESULTS, r.search.outcome.kind);
        assertEquals(0, r.search.outcome.attempts);
        assertTrue(r.search.exact);   // no "add the artist name" hint on Deezer rows
        RequestModels.SearchResult row = r.search.outcome.items.get(0);
        assertEquals("Massive Attack", row.artist);
        assertEquals("Mezzanine", row.albumTitle);
        assertEquals("301", row.deezerAlbumId);   // numeric ids arrive as strings
        assertEquals(SERVER + "/dion/cover/0123456789abcdef0123456789abcdef", row.imageUrl);
        assertEquals(Collections.singletonList("teardrop"), gate.terms);
    }

    @Test
    public void notFoundMarksNoGate() {
        assertNoGate(answer(404, "{\"detail\":\"Not Found\"}"));
    }

    @Test
    public void htmlMarksNoGate() {
        assertNoGate(answer(200, HTML));
    }

    @Test
    public void notJsonMarksNoGate() {
        assertNoGate(answer(200, "items"));
    }

    private void assertNoGate(SongSources.GateResponse first) {
        Gate gate = new Gate(first, answer(200, ONE_ITEM));
        Fallback fallback = new Fallback();
        SongSources.Result r = run("teardrop", gate, fallback);
        assertFalse(r.deezer);
        assertSame(fallback.result, r.search);
        assertEquals(1, fallback.runs);
        assertTrue(noGate.contains(SERVER));
        // the next search makes no gate call
        SongSources.Result again = run("hey ya", gate, fallback);
        assertFalse(again.deezer);
        assertEquals(0, again.gateCalls);
        assertEquals(1, gate.terms.size());
        assertEquals(2, fallback.runs);
    }

    @Test
    public void emptyItemsFallBackWithoutMarking() {
        assertFallbackKeepsGate(answer(200, "{\"source\":\"deezer\",\"cached\":true,\"items\":[]}"));
    }

    @Test
    public void serverErrorsFallBackWithoutMarking() {
        assertFallbackKeepsGate(answer(503, "{\"error\":\"busy\"}"));
        assertFallbackKeepsGate(answer(502, "{\"error\":\"upstream_unavailable\"}"));
        assertFallbackKeepsGate(answer(429, "{\"error\":\"rate_limited\"}"));
        assertFallbackKeepsGate(answer(401, "{\"error\":\"unauthorized\"}"));
    }

    @Test
    public void timeoutFallsBackWithoutMarking() {
        assertFallbackKeepsGate(new SocketTimeoutException("timeout"));
    }

    @Test
    public void jsonWithoutItemsFallsBackWithoutMarking() {
        assertFallbackKeepsGate(answer(200, "{\"error\":\"x\"}"));
        assertFallbackKeepsGate(answer(200, "[]"));
    }

    private void assertFallbackKeepsGate(Object first) {
        noGate.clear();
        Gate gate = new Gate(first, answer(200, ONE_ITEM));
        Fallback fallback = new Fallback();
        SongSources.Result r = run("teardrop", gate, fallback);
        assertFalse(r.deezer);
        assertEquals(1, r.gateCalls);
        assertEquals(1, fallback.runs);
        assertFalse(noGate.contains(SERVER));
        // the gate is asked again next time
        SongSources.Result again = run("teardrop", gate, fallback);
        assertTrue(again.deezer);
        assertEquals(2, gate.terms.size());
    }

    @Test
    public void musicBrainzSyntaxSkipsTheGate() {
        for (String term : new String[]{"recording:\"one more time\" AND artist:\"daft punk\"", "artist:queen",
                "\"one more time\""}) {
            Gate gate = new Gate(answer(200, ONE_ITEM));
            Fallback fallback = new Fallback();
            SongSources.Result r = run(term, gate, fallback);
            assertFalse(r.deezer);
            assertEquals(0, r.gateCalls);
            assertTrue(gate.terms.isEmpty());
            assertEquals(1, fallback.runs);
        }
    }

    @Test
    public void noServerSkipsTheGate() {
        Gate gate = new Gate(answer(200, ONE_ITEM));
        Fallback fallback = new Fallback();
        SongSources.Result r = SongSources.run("teardrop", null, gate, COVER, fallback, NEVER, noGate);
        assertFalse(r.deezer);
        assertTrue(gate.terms.isEmpty());
    }

    @Test
    public void cancelledDuringTheGateCallRunsNothingElse() {
        boolean[] cancelled = {false};
        SongSources.Gate gate = term -> {
            cancelled[0] = true;   // e.g. a type switch while the call runs
            return answer(503, "{}");
        };
        Fallback fallback = new Fallback();
        SongSources.Result r = SongSources.run("teardrop", SERVER, gate, COVER, fallback, () -> cancelled[0], noGate);
        assertEquals(SongSearchRetry.Kind.CANCELLED, r.search.outcome.kind);
        assertEquals(0, fallback.runs);
    }

    @Test
    public void verdicts() {
        assertEquals(SongSources.Verdict.NO_GATE, SongSources.verdict(answer(404, ""), null));
        assertEquals(SongSources.Verdict.NO_GATE, SongSources.verdict(answer(200, HTML), null));
        assertEquals(SongSources.Verdict.FALLBACK, SongSources.verdict(answer(500, HTML), null));
        assertEquals(SongSources.Verdict.FALLBACK, SongSources.verdict(answer(200, "{\"items\":[]}"),
                SongSources.items(answer(200, "{\"items\":[]}"))));
        assertEquals(SongSources.Verdict.DEEZER, SongSources.verdict(answer(200, ONE_ITEM),
                SongSources.items(answer(200, ONE_ITEM))));
    }
}

package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * B37 on recorded data (2026-12-24): the gate's answers for the 17 probes ({@code b37/gate}, recorded through
 * request.thomasdion.top/dion/songsearch) and Lidseeker album searches for the resolver terms
 * ({@code b37/lidseeker}). No tokens in either.
 */
@RunWith(JUnit4.class)
public class B37FixturesTest {
    private static final Gson GSON = new Gson();
    private static final DeezerSongs.CoverUrl COVER = path -> "https://req.example" + path;

    /** Probe, row 1 artist, row 1 album (the studio album). AC9's 8 artist + title and 9 title-only probes. */
    private static final String[][] PROBES = {
            {"queen bohemian rhapsody", "Queen", "A Night At The Opera"},
            {"radiohead paranoid android", "Radiohead", "OK Computer"},
            {"kavinsky nightcall", "Kavinsky", "OutRun"},
            {"m83 midnight city", "M83", "Hurry up, We're Dreaming"},
            {"daft punk around the world", "Daft Punk", "Homework"},
            {"massive attack teardrop", "Massive Attack", "Mezzanine"},
            {"outkast hey ya", "OutKast", "Speakerboxxx/The Love Below"},
            {"daft punk one more time", "Daft Punk", "Discovery"},
            {"bohemian rhapsody", "Queen", "A Night At The Opera"},
            {"hey ya", "OutKast", "Speakerboxxx/The Love Below"},
            {"teardrop", "Massive Attack", "Mezzanine"},
            {"nightcall", "Kavinsky", "OutRun"},
            {"paranoid android", "Radiohead", "OK Computer"},
            {"around the world", "Daft Punk", "Homework"},
            {"midnight city", "M83", "Hurry up, We're Dreaming"},
            {"get lucky", "Daft Punk", "Random Access Memories"},
            {"one more time", "Daft Punk", "Discovery"},
    };

    private static String read(String path) throws IOException {
        try (InputStream in = B37FixturesTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull("missing fixture " + path, in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<RequestModels.SearchResult> songRows(String probe) throws IOException {
        SongSources.GateResponse answer = new SongSources.GateResponse(200, read("b37/gate/" + probe.replace(' ', '_') + ".json"));
        List<RequestModels.GateSong> items = SongSources.items(answer);
        assertEquals(SongSources.Verdict.DEEZER, SongSources.verdict(answer, items));
        return DeezerSongs.rows(items, probe, COVER);
    }

    /** Album search answers from the recorded files, by term; an unrecorded term fails the test. */
    private static final class RecordedAlbums implements AlbumResolver.Api {
        final List<String> terms = new ArrayList<>();

        @Override
        public List<RequestModels.SearchResult> searchAlbums(String term) throws Exception {
            terms.add(term);
            String slug = term.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_").replaceAll("^_+|_+$", "");
            return GSON.fromJson(read("b37/lidseeker/" + slug + ".json"),
                    new TypeToken<List<RequestModels.SearchResult>>() {}.getType());
        }
    }

    // ---- AC7 case 2 + AC9 on fixtures ----

    @Test
    public void rowOneIsTheOriginalArtistOnTheStudioAlbumForAll17Probes() throws IOException {
        for (String[] p : PROBES) {
            RequestModels.SearchResult row1 = songRows(p[0]).get(0);
            assertEquals(p[0], p[1], row1.artist);
            assertEquals(p[0], p[2], row1.albumTitle);
            String song = p[0].toLowerCase(Locale.ROOT).replace(p[1].toLowerCase(Locale.ROOT) + " ", "");
            assertTrue(p[0] + ": " + row1.title, SongQuery.normalize(row1.title).startsWith(SongQuery.normalize(song)));
            assertTrue(row1.deezer);
            assertTrue(row1.imageUrl.startsWith("https://req.example/dion/cover/"));
        }
    }

    @Test
    public void namedSpecCases() throws IOException {
        RequestModels.SearchResult kavinsky = songRows("kavinsky nightcall").get(0);
        assertEquals("Nightcall", kavinsky.title);
        assertEquals("OutRun", kavinsky.albumTitle);
        assertEquals("Hurry up, We're Dreaming", songRows("m83 midnight city").get(0).albumTitle);
        assertEquals("Random Access Memories", songRows("get lucky").get(0).albumTitle);
        assertEquals("Speakerboxxx/The Love Below", songRows("outkast hey ya").get(0).albumTitle);
        assertEquals("A Night At The Opera", songRows("queen bohemian rhapsody").get(0).albumTitle);
    }

    @Test
    public void oneRowPerSongAndVersionsStaySeparate() throws IOException {
        List<RequestModels.SearchResult> rows = songRows("kavinsky nightcall");
        int plain = 0;
        for (RequestModels.SearchResult r : rows) {
            if (r.artist.equals("Kavinsky") && r.title.equals("Nightcall")) plain++;
        }
        assertEquals(1, plain);
        assertTrue(rows.size() < 25);
        boolean remixRow = false;
        for (RequestModels.SearchResult r : rows) remixRow |= r.title.contains("Dustin N'Guyen Remix");
        assertTrue(remixRow);
    }

    @Test
    public void nonsenseQueryFallsBack() throws IOException {
        SongSources.GateResponse answer = new SongSources.GateResponse(200, read("b37/gate/zzqxjvkwpqhh_xkcdq.json"));
        List<RequestModels.GateSong> items = SongSources.items(answer);
        assertNotNull(items);
        assertEquals(0, items.size());
        assertEquals(SongSources.Verdict.FALLBACK, SongSources.verdict(answer, items));
    }

    // ---- AC10 fixtures: 8/8 owner probes resolve to the right release group ----

    @Test
    public void ownerProbesResolveToTheRightReleaseGroup() throws Exception {
        // album from the song row (the album pick), as REQUEST would send it; Untrue isn't among the 17 probes
        Object[][] cases = {
                {songRows("radiohead paranoid android").get(0), "b1392450-e666-3926-a536-22c65f834433"},  // OK Computer
                {songRows("daft punk one more time").get(0), "48117b90-a16e-34ca-a514-19c702df1158"},     // Discovery
                {songRows("massive attack teardrop").get(0), "6f9f6899-c0d3-311d-ae87-a10ae6bc53a9"},     // Mezzanine
                {songRows("outkast hey ya").get(0), "fa64febd-61e0-346e-aaa2-04564ed4f0a3"},              // Speakerboxxx
                {songRows("queen bohemian rhapsody").get(0), "6b47c9a0-b9e1-3df9-a5e8-50a6ce0dbdbd"},     // A Night at the Opera
                {songRows("m83 midnight city").get(0), "5f898a60-acc5-48fc-a11b-2926084c0924"},           // Hurry Up
                {songRows("kavinsky nightcall").get(0), "d8b70a79-a964-4baf-8567-5c3e95cb2734"},          // OutRun
                {null, "fddedc4f-7a2e-3d7d-9ec5-1705c416f3f4"},                                           // Untrue
        };
        for (Object[] c : cases) {
            RequestModels.SearchResult row = (RequestModels.SearchResult) c[0];
            String artist = row != null ? row.artist : "Burial";
            String album = row != null ? row.albumTitle : "Untrue";
            RecordedAlbums api = new RecordedAlbums();
            AlbumResolver.Outcome o = AlbumResolver.resolve(artist, album, api);
            assertNotNull(album, o.match);
            assertEquals(album, c[1], o.match.foreignId);
            assertEquals(album, 1, api.terms.size());
        }
    }

    @Test
    public void speakerboxxxTermAndMatch() throws Exception {   // AC7 case 6 on the real row
        RequestModels.SearchResult row = songRows("outkast hey ya").get(0);
        assertEquals("OutKast Speakerboxxx The Love Below", AlbumResolver.term(row.artist, row.albumTitle));
        AlbumResolver.Outcome o = AlbumResolver.resolve(row.artist, row.albumTitle, new RecordedAlbums());
        assertEquals("Speakerboxxx / The Love Below", o.match.title);
    }

    @Test
    public void editionTitleFindsTheBaseAlbum() throws Exception {
        AlbumResolver.Outcome o = AlbumResolver.resolve("Radiohead", "OK Computer OKNOTOK 1997 2017", new RecordedAlbums());
        assertEquals(AlbumResolver.Kind.IN_LIBRARY, o.kind);
        assertEquals("b1392450-e666-3926-a536-22c65f834433", o.match.foreignId);
    }

    // ---- AC7 case 5 ----

    @Test
    public void firstMatchingRowWinsOverALaterNearDuplicate() throws Exception {
        List<RequestModels.SearchResult> rows = new RecordedAlbums().searchAlbums("Daft Punk Discovery");
        RequestModels.SearchResult beta = null;
        for (RequestModels.SearchResult r : rows) if (r.title.equals("Discovery (Beta Version)")) beta = r;
        assertNotNull(beta);   // strips to "discovery" too, but comes later
        assertSame(rows.get(0), AlbumResolver.match("Daft Punk", "Discovery", rows));
    }

    @Test
    public void vitaminStringQuartetNeverMatches() throws Exception {
        List<RequestModels.SearchResult> rows = new ArrayList<>(new RecordedAlbums().searchAlbums("Radiohead OK Computer"));
        rows.remove(0);   // without Radiohead's own row
        assertNull(AlbumResolver.match("Radiohead", "OK Computer", rows));
        assertNull(AlbumResolver.match("Vitamin String Quartet", "OK Computer", rows));
    }

    // ---- AC7 case 7 + AC11 ----

    @Test
    public void renamedArtistGoesToCandidatesWithYeGraduationFirst() throws Exception {
        RecordedAlbums api = new RecordedAlbums();
        AlbumResolver.Outcome o = AlbumResolver.resolve("Kanye West", "Graduation", api);
        assertEquals(AlbumResolver.Kind.CANDIDATES, o.kind);
        assertNull(o.match);
        assertEquals(Arrays.asList("Kanye West Graduation", "Graduation"), api.terms);
        RequestModels.SearchResult top = o.candidates.get(0);
        assertEquals("Ye", top.artist);
        assertEquals("Graduation", top.title);
        assertTrue(top.inLibrary);
        // the first search's rows follow the title matches
        assertEquals(10 + 8, o.candidates.size());
        assertEquals("Kanye West Presents Good Music: Cruel Summer", o.candidates.get(10).title);
    }

    // ---- AC10 live taps: all four are library albums, so REQUEST must not request ----

    @Test
    public void theFourLiveTapsAreInLibrary() throws Exception {
        for (String probe : new String[]{"radiohead paranoid android", "massive attack teardrop", "outkast hey ya",
                "daft punk around the world"}) {
            RequestModels.SearchResult row = songRows(probe).get(0);
            AlbumResolver.Outcome o = AlbumResolver.resolve(row.artist, row.albumTitle, new RecordedAlbums());
            assertEquals(probe, AlbumResolver.Kind.IN_LIBRARY, o.kind);
        }
        assertFalse(AlbumResolver.resolve("Queen", "A Night At The Opera", new RecordedAlbums()).match.inLibrary);
    }
}

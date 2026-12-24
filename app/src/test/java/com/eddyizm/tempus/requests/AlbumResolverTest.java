package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(JUnit4.class)
public class AlbumResolverTest {

    static RequestModels.SearchResult album(String title, String artist, String id, boolean inLibrary) {
        RequestModels.SearchResult r = new RequestModels.SearchResult();
        r.type = "album";
        r.title = title;
        r.artist = artist;
        r.foreignId = id;
        r.albumType = "Album";
        r.inLibrary = inLibrary;
        return r;
    }

    /** Scripted album search; records terms. It has no request method, so the policy can't request. */
    static class Api implements AlbumResolver.Api {
        final List<List<RequestModels.SearchResult>> answers = new ArrayList<>();
        final List<String> terms = new ArrayList<>();
        Exception error;

        @SafeVarargs
        Api(List<RequestModels.SearchResult>... answers) {
            this.answers.addAll(Arrays.asList(answers));
        }

        @Override
        public List<RequestModels.SearchResult> searchAlbums(String term) throws Exception {
            terms.add(term);
            if (error != null) throw error;
            return answers.isEmpty() ? Collections.emptyList() : answers.remove(0);
        }
    }

    private static String strip(String title) {
        return SongQuery.key(AlbumResolver.editionStrip(title));
    }

    // ---- AC7 case 4: editionStrip / match ----

    @Test
    public void editionStripMatchesBaseAlbums() {
        assertEquals(strip("OK Computer"), strip("OK Computer OKNOTOK 1997 2017"));
        assertEquals(strip("Mezzanine"), strip("Mezzanine (Deluxe)"));
        assertEquals(strip("Speakerboxxx / The Love Below"), strip("Speakerboxxx/The Love Below"));
        assertEquals(strip("Hurry Up, We\u2019re Dreaming"), strip("Hurry up, We're Dreaming"));
        assertEquals(strip("A Night At The Opera"), strip("A Night At The Opera (Deluxe Edition)"));
        assertEquals(strip("Random Access Memories"), strip("Random Access Memories (10th Anniversary Edition)"));
        assertEquals(strip("Discovery"), strip("Discovery - Remastered 2021"));
        assertEquals(strip("Untrue"), strip("Untrue [Collector's Edition]"));
        assertNotEquals(strip("Random Access Memories"), strip("Random Access Memories: The Collaborators"));
        // bracketed editions strip to the base title; the first-row rule keeps the canonical row (see below)
        assertEquals(strip("Discovery"), strip("Discovery (Beta Version)"));
    }

    @Test
    public void editionStripKeepsOneWord() {
        assertEquals("1999", AlbumResolver.editionStrip("1999"));
        assertEquals("21", AlbumResolver.editionStrip("21"));
        assertEquals("special", AlbumResolver.editionStrip("Special"));
        assertEquals("", AlbumResolver.editionStrip(null));
    }

    // ---- AC7 case 6: term ----

    @Test
    public void termReplacesSlashesAndBrackets() {
        assertEquals("OutKast Speakerboxxx The Love Below", AlbumResolver.term("OutKast", "Speakerboxxx/The Love Below"));
        assertEquals("Massive Attack Mezzanine Deluxe", AlbumResolver.term("Massive Attack", "Mezzanine (Deluxe)"));
        assertEquals("Queen A Night At The Opera Deluxe Edition 2011 Remaster",
                AlbumResolver.term("Queen", "A Night At The Opera [Deluxe Edition 2011 Remaster]"));
        assertEquals("Graduation", AlbumResolver.term(null, "Graduation"));
    }

    // ---- AC7 case 5: first matching row, never another artist ----

    @Test
    public void takesTheFirstMatchingRowNotALaterNearDuplicate() {
        RequestModels.SearchResult real = album("Discovery", "Daft Punk", "rg-discovery", false);
        List<RequestModels.SearchResult> rows = Arrays.asList(real,
                album("Alive 1997", "Daft Punk", "rg-alive", false),
                album("Discovery (Beta Version)", "Daft Punk", "rg-beta", false),
                album("Discovery", "Daft Punk", "rg-dup", false));
        assertSame(real, AlbumResolver.match("Daft Punk", "Discovery", rows));
    }

    @Test
    public void anotherArtistNeverMatches() {
        List<RequestModels.SearchResult> rows = Arrays.asList(
                album("OK Computer", "Vitamin String Quartet", "rg-vsq", false),
                album("Strung Out on OK Computer: The String Quartet Tribute to Radiohead", "Vitamin String Quartet", "rg-2", false));
        assertNull(AlbumResolver.match("Radiohead", "OK Computer", rows));
    }

    @Test
    public void artistComparisonIgnoresCaseAccentsAndAnd() {
        RequestModels.SearchResult row = album("Speakerboxxx / The Love Below", "Outkast", "rg", true);
        assertSame(row, AlbumResolver.match("OutKast", "Speakerboxxx/The Love Below", Collections.singletonList(row)));
        RequestModels.SearchResult beyonce = album("Lemonade", "Beyonc\u00e9", "rg-l", false);
        assertSame(beyonce, AlbumResolver.match("Beyonce", "Lemonade", Collections.singletonList(beyonce)));
    }

    // ---- outcomes ----

    @Test
    public void inLibraryMatchNeedsNoRequest() {   // AC7 case 10
        RequestModels.SearchResult ok = album("OK Computer", "Radiohead", "rg-ok", true);
        Api api = new Api(Arrays.asList(ok));
        AlbumResolver.Outcome o = AlbumResolver.resolve("Radiohead", "OK Computer OKNOTOK 1997 2017", api);
        assertEquals(AlbumResolver.Kind.IN_LIBRARY, o.kind);
        assertSame(ok, o.match);
        assertEquals(Collections.singletonList("Radiohead OK Computer OKNOTOK 1997 2017"), api.terms);
    }

    @Test
    public void matchNotInLibraryIsToBeRequested() {
        RequestModels.SearchResult rg = album("OutRun", "Kavinsky", "rg-outrun", false);
        AlbumResolver.Outcome o = AlbumResolver.resolve("Kavinsky", "OutRun", new Api(Arrays.asList(rg)));
        assertEquals(AlbumResolver.Kind.REQUEST, o.kind);
        assertSame(rg, o.match);
        // once requested, a cached outcome reads as REQUESTED
        rg.requested = true;
        assertEquals(AlbumResolver.Kind.REQUESTED, o.current());
    }

    @Test
    public void alreadyRequestedMatch() {
        RequestModels.SearchResult rg = album("OutRun", "Kavinsky", "rg-outrun", false);
        rg.requested = true;
        assertEquals(AlbumResolver.Kind.REQUESTED,
                AlbumResolver.resolve("Kavinsky", "OutRun", new Api(Arrays.asList(rg))).kind);
    }

    @Test
    public void noMatchSearchesTheTitleAloneAndOffersCandidates() {   // AC7 case 7 (inline data)
        RequestModels.SearchResult late = album("Late Registration", "Ye", "rg-late", true);
        RequestModels.SearchResult other = album("Graduation Day", "Someone", "rg-gd", false);
        RequestModels.SearchResult ye = album("Graduation", "Ye", "rg-grad", true);
        Api api = new Api(Arrays.asList(late, other), Arrays.asList(other, ye, late));
        AlbumResolver.Outcome o = AlbumResolver.resolve("Kanye West", "Graduation", api);
        assertEquals(AlbumResolver.Kind.CANDIDATES, o.kind);
        assertNull(o.match);
        assertEquals(Arrays.asList("Kanye West Graduation", "Graduation"), api.terms);
        // title matches from the second search first, then the first search's rows, no duplicates
        assertEquals(Arrays.asList(ye, late, other), o.candidates);
    }

    @Test
    public void noRowsAtAllStillOnlySearches() {
        Api api = new Api(Collections.emptyList(), Collections.emptyList());
        AlbumResolver.Outcome o = AlbumResolver.resolve("Nobody", "Nothing", api);
        assertEquals(AlbumResolver.Kind.CANDIDATES, o.kind);
        assertEquals(0, o.candidates.size());
        assertEquals(2, api.terms.size());
    }

    @Test
    public void searchErrorIsReported() {
        Api api = new Api();
        api.error = new IOException("Too many requests, try again shortly");
        AlbumResolver.Outcome o = AlbumResolver.resolve("Radiohead", "OK Computer", api);
        assertEquals(AlbumResolver.Kind.ERROR, o.kind);
        assertEquals("Too many requests, try again shortly", o.error.getMessage());
        assertEquals(1, api.terms.size());
    }
}

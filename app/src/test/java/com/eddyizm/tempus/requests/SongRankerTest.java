package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Arrays;
import java.util.List;

@RunWith(JUnit4.class)
public class SongRankerTest {

    static RequestModels.SearchResult row(String title, String artist, String album) {
        RequestModels.SearchResult r = new RequestModels.SearchResult();
        r.type = "track";
        r.title = title;
        r.artist = artist;
        r.albumTitle = album;
        return r;
    }

    private static int tier(RequestModels.SearchResult r, String term, boolean verify) {
        return SongRanker.tier(r, SongQuery.normalize(term), SongQuery.parse(term).splits, verify);
    }

    @Test
    public void verifiedRowFirstAndServerOrderKeptInsideATier() {
        String term = "daft punk around the world";
        List<RequestModels.SearchResult> rows = Arrays.asList(
                row("Around the World", "Stanley Black", "Exotic Moods"),                 // plain
                row("Around the World (Daft Punk cover)", "Pickin' On", "Tribute"),      // cover
                row("Around the World", "Hollywood Studio Orchestra", "Film Hits"),      // plain
                row("Da Funk", "Daft Punk", "Homework"),                                 // artist in query
                row("Around the World (radio edit)", "Daft Punk", "Around the World"),   // verified (version)
                row("Around the World", "Daft Punk", "Homework"),                        // verified (exact)
                row("Around the World", "Daft Punk", "Around the World"));               // verified (exact)
        List<RequestModels.SearchResult> ranked = SongRanker.rank(rows, term, SongQuery.parse(term).splits, true);
        assertEquals(Arrays.asList(rows.get(5), rows.get(6), rows.get(4), rows.get(3), rows.get(0), rows.get(2), rows.get(1)),
                ranked);
        // input list untouched
        assertEquals("Stanley Black", rows.get(0).artist);
    }

    @Test
    public void plainResultsHaveNoVerifiedTier() {
        String term = "daft punk around the world";
        assertEquals(SongRanker.TIER_ARTIST_IN_QUERY, tier(row("Around the World", "Daft Punk", "Homework"), term, false));
        assertEquals(SongRanker.TIER_VERIFIED, tier(row("Around the World", "Daft Punk", "Homework"), term, true));
    }

    @Test
    public void bracketedArtistNameAndCoverWordGetTier3() {
        assertEquals(SongRanker.TIER_COVER,
                tier(row("Bohemian Rhapsody (Queen)", "Doctor Octoroc", "8-Bit Operators"), "queen bohemian rhapsody", false));
        assertEquals(SongRanker.TIER_COVER,
                tier(row("Bohemian Rhapsody (Queen)", "Doctor Octoroc", "Some Album"), "queen bohemian rhapsody", false));
        assertEquals(SongRanker.TIER_COVER,
                tier(row("Around the World (Daft Punk cover)", "Some Band", "Covers"), "around the world", false));
        assertEquals(SongRanker.TIER_COVER,
                tier(row("Daft Punk 'Around The World'", "Studio Players", "Hits"), "daft punk around the world", false));
        assertEquals(SongRanker.TIER_COVER,
                tier(row("Queen - Bohemian Rhapsody", "Kyle Landry", "Piano"), "queen bohemian rhapsody", false));
    }

    @Test
    public void markerWordsInArtistOrAlbumGetTier3() {
        String term = "paranoid android";
        assertEquals(SongRanker.TIER_COVER, tier(row("Paranoid Android", "Rockabye Baby!", "Lullaby Renditions of Radiohead"), term, false));
        assertEquals(SongRanker.TIER_COVER, tier(row("Paranoid Android", "Vitamin String Quartet", "Strung Out"), term, false));
        assertEquals(SongRanker.TIER_COVER, tier(row("Paranoid Android", "Karaoke Hits Band", "Pop"), term, false));
        assertEquals(SongRanker.TIER_COVER, tier(row("Teardrop", "Someone", "In the Style of Massive Attack"), "teardrop", false));
        assertEquals(SongRanker.TIER_COVER, tier(row("Get Lucky", "A vs. B", "Mashups"), "get lucky", false));
        assertEquals(SongRanker.TIER_PLAIN, tier(row("Paranoid Android", "Radiohead", "OK Computer"), term, false));
    }

    @Test
    public void markersAreWholeWordsAndTypedMarkersDontCount() {
        assertEquals(SongRanker.TIER_PLAIN, tier(row("Undercover", "Somebody", "Discovery"), "undercover", false));
        assertEquals(SongRanker.TIER_PLAIN, tier(row("Cover Me", "Bruce Springsteen", "Born in the U.S.A."), "cover me", false));
        assertEquals(SongRanker.TIER_PLAIN, tier(row("Canvas", "Tributary", "Versus"), "canvas", false));
    }

    @Test
    public void ownArtistInBracketsIsNotACover() {
        // the row's artist is one of the parts, so it's the original (e.g. a version title)
        assertEquals(SongRanker.TIER_ARTIST_IN_QUERY,
                tier(row("Around the World - Daft Punk version", "Daft Punk", "Homework"), "daft punk around the world", false));
        // a title-only query has no artist part to find in brackets
        assertEquals(SongRanker.TIER_PLAIN, tier(row("Hey Ya! (Radio Mix)", "OutKast", "Speakerboxxx"), "hey ya", false));
    }

    @Test
    public void artistTierNeedsWholeWords() {
        assertEquals(SongRanker.TIER_ARTIST_IN_QUERY,
                tier(row("Bohemian Rhapsody", "Queen", "A Night at the Opera"), "queen bohemian rhapsody", false));
        assertEquals(SongRanker.TIER_PLAIN,
                tier(row("Bohemian Rhapsody", "Queens", "Something"), "queen bohemian rhapsody", false));
        assertEquals(SongRanker.TIER_ARTIST_IN_QUERY,
                tier(row("Yesterday", "The Beatles", "Help!"), "the beatles yesterday", false));
    }

    @Test
    public void anyVerifiedFindsOnlyRealMatches() {
        List<SongQuery.Split> splits = SongQuery.parse("hey ya").splits;
        assertFalse(SongRanker.anyVerified(Arrays.asList(row("Hey Hey Guy", "Move-Ya!", "x")), "hey ya", splits));
        assertTrue(SongRanker.anyVerified(Arrays.asList(row("Hey Hey Guy", "Move-Ya!", "x"),
                row("Ya", "Hey", "y")), "hey ya", splits));
        List<SongQuery.Split> outkast = SongQuery.parse("outkast hey ya").splits;
        assertFalse(SongRanker.anyVerified(Arrays.asList(row("Hey Ya", "Outkast", "Chart Karaoke Album")),
                "outkast hey ya", outkast));
    }

    @Test
    public void titleEqualToTheQueryComesFirstInsideATier() {
        String term = "hey ya";
        RequestModels.SearchResult a = row("Hey-Ya Hey-Ya", "Andreas Lundstedt", "Absolute Stars");
        RequestModels.SearchResult b = row("Hey Ya Hey", "Sly & Robbie", "Tanto Metro");
        RequestModels.SearchResult c = row("Hey Ya!", "The Blanks", "Hey Ya!");
        RequestModels.SearchResult d = row("Hey Ya!", "Urban Underground Society", "A Tribute to OutKast");
        RequestModels.SearchResult e = row("Hey Ya! (radio edit)", "OutKast", "Hey Ya!");
        List<RequestModels.SearchResult> ranked = SongRanker.rank(Arrays.asList(a, b, c, d, e), term,
                SongQuery.parse(term).splits, true);
        assertEquals(Arrays.asList(c, e, a, b, d), ranked);
    }

    @Test
    public void coverMarkerBeatsVerification() {
        assertEquals(SongRanker.TIER_COVER,
                tier(row("Hey Ya", "Outkast", "The Smash! Hits Chart Karaoke Album!"), "outkast hey ya", true));
    }

    @Test
    public void exactTitlesComeBeforeVersionsAndEarliestYearFirst() {
        String term = "kavinsky nightcall";
        RequestModels.SearchResult remix = row("Nightcall (DECIDE Remix)", "Kavinsky", "DECIDE Remixes");
        remix.year = 2012;
        RequestModels.SearchResult outrun = row("Nightcall", "Kavinsky", "OutRun");
        outrun.year = 2013;
        RequestModels.SearchResult ep = row("Nightcall", "Kavinsky", "Nightcall");
        ep.year = 2010;
        RequestModels.SearchResult noYear = row("Nightcall", "Kavinsky", "Unknown");
        RequestModels.SearchResult other = row("Nightcall", "The Girls Can Hear Us", "Nightcall");
        List<RequestModels.SearchResult> ranked = SongRanker.rank(Arrays.asList(remix, noYear, outrun, other, ep),
                term, SongQuery.parse(term).splits, true);
        assertEquals(Arrays.asList(ep, outrun, noYear, remix, other), ranked);
    }
}

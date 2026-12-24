package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Arrays;
import java.util.List;

@RunWith(JUnit4.class)
public class DeezerSongsTest {

    static RequestModels.GateSong hit(String title, String titleShort, String titleVersion, String artist,
                                      String album, String albumId) {
        RequestModels.GateSong h = new RequestModels.GateSong();
        h.id = String.valueOf(Math.abs((title + artist + album).hashCode()));
        h.title = title;
        h.titleShort = titleShort;
        h.titleVersion = titleVersion;
        h.artist = artist;
        h.artistId = "a-" + artist;
        h.album = album;
        h.albumId = albumId;
        h.cover = "/dion/cover/" + String.format("%032x", Math.abs((long) album.hashCode()));
        return h;
    }

    private static final DeezerSongs.CoverUrl COVER = path -> "https://req.example" + path;

    // ---- AC7 case 1: variants ----

    @Test
    public void versionsAreVariants() {
        assertTrue(DeezerSongs.isVariant("Nightcall", "(Dustin N'Guyen Remix)"));
        assertTrue(DeezerSongs.isVariant("Hey Ya!", "(sped up)"));
        assertTrue(DeezerSongs.isVariant("Bohemian Rhapsody", "(Live Aid)"));
        // Deezer sometimes leaves the version in the short title
        assertTrue(DeezerSongs.isVariant("Bohemian Rhapsody (Live Aid)", ""));
        assertTrue(DeezerSongs.isVariant("Around the World - Live", null));
        assertTrue(DeezerSongs.isVariant("Teardrop", "(Instrumental)"));
        assertTrue(DeezerSongs.isVariant("Teardrop", "(Extended Version)"));
        assertTrue(DeezerSongs.isVariant("Get Lucky", "(Daft Punk Remix)"));
        assertTrue(DeezerSongs.isVariant("Hey Ya!", "(slowed + reverb)"));
        assertTrue(DeezerSongs.isVariant("Hey Ya!", "(A Cappella)"));
    }

    @Test
    public void remastersEditsAndCreditsAreNotVariants() {
        assertFalse(DeezerSongs.isVariant("Bohemian Rhapsody", "(Remastered 2011)"));
        assertFalse(DeezerSongs.isVariant("Get Lucky", "(Radio Edit - feat. Pharrell Williams and Nile Rodgers)"));
        assertFalse(DeezerSongs.isVariant("Get Lucky", "(feat. Pharrell Williams & Nile Rodgers)"));
        assertFalse(DeezerSongs.isVariant("Paranoid Android", ""));
        assertFalse(DeezerSongs.isVariant("Hey Ya!", "(Radio Mix)"));
        assertFalse(DeezerSongs.isVariant("Hey Ya!", "(Single Version)"));
        assertFalse(DeezerSongs.isVariant("Teardrop", "(Album Version)"));
        assertFalse(DeezerSongs.isVariant("Teardrop", "(Radio Version)"));
        assertFalse(DeezerSongs.isVariant("Around the World", "(Mono)"));
        assertFalse(DeezerSongs.isVariant("One More Time", "(Explicit)"));
        // a version word that is part of the song's own name, outside brackets
        assertFalse(DeezerSongs.isVariant("Live Forever", null));
    }

    // ---- grouping and album pick ----

    @Test
    public void groupsOneRowPerSongInDeezerOrderAndSkipsTheSingle() {
        List<RequestModels.GateSong> hits = Arrays.asList(
                hit("Nightcall", "Nightcall", "", "Kavinsky", "Nightcall", "1"),
                hit("Nightcall (Dustin N'Guyen Remix)", "Nightcall", "(Dustin N'Guyen Remix)", "Kavinsky", "Nightcall", "1"),
                hit("Nightcall (Kavinsky Cover)", "Nightcall (Kavinsky Cover)", "", "Barcelona 82", "Nightcall", "9"),
                hit("Nightcall", "Nightcall", "", "Kavinsky", "OutRun", "2"),
                hit("Nightcall", "Nightcall", "", "London Grammar", "If You Wait", "3"));
        List<RequestModels.SearchResult> rows = DeezerSongs.rows(hits, "nightcall", COVER);
        assertEquals(4, rows.size());
        assertEquals("Kavinsky", rows.get(0).artist);
        assertEquals("OutRun", rows.get(0).albumTitle);
        assertEquals("2", rows.get(0).deezerAlbumId);
        assertTrue(rows.get(0).imageUrl.startsWith("https://req.example/dion/cover/"));
        assertTrue(rows.get(0).deezer);
        assertEquals("track", rows.get(0).type);
        // the remix stays its own row, with its own (first) album
        assertEquals("Nightcall (Dustin N'Guyen Remix)", rows.get(1).title);
        assertEquals("Nightcall", rows.get(1).albumTitle);
        assertEquals("London Grammar", rows.get(2).artist);
        // AC7 case 3: the cover-marker row goes last
        assertEquals("Barcelona 82", rows.get(3).artist);
    }

    @Test
    public void skipsCompilationsAndRemixEps() {
        List<RequestModels.GateSong> hits = Arrays.asList(
                hit("Midnight City", "Midnight City", "", "M83", "Midnight City (Remix EP)", "1"),
                hit("Midnight City", "Midnight City", "", "M83", "Now That's What I Call Music! 80", "2"),
                hit("Midnight City", "Midnight City", "", "M83", "Indie Hits Vol. 3", "3"),
                hit("Midnight City", "Midnight City", "", "M83", "Hurry up, We're Dreaming", "4"));
        List<RequestModels.SearchResult> rows = DeezerSongs.rows(hits, "m83 midnight city", COVER);
        assertEquals(1, rows.size());
        assertEquals("Hurry up, We're Dreaming", rows.get(0).albumTitle);
    }

    @Test
    public void radioEditSingleIsTheSameSongAndIsSkipped() {
        List<RequestModels.GateSong> hits = Arrays.asList(
                hit("Get Lucky (Radio Edit - feat. Pharrell Williams and Nile Rodgers)", "Get Lucky",
                        "(Radio Edit - feat. Pharrell Williams and Nile Rodgers)", "Daft Punk",
                        "Get Lucky (Radio Edit - feat. Pharrell Williams and Nile Rodgers)", "1"),
                hit("Get Lucky (feat. Pharrell Williams and Nile Rodgers)", "Get Lucky",
                        "(feat. Pharrell Williams and Nile Rodgers)", "Daft Punk", "Random Access Memories", "2"));
        List<RequestModels.SearchResult> rows = DeezerSongs.rows(hits, "get lucky", COVER);
        assertEquals(1, rows.size());
        assertEquals("Get Lucky (Radio Edit - feat. Pharrell Williams and Nile Rodgers)", rows.get(0).title);
        assertEquals("Random Access Memories", rows.get(0).albumTitle);
    }

    @Test
    public void noPassingAlbumTakesTheFirstHit() {
        List<RequestModels.GateSong> hits = Arrays.asList(
                hit("Song", "Song", "", "Band", "Song", "1"),
                hit("Song", "Song", "", "Band", "Greatest Hits", "2"));
        assertEquals("Song", DeezerSongs.rows(hits, "band song", COVER).get(0).albumTitle);
    }

    @Test
    public void compilationWords() {
        assertTrue(DeezerSongs.isCompilation("The Best Of Queen"));
        assertTrue(DeezerSongs.isCompilation("Greatest Hits I, II & III"));
        assertTrue(DeezerSongs.isCompilation("Workout Mix 2020"));
        assertTrue(DeezerSongs.isCompilation("Back To School Playlist"));
        assertTrue(DeezerSongs.isCompilation("Club Edition Vol. 3"));
        assertTrue(DeezerSongs.isCompilation("Essentials"));
        assertFalse(DeezerSongs.isCompilation("A Night At The Opera"));
        assertFalse(DeezerSongs.isCompilation("Random Access Memories"));
    }

    @Test
    public void ownRelease() {
        assertTrue(DeezerSongs.isOwnRelease("Nightcall", "Nightcall"));
        assertTrue(DeezerSongs.isOwnRelease("Nightcall EP", "Nightcall"));
        assertTrue(DeezerSongs.isOwnRelease("Midnight City (Remix EP)", "Midnight City"));
        assertTrue(DeezerSongs.isOwnRelease("Midnight City Remixes", "Midnight City"));
        assertTrue(DeezerSongs.isOwnRelease("Hey Ya! - Single", "Hey Ya!"));
        assertFalse(DeezerSongs.isOwnRelease("OutRun", "Nightcall"));
    }

    @Test
    public void hitsWithoutTitleOrArtistAreSkipped() {
        RequestModels.GateSong broken = hit("x", "x", "", "y", "z", "1");
        broken.artist = null;
        RequestModels.GateSong noCover = hit("Teardrop", "Teardrop", "", "Massive Attack", "Mezzanine", "5");
        noCover.cover = null;
        List<RequestModels.SearchResult> rows = DeezerSongs.rows(Arrays.asList(broken, noCover), "teardrop", COVER);
        assertEquals(1, rows.size());
        assertNull(rows.get(0).imageUrl);
        assertTrue(DeezerSongs.rows(null, "teardrop", COVER).isEmpty());
    }
}

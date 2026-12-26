package com.eddyizm.tempus.requests;

import androidx.annotation.Keep;

import java.util.List;

/** Lidseeker API payloads (field names match the server's JSON). */
@Keep
public final class RequestModels {
    private RequestModels() {
    }

    @Keep
    public static class Token {
        public String token;
    }

    @Keep
    public static class SearchResult {
        public String type;            // artist | album | track | author | book (the last two from the audiobook gate)
        public String foreignId;
        public String title;
        public String artist;
        public Integer year;
        public String albumType;
        public String imageUrl;
        public boolean inLibrary;
        public boolean requested;
        public String albumForeignId;  // track only: the album a song request brings in
        public String albumTitle;
        public String artistForeignId;

        // B37: song rows from the gate's Deezer search (never in Lidseeker's JSON; transient keeps Gson away)
        public transient boolean deezer;
        public transient String deezerArtistId;
        public transient String deezerAlbumId;
        public transient boolean matching;  // REQUEST tapped, album being resolved
    }

    /** Gate song search answer: {@code GET <request server>/dion/songsearch?q=}. */
    @Keep
    public static class GateSongs {
        public String source;
        public boolean cached;
        public List<GateSong> items;
    }

    /** One Deezer hit as the gate relays it; {@code cover} is a server-relative path ("/dion/cover/<md5>"). */
    @Keep
    public static class GateSong {
        public String id;
        public String title;
        public String titleShort;
        public String titleVersion;
        public String artist;
        public String artistId;
        public String album;
        public String albumId;
        public String cover;
        public Long rank;
        public Integer duration;
        public String isrc;
    }

    /** Gate audiobook request body: {@code POST <request server>/dion/audiobooks/request}. */
    @Keep
    public static class AudiobookRequestIn {
        public String kind;            // book | author
        public String foreignId;

        public AudiobookRequestIn(String kind, String foreignId) {
            this.kind = kind;
            this.foreignId = foreignId;
        }
    }

    @Keep
    public static class RequestIn {
        public String type;
        public String foreignId;
        public String albumForeignId;

        public RequestIn(String type, String foreignId, String albumForeignId) {
            this.type = type;
            this.foreignId = foreignId;
            this.albumForeignId = albumForeignId;
        }
    }

    @Keep
    public static class Pipeline {
        public String stage;           // requested | searching | downloading | importing | available
        public int stageIndex;
        public List<String> stages;
        public double percent;
        public int trackFiles;
        public int trackCount;
        public String detail;
        public boolean failed;
        public boolean stuck;
        // Audiobook author requests: Bindery's books imported / total (zero for single books).
        public int booksTotal;
        public int booksImported;
    }

    @Keep
    public static class Request {
        public int id;
        public String type;            // Lidseeker: album | track; audiobooks: book | author
        public String foreignId;
        public String title;
        public String artist;
        public String imageUrl;
        public String status;          // pending | downloading | available | failed | error
        public String createdAt;
        public Pipeline pipeline;
        public String editionLabel;
        public String failureReason;
        public String source;          // "audiobooks" from the gate; null/absent for Lidseeker

        /** True for requests that live in Bindery behind the gate (their ids are Bindery ids). */
        public boolean isAudiobook() {
            return "audiobooks".equals(source);
        }
    }

    @Keep
    public static class ActionResult {
        public boolean ok;
        public String message;
    }
}

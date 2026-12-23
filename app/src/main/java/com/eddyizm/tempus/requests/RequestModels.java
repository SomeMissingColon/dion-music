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
        public String type;            // artist | album | track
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
    }

    @Keep
    public static class Request {
        public int id;
        public String type;
        public String foreignId;
        public String title;
        public String artist;
        public String imageUrl;
        public String status;          // pending | downloading | available | failed | error
        public String createdAt;
        public Pipeline pipeline;
        public String editionLabel;
        public String failureReason;
    }

    @Keep
    public static class ActionResult {
        public boolean ok;
        public String message;
    }
}

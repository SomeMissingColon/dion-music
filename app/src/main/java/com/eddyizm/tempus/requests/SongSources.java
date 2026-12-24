package com.eddyizm.tempus.requests;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Song search source order (B37): one call to the gate's Deezer search on the request server, else the
 * MusicBrainz path (SongSearch, unchanged). The gate is skipped for MusicBrainz query syntax ({@code :} or
 * {@code "}) and for servers known to have no gate. A 404, HTML or other non-JSON answer marks the server as
 * having no gate until the process restarts; errors, timeouts and empty answers fall back without marking it.
 * Plain Java so it can be unit tested.
 */
public final class SongSources {
    /** A raw gate answer: HTTP status and body. */
    public static final class GateResponse {
        public final int code;
        public final String body;

        public GateResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    public interface Gate {
        /** One gate call for {@code term}; throws on a timeout or network error. */
        GateResponse fetch(String term) throws Exception;
    }

    public interface Fallback {
        SongSearch.Result run();
    }

    public enum Verdict {
        /** Deezer rows to show. */
        DEEZER,
        /** Fall back; try the gate again next time (error, timeout, 5xx, 429, empty answer). */
        FALLBACK,
        /** Fall back and stop calling this server's gate (404, HTML, not JSON). */
        NO_GATE,
    }

    public static final class Result {
        /** Ranked rows and status for the list; for Deezer rows always RESULTS with 0 attempts. */
        public final SongSearch.Result search;
        /** True when the rows came from Deezer (no source line, no hint); false for the MusicBrainz path. */
        public final boolean deezer;
        /** Gate calls made (0 or 1). */
        public final int gateCalls;

        Result(SongSearch.Result search, boolean deezer, int gateCalls) {
            this.search = search;
            this.deezer = deezer;
            this.gateCalls = gateCalls;
        }
    }

    private static final Gson GSON = new Gson();
    /** Request server URLs without a gate, for the life of the process. */
    private static final Set<String> NO_GATE = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private SongSources() {
    }

    /** MusicBrainz query syntax goes to the MusicBrainz path unchanged. */
    public static boolean skipsGate(String term) {
        return term == null || term.indexOf(':') >= 0 || term.indexOf('"') >= 0;
    }

    public static Result run(String term, String serverUrl, Gate gate, DeezerSongs.CoverUrl cover,
                             Fallback fallback, SongSearchRetry.Cancelled cancelled) {
        return run(term, serverUrl, gate, cover, fallback, cancelled, NO_GATE);
    }

    static Result run(String term, String serverUrl, Gate gate, DeezerSongs.CoverUrl cover, Fallback fallback,
                      SongSearchRetry.Cancelled cancelled, Set<String> noGate) {
        if (skipsGate(term) || serverUrl == null || noGate.contains(serverUrl)) {
            return new Result(fallback.run(), false, 0);
        }
        GateResponse response;
        try {
            response = gate.fetch(term);
        } catch (Exception e) {
            response = null;   // timeout or network error: fall back, keep trying the gate next time
        }
        if (cancelled.get()) return new Result(cancelledResult(), true, 1);
        List<RequestModels.GateSong> items = response != null ? items(response) : null;
        Verdict verdict = response == null ? Verdict.FALLBACK : verdict(response, items);
        if (verdict == Verdict.NO_GATE) noGate.add(serverUrl);
        if (verdict == Verdict.DEEZER) {
            List<RequestModels.SearchResult> rows = DeezerSongs.rows(items, term, cover);
            if (!rows.isEmpty()) {
                SongSearchRetry.Outcome<RequestModels.SearchResult> outcome =
                        new SongSearchRetry.Outcome<>(SongSearchRetry.Kind.RESULTS, rows, 0, null);
                return new Result(new SongSearch.Result(outcome, true, 0), true, 1);
            }
        }
        return new Result(fallback.run(), false, 1);
    }

    /** What a gate answer means; {@code items} is its parsed {@code items} array (null when there is none). */
    static Verdict verdict(GateResponse response, List<RequestModels.GateSong> items) {
        if (response.code == 404) return Verdict.NO_GATE;
        if (response.code < 200 || response.code >= 300) return Verdict.FALLBACK;
        if (!isJson(response.body)) return Verdict.NO_GATE;   // e.g. Lidseeker's web app answering 200 HTML
        if (items == null || items.isEmpty()) return Verdict.FALLBACK;
        return Verdict.DEEZER;
    }

    /** The {@code items} array of a 2xx JSON object answer, or null. */
    static List<RequestModels.GateSong> items(GateResponse response) {
        if (response.code < 200 || response.code >= 300 || response.body == null) return null;
        try {
            JsonElement root = JsonParser.parseString(response.body);
            if (!root.isJsonObject()) return null;
            JsonObject o = root.getAsJsonObject();
            if (!o.has("items") || !o.get("items").isJsonArray()) return null;
            RequestModels.GateSongs parsed = GSON.fromJson(o, RequestModels.GateSongs.class);
            return parsed != null ? parsed.items : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static boolean isJson(String body) {
        if (body == null) return false;
        String t = body.trim();
        if (!(t.startsWith("{") || t.startsWith("["))) return false;
        try {
            JsonParser.parseString(t);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static SongSearch.Result cancelledResult() {
        return new SongSearch.Result(new SongSearchRetry.Outcome<>(SongSearchRetry.Kind.CANCELLED,
                Collections.emptyList(), 0, null), false, 0);
    }
}

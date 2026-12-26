package com.eddyizm.tempus.requests;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Blocking client for the Lidseeker request server. Call off the main thread. */
public final class LidseekerApi {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build();
    /** Gate song search (B37): one call, 4 s in all, then the MusicBrainz path takes over. */
    private static final OkHttpClient GATE_HTTP = HTTP.newBuilder()
            .callTimeout(4, TimeUnit.SECONDS)
            .build();
    private static final Gson GSON = new Gson();

    public static class ApiException extends IOException {
        public final int code;

        ApiException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private LidseekerApi() {
    }

    /** Signs in and returns a token (does not store anything). */
    public static String login(String baseUrl, String username, String password) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("username", username);
        body.addProperty("password", password);
        Request req = new Request.Builder()
                .url(baseUrl + "/api/auth/login")
                .post(RequestBody.create(body.toString(), JSON))
                .build();
        try (Response res = HTTP.newCall(req).execute()) {
            String text = res.body() != null ? res.body().string() : "";
            if (!res.isSuccessful()) throw new ApiException(res.code(), errorMessage(res.code(), text));
            RequestModels.Token token = GSON.fromJson(text, RequestModels.Token.class);
            if (token == null || token.token == null) throw new ApiException(res.code(), "Not a Lidseeker server");
            return token.token;
        }
    }

    public static List<RequestModels.SearchResult> search(String term, String type) throws IOException {
        HttpUrl url = HttpUrl.get(base() + "/api/search").newBuilder()
                .addQueryParameter("term", term)
                .addQueryParameter("type", type)
                .build();
        return call(new Request.Builder().url(url).get(), new TypeToken<List<RequestModels.SearchResult>>() {}.getType());
    }

    public static List<RequestModels.SearchResult> artistAlbums(String artistForeignId) throws IOException {
        return call(new Request.Builder().url(base() + "/api/artist/" + artistForeignId + "/albums").get(),
                new TypeToken<List<RequestModels.SearchResult>>() {}.getType());
    }

    public static RequestModels.Request request(RequestModels.SearchResult item) throws IOException {
        RequestModels.RequestIn in = "track".equals(item.type)
                ? new RequestModels.RequestIn("track", item.foreignId, item.albumForeignId)
                : new RequestModels.RequestIn("album", item.foreignId, null);
        return call(new Request.Builder().url(base() + "/api/request")
                        .post(RequestBody.create(GSON.toJson(in), JSON)),
                RequestModels.Request.class);
    }

    /**
     * Raw answer of the gate's Deezer song search on the request server ({@code /dion/songsearch}). Any status is
     * returned as is (SongSources decides), except a 401, which signs in again once like {@link #call}.
     */
    public static SongSources.GateResponse gateSongSearch(String term) throws IOException {
        HttpUrl url = HttpUrl.get(base() + "/dion/songsearch").newBuilder()
                .addQueryParameter("q", term)
                .build();
        Request.Builder builder = new Request.Builder().url(url).get();
        String token = RequestsConfig.getToken();
        if (token == null) token = relogin();
        SongSources.GateResponse res = executeRaw(GATE_HTTP, builder, token);
        if (res.code != 401) return res;
        return executeRaw(GATE_HTTP, builder, relogin());
    }

    /**
     * Audiobook search through the gate's Bindery routes: {@code GET <request server>/dion/audiobooks/search}.
     * {@code kind} is "book" or "author"; rows come back as {@link RequestModels.SearchResult} with
     * type book/author, artist (author name for books), year, imageUrl, inLibrary and requested.
     */
    public static List<RequestModels.SearchResult> searchAudiobooks(String term, String kind) throws IOException {
        HttpUrl url = HttpUrl.get(base() + "/dion/audiobooks/search").newBuilder()
                .addQueryParameter("q", term)
                .addQueryParameter("type", kind)
                .build();
        return call(new Request.Builder().url(url).get(), new TypeToken<List<RequestModels.SearchResult>>() {}.getType());
    }

    /** Files an audiobook (or author) request through the gate; Bindery auto-approves mapped accounts. */
    public static RequestModels.Request requestAudiobook(RequestModels.SearchResult item) throws IOException {
        return requestAudiobook(item.type, item.foreignId);
    }

    public static RequestModels.Request requestAudiobook(String kind, String foreignId) throws IOException {
        RequestModels.AudiobookRequestIn in = new RequestModels.AudiobookRequestIn(kind, foreignId);
        return call(new Request.Builder().url(base() + "/dion/audiobooks/request")
                        .post(RequestBody.create(GSON.toJson(in), JSON)),
                RequestModels.Request.class);
    }

    /** The signed-in user's audiobook requests, shaped like Lidseeker's queue rows (source "audiobooks"). */
    public static List<RequestModels.Request> audiobookRequests() throws IOException {
        return call(new Request.Builder().url(base() + "/dion/audiobooks/requests").get(),
                new TypeToken<List<RequestModels.Request>>() {}.getType());
    }

    /** Withdraws one of the signed-in user's pending audiobook requests. */
    public static RequestModels.ActionResult withdrawAudiobook(int id) throws IOException {
        return call(new Request.Builder().url(base() + "/dion/audiobooks/requests/" + id).delete(),
                RequestModels.ActionResult.class);
    }

    /** The current token, for gate covers ({@code /dion/cover/}); null before the first sign-in. */
    @Nullable
    public static String token() {
        return RequestsConfig.getToken();
    }

    public static List<RequestModels.Request> requests() throws IOException {
        return call(new Request.Builder().url(base() + "/api/requests").get(),
                new TypeToken<List<RequestModels.Request>>() {}.getType());
    }

    public static RequestModels.ActionResult retry(int id) throws IOException {
        return call(new Request.Builder().url(base() + "/api/requests/" + id + "/retry")
                .post(RequestBody.create("{}", JSON)), RequestModels.ActionResult.class);
    }

    public static RequestModels.ActionResult remove(int id) throws IOException {
        return call(new Request.Builder().url(base() + "/api/requests/" + id).delete(),
                RequestModels.ActionResult.class);
    }

    private static String base() throws IOException {
        String url = RequestsConfig.getUrl();
        if (url == null) throw new ApiException(0, "No request server");
        return url;
    }

    /** Sends with the stored token; on 401 signs in again once with the stored credentials. */
    private static <T> T call(Request.Builder builder, Type type) throws IOException {
        String token = RequestsConfig.getToken();
        if (token == null) token = relogin();
        try {
            return execute(builder, token, type);
        } catch (ApiException e) {
            if (e.code != 401) throw e;
            return execute(builder, relogin(), type);
        }
    }

    private static String relogin() throws IOException {
        String token = login(base(), RequestsConfig.getUsername(), RequestsConfig.getPassword());
        RequestsConfig.setToken(token);
        return token;
    }

    private static <T> T execute(Request.Builder builder, String token, Type type) throws IOException {
        Request req = builder.header("Authorization", "Bearer " + token).build();
        try (Response res = HTTP.newCall(req).execute()) {
            String text = res.body() != null ? res.body().string() : "";
            if (!res.isSuccessful()) throw new ApiException(res.code(), errorMessage(res.code(), text));
            return GSON.fromJson(text, type);
        }
    }

    private static SongSources.GateResponse executeRaw(OkHttpClient client, Request.Builder builder, String token)
            throws IOException {
        Request req = builder.header("Authorization", "Bearer " + token).build();
        try (Response res = client.newCall(req).execute()) {
            return new SongSources.GateResponse(res.code(), res.body() != null ? res.body().string() : "");
        }
    }

    /**
     * Errors look like FastAPI's {"detail": "..."} (Lidseeker) or {"error": "..."} (the gate / Bindery, where
     * the text can be a whole sentence such as "This book is already in the library."). Fall back to the code.
     */
    private static String errorMessage(int code, @Nullable String body) {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (parsed.isJsonObject()) {
                JsonObject o = parsed.getAsJsonObject();
                for (String key : new String[]{"detail", "error", "message"}) {
                    JsonElement value = o.get(key);
                    if (value != null && value.isJsonPrimitive()) {
                        String text = value.getAsString();
                        if (text != null && !text.trim().isEmpty()) return friendlyError(code, text.trim());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // not JSON
        }
        if (code == 401) return "Wrong username or password";
        if (code == 404) return "Not a Lidseeker server";
        if (code == 429) return "Too many requests, try again shortly";
        if (code == 502 || code == 503) return "Request server unavailable";
        return "Server error " + code;
    }

    private static String friendlyError(int code, String text) {
        if ("rate_limited".equals(text)) return "Too many requests, try again shortly";
        if ("bindery_unavailable".equals(text) || "bindery_error".equals(text)) return "Audiobook service unavailable";
        if ("not_found".equals(text)) return "Not found";
        if ("unauthorized".equals(text)) return "Wrong username or password";
        return text;
    }
}

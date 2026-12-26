package com.eddyizm.tempus.requests;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.eddyizm.tempus.App;
import com.eddyizm.tempus.R;
import com.eddyizm.tempus.util.Preferences;

/**
 * Connection to an optional Lidseeker request server, stored per Subsonic server.
 * The feature is compiled into every flavor but only offered where R.bool.requests_feature_enabled is true.
 */
public final class RequestsConfig {
    private static final String FILE = "requests_server";

    private RequestsConfig() {
    }

    public static boolean featureEnabled(Context context) {
        return context.getResources().getBoolean(R.bool.requests_feature_enabled);
    }

    private static SharedPreferences prefs() {
        return App.getContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static String key(String name) {
        String server = Preferences.getServerId();
        return (server == null ? "default" : server) + "." + name;
    }

    public static boolean isConnected() {
        return getUrl() != null && getUsername() != null && getPassword() != null;
    }

    @Nullable public static String getUrl() { return prefs().getString(key("url"), null); }
    @Nullable public static String getUsername() { return prefs().getString(key("username"), null); }
    @Nullable public static String getPassword() { return prefs().getString(key("password"), null); }
    @Nullable public static String getToken() { return prefs().getString(key("token"), null); }

    /** Last music search type used (artist | album | track); artist is the fastest lookup. */
    public static String getSearchType() { return prefs().getString("search_type", "artist"); }

    public static void setSearchType(String type) { prefs().edit().putString("search_type", type).apply(); }

    /** Last search source: "music" (Lidseeker) or "audiobooks" (the gate's Bindery routes). */
    public static String getSearchSource() { return prefs().getString("search_source", "music"); }

    public static void setSearchSource(String source) { prefs().edit().putString("search_source", source).apply(); }

    /** Last audiobook search type: "book" or "author". */
    public static String getAudiobookSearchType() { return prefs().getString("audiobook_search_type", "book"); }

    public static void setAudiobookSearchType(String type) {
        prefs().edit().putString("audiobook_search_type", type).apply();
    }

    public static void setToken(@Nullable String token) {
        prefs().edit().putString(key("token"), token).apply();
    }

    public static void save(String url, String username, String password, String token) {
        prefs().edit()
                .putString(key("url"), url)
                .putString(key("username"), username)
                .putString(key("password"), password)
                .putString(key("token"), token)
                .apply();
    }

    public static void clear() {
        prefs().edit()
                .remove(key("url")).remove(key("username"))
                .remove(key("password")).remove(key("token"))
                .apply();
    }

    /** "https://host" with no trailing slash; adds https:// when no scheme was typed. */
    public static String normalizeUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (!url.isEmpty() && !url.matches("(?i)^https?://.*")) url = "https://" + url;
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url;
    }
}

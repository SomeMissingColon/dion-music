package com.eddyizm.tempus.requests;

import java.util.ArrayList;
import java.util.List;

/**
 * Merges the Lidseeker music queue and the gate's audiobook queue for the Request tab, newest first.
 * Both servers stamp createdAt as UTC RFC 3339 ("...Z", Bindery may add up to nanoseconds), so
 * normalising the fraction to nine digits makes a plain string compare chronological. Plain Java
 * so it can be unit tested.
 */
public final class RequestQueue {
    private RequestQueue() {
    }

    public static List<RequestModels.Request> merge(List<RequestModels.Request> music,
                                                    List<RequestModels.Request> audiobooks) {
        List<RequestModels.Request> out = new ArrayList<>();
        if (music != null) out.addAll(music);
        if (audiobooks != null) out.addAll(audiobooks);
        // List.sort is stable, so rows with the same timestamp keep Lidseeker's then Bindery's order.
        out.sort((a, b) -> timestampKey(b.createdAt).compareTo(timestampKey(a.createdAt)));
        return out;
    }

    /** UTC RFC 3339 with a fixed nine-digit fraction, for lexical comparison; other input sorts as is. */
    static String timestampKey(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!s.endsWith("Z")) return s;
        String body = s.substring(0, s.length() - 1);
        int dot = body.indexOf('.');
        String seconds = dot < 0 ? body : body.substring(0, dot);
        String fraction = dot < 0 ? "" : body.substring(dot + 1);
        StringBuilder padded = new StringBuilder(fraction);
        while (padded.length() < 9) padded.append('0');
        return seconds + "." + padded.substring(0, 9);
    }
}

package com.eddyizm.tempus.requests;

import java.util.Collections;
import java.util.List;

/**
 * Retry policy for request searches. Lidseeker answers a song search with an empty list when MusicBrainz
 * rejects it (overloaded), so an empty song result is searched again, up to {@link #MAX_ATTEMPTS} in total.
 * Artist and album searches come from Lidarr and run once. Plain Java so it can be unit tested.
 */
public final class SongSearchRetry {
    public static final int MAX_ATTEMPTS = 3;
    static final long DELAY_BEFORE_ATTEMPT_2_MS = 1500;
    static final long DELAY_BEFORE_ATTEMPT_3_MS = 3000;

    public interface Call<T> {
        List<T> get() throws Exception;
    }

    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public interface Listener {
        /** Called before attempt 2 and later (from the calling thread). */
        void onAttempt(int attempt, int maxAttempts);
    }

    public interface Cancelled {
        boolean get();
    }

    public enum Kind { RESULTS, EMPTY, ERROR, CANCELLED }

    public static final class Outcome<T> {
        public final Kind kind;
        public final List<T> items;
        public final int attempts;
        public final Exception error;

        Outcome(Kind kind, List<T> items, int attempts, Exception error) {
            this.kind = kind;
            this.items = items;
            this.attempts = attempts;
            this.error = error;
        }
    }

    private SongSearchRetry() {
    }

    /** Song searches ("track") retry on an empty list; other types don't. */
    public static boolean retries(String type) {
        return "track".equals(type);
    }

    public static int maxAttempts(String type) {
        return retries(type) ? MAX_ATTEMPTS : 1;
    }

    /** Wait before the given attempt (1-based); 0 for the first. */
    public static long delayBefore(int attempt) {
        if (attempt == 2) return DELAY_BEFORE_ATTEMPT_2_MS;
        if (attempt >= 3) return DELAY_BEFORE_ATTEMPT_3_MS;
        return 0;
    }

    public static <T> Outcome<T> run(String type, Call<T> call, Sleeper sleeper, Listener listener, Cancelled cancelled) {
        return run(maxAttempts(type), call, sleeper, listener, cancelled);
    }

    /** Same policy with an explicit attempt limit (e.g. the 2-attempt artist + title phase of a song search). */
    public static <T> Outcome<T> run(int max, Call<T> call, Sleeper sleeper, Listener listener, Cancelled cancelled) {
        for (int attempt = 1; attempt <= max; attempt++) {
            if (attempt > 1) {
                if (cancelled.get()) return new Outcome<>(Kind.CANCELLED, Collections.emptyList(), attempt - 1, null);
                listener.onAttempt(attempt, max);
                try {
                    sleeper.sleep(delayBefore(attempt));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new Outcome<>(Kind.CANCELLED, Collections.emptyList(), attempt - 1, null);
                }
            }
            if (cancelled.get()) return new Outcome<>(Kind.CANCELLED, Collections.emptyList(), attempt - 1, null);
            List<T> items;
            try {
                items = call.get();
            } catch (Exception e) {
                return new Outcome<>(Kind.ERROR, Collections.emptyList(), attempt, e);
            }
            if (items != null && !items.isEmpty()) return new Outcome<>(Kind.RESULTS, items, attempt, null);
        }
        return new Outcome<>(Kind.EMPTY, Collections.emptyList(), max, null);
    }
}

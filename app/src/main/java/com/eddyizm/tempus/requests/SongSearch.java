package com.eddyizm.tempus.requests;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Song search in two phases. Phase A asks for exact artist + title (SongQuery's field query, live and
 * compilation releases left out; an empty answer is asked once more, a verified one is completed by the same
 * query without that filter; at most {@link #PHASE_A_ATTEMPTS} calls, no attempt line). If a row is verified,
 * that list is the answer. Otherwise phase B runs the plain term with the B12 retry policy.
 * Rows are ranked by SongRanker either way. At most 2 + 3 server calls. Plain Java so it can be unit tested.
 */
public final class SongSearch {
    public static final int PHASE_A_ATTEMPTS = 2;
    public static final int MAX_CALLS = PHASE_A_ATTEMPTS + SongSearchRetry.MAX_ATTEMPTS;

    public interface Api {
        List<RequestModels.SearchResult> search(String term) throws Exception;
    }

    public static final class Result {
        /** Ranked rows in {@code outcome.items}; attempts count phase B only (0 when phase A answered). */
        public final SongSearchRetry.Outcome<RequestModels.SearchResult> outcome;
        /** True when a row matched artist + title exactly (no hint needed). */
        public final boolean exact;
        public final int calls;

        Result(SongSearchRetry.Outcome<RequestModels.SearchResult> outcome, boolean exact, int calls) {
            this.outcome = outcome;
            this.exact = exact;
            this.calls = calls;
        }
    }

    private static final SongSearchRetry.Listener SILENT = (attempt, max) -> { };

    private SongSearch() {
    }

    public static Result run(String term, Api api, SongSearchRetry.Sleeper sleeper,
                             SongSearchRetry.Listener listener, SongSearchRetry.Cancelled cancelled) {
        SongQuery.Parsed parsed = SongQuery.parse(term);
        int[] calls = {0};
        if (parsed.hasPhaseA()) {
            SongSearchRetry.Outcome<RequestModels.SearchResult> a = SongSearchRetry.run(PHASE_A_ATTEMPTS, () -> {
                calls[0]++;
                return api.search(parsed.fieldQuery);
            }, sleeper, SILENT, cancelled);
            switch (a.kind) {
                case CANCELLED:
                case ERROR:
                    // an error is the server or the network, not MusicBrainz: phase B would fail the same way
                    return new Result(new SongSearchRetry.Outcome<>(a.kind, a.items, 0, a.error), false, calls[0]);
                case RESULTS:
                    if (SongRanker.anyVerified(a.items, term, parsed.splits)) {
                        List<RequestModels.SearchResult> rows = a.items;
                        if (a.attempts < PHASE_A_ATTEMPTS) {
                            // The filter also drops the original recording when it is on any compilation, which
                            // popular songs always are. With the phase-A call left, ask again without it and
                            // merge; the ranker puts the earliest exact match first.
                            if (!pause(SongSearchRetry.delayBefore(2), sleeper, cancelled)) return cancelledResult(calls[0]);
                            SongSearchRetry.Outcome<RequestModels.SearchResult> loose = SongSearchRetry.run(1, () -> {
                                calls[0]++;
                                return api.search(parsed.looseFieldQuery);
                            }, sleeper, SILENT, cancelled);
                            if (loose.kind == SongSearchRetry.Kind.CANCELLED) return cancelledResult(calls[0]);
                            // empty or failed: the filtered rows are a full answer on their own
                            if (loose.kind == SongSearchRetry.Kind.RESULTS) rows = merge(rows, loose.items);
                        }
                        List<RequestModels.SearchResult> ranked = SongRanker.rank(rows, term, parsed.splits, true);
                        return new Result(new SongSearchRetry.Outcome<>(SongSearchRetry.Kind.RESULTS, ranked, 0, null),
                                true, calls[0]);
                    }
                    break;
                default:
                    break;
            }
            // phase B follows at once: an empty answer already took Lidseeker ~2 s (it waits 1.5 s and asks
            // MusicBrainz again), and the 20 s budget for 5 calls has no room for another pause
        }
        SongSearchRetry.Outcome<RequestModels.SearchResult> b = SongSearchRetry.run("track", () -> {
            calls[0]++;
            return api.search(term);
        }, sleeper, listener, cancelled);
        if (b.kind != SongSearchRetry.Kind.RESULTS) return new Result(b, false, calls[0]);
        // plain results can hold the exact song too (e.g. when phase A was empty): rank and report it the same way
        List<RequestModels.SearchResult> ranked = SongRanker.rank(b.items, term, parsed.splits, true);
        return new Result(new SongSearchRetry.Outcome<>(SongSearchRetry.Kind.RESULTS, ranked, b.attempts, null),
                SongRanker.anyVerified(b.items, term, parsed.splits), calls[0]);
    }

    /** Waits unless cancelled; false when the search was cancelled before or during the wait. */
    private static boolean pause(long millis, SongSearchRetry.Sleeper sleeper, SongSearchRetry.Cancelled cancelled) {
        if (cancelled.get()) return false;
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return !cancelled.get();
    }

    /** {@code first}, then the rows of {@code second} that aren't the same song on the same album. */
    static List<RequestModels.SearchResult> merge(List<RequestModels.SearchResult> first,
                                                  List<RequestModels.SearchResult> second) {
        List<RequestModels.SearchResult> out = new ArrayList<>(first);
        Set<String> seen = new HashSet<>();
        for (RequestModels.SearchResult r : first) seen.add(rowKey(r));
        for (RequestModels.SearchResult r : second) {
            if (seen.add(rowKey(r))) out.add(r);
        }
        return out;
    }

    private static String rowKey(RequestModels.SearchResult r) {
        return SongQuery.normalize(r.title) + "|" + SongQuery.normalize(r.artist) + "|" + r.albumForeignId;
    }

    private static Result cancelledResult(int calls) {
        return new Result(new SongSearchRetry.Outcome<>(SongSearchRetry.Kind.CANCELLED,
                Collections.emptyList(), 0, null), false, calls);
    }
}

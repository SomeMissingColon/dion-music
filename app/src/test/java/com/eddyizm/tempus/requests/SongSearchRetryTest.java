package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.io.IOException;
import java.util.LinkedList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

@RunWith(JUnit4.class)
public class SongSearchRetryTest {

    private static final List<String> EMPTY = Collections.emptyList();
    private static final List<String> HIT = Arrays.asList("Bohemian Rhapsody");

    /** Answers from a script and counts calls. */
    private static final class Script implements SongSearchRetry.Call<String> {
        final Deque<Object> answers = new LinkedList<>();   // allows null answers
        int calls;

        Script(Object... answers) {
            this.answers.addAll(Arrays.asList(answers));
        }

        @SuppressWarnings("unchecked")
        @Override
        public List<String> get() throws Exception {
            calls++;
            Object next = answers.isEmpty() ? EMPTY : answers.poll();
            if (next instanceof Exception) throw (Exception) next;
            return (List<String>) next;
        }
    }

    private final List<Long> sleeps = new ArrayList<>();
    private final List<Integer> attemptLines = new ArrayList<>();
    private final SongSearchRetry.Sleeper sleeper = sleeps::add;
    private final SongSearchRetry.Listener listener = (attempt, max) -> attemptLines.add(attempt);
    private static final SongSearchRetry.Cancelled NEVER = () -> false;

    @Test
    public void resultsOnFirstAttemptMeansOneCall() {
        Script call = new Script(HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.RESULTS, out.kind);
        assertEquals(1, call.calls);
        assertEquals(1, out.attempts);
        assertSame(HIT, out.items);
        assertTrue(sleeps.isEmpty());
        assertTrue(attemptLines.isEmpty());
    }

    @Test
    public void emptyEmptyResultsMeansThreeCallsAndTheResult() {
        Script call = new Script(EMPTY, EMPTY, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.RESULTS, out.kind);
        assertEquals(3, call.calls);
        assertEquals(3, out.attempts);
        assertSame(HIT, out.items);
        assertEquals(Arrays.asList(2, 3), attemptLines);
    }

    @Test
    public void threeEmptiesMeansThreeCallsAndNoResults() {
        Script call = new Script(EMPTY, EMPTY, EMPTY, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.EMPTY, out.kind);
        assertEquals(3, call.calls);
        assertEquals(3, out.attempts);
        assertTrue(out.items.isEmpty());
    }

    @Test
    public void nullListCountsAsEmpty() {
        Script call = new Script(null, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.RESULTS, out.kind);
        assertEquals(2, call.calls);
    }

    @Test
    public void exceptionOnFirstAttemptMeansNoRetryAndError() {
        IOException boom = new IOException("HTTP 502");
        Script call = new Script(boom, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.ERROR, out.kind);
        assertEquals(1, call.calls);
        assertSame(boom, out.error);
        assertTrue(sleeps.isEmpty());
    }

    @Test
    public void exceptionOnLaterAttemptStopsWithError() {
        IOException boom = new IOException("timeout");
        Script call = new Script(EMPTY, boom, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.ERROR, out.kind);
        assertEquals(2, call.calls);
        assertEquals(2, out.attempts);
    }

    @Test
    public void artistAndAlbumEmptyMeansOneCall() {
        for (String type : new String[]{"artist", "album"}) {
            Script call = new Script(EMPTY, HIT);
            SongSearchRetry.Outcome<String> out = SongSearchRetry.run(type, call, sleeper, listener, NEVER);
            assertEquals(type, SongSearchRetry.Kind.EMPTY, out.kind);
            assertEquals(type, 1, call.calls);
            assertEquals(type, 1, out.attempts);
        }
        assertTrue(sleeps.isEmpty());
        assertTrue(attemptLines.isEmpty());
        assertFalse(SongSearchRetry.retries("artist"));
        assertFalse(SongSearchRetry.retries("album"));
        assertTrue(SongSearchRetry.retries("track"));
    }

    @Test
    public void delaysAreExactly1500And3000Ms() {
        Script call = new Script(EMPTY, EMPTY, EMPTY);
        SongSearchRetry.run("track", call, sleeper, listener, NEVER);
        assertEquals(Arrays.asList(1500L, 3000L), sleeps);
        assertEquals(0, SongSearchRetry.delayBefore(1));
        assertEquals(1500, SongSearchRetry.delayBefore(2));
        assertEquals(3000, SongSearchRetry.delayBefore(3));
    }

    @Test
    public void cancelDuringWaitStopsBeforeNextCall() {
        boolean[] cancelled = {false};
        Script call = new Script(EMPTY, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call,
                millis -> cancelled[0] = true, listener, () -> cancelled[0]);
        assertEquals(SongSearchRetry.Kind.CANCELLED, out.kind);
        assertEquals(1, call.calls);
    }

    @Test
    public void cancelAfterFirstAttemptSkipsAttemptLineAndWait() {
        boolean[] cancelled = {false};
        SongSearchRetry.Call<String> call = () -> {
            cancelled[0] = true;   // a newer search started while this one ran
            return EMPTY;
        };
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call, sleeper, listener, () -> cancelled[0]);
        assertEquals(SongSearchRetry.Kind.CANCELLED, out.kind);
        assertTrue(attemptLines.isEmpty());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    public void interruptedSleepCountsAsCancelled() {
        Script call = new Script(EMPTY, HIT);
        SongSearchRetry.Outcome<String> out = SongSearchRetry.run("track", call,
                millis -> {
                    throw new InterruptedException();
                }, listener, NEVER);
        assertEquals(SongSearchRetry.Kind.CANCELLED, out.kind);
        assertEquals(1, call.calls);
        assertTrue(Thread.interrupted());   // flag restored (and cleared here for the next test)
    }
}

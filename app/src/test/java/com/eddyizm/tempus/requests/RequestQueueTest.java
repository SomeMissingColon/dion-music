package com.eddyizm.tempus.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Queue merge for the Request tab: Lidseeker (music) + gate (audiobooks), newest first. */
@RunWith(JUnit4.class)
public class RequestQueueTest {
    private static RequestModels.Request req(int id, String createdAt) {
        RequestModels.Request r = new RequestModels.Request();
        r.id = id;
        r.createdAt = createdAt;
        return r;
    }

    private static List<Integer> ids(List<RequestModels.Request> rows) {
        List<Integer> out = new ArrayList<>();
        for (RequestModels.Request r : rows) out.add(r.id);
        return out;
    }

    @Test
    public void mergeInterleavesBothSourcesByTime() {
        List<RequestModels.Request> music = Arrays.asList(
                req(1, "2026-12-25T20:00:00Z"),
                req(2, "2026-12-25T20:30:00Z"));
        List<RequestModels.Request> books = Arrays.asList(
                req(10, "2026-12-25T20:15:00Z"),
                req(11, "2026-12-25T20:45:00Z"));
        assertEquals(Arrays.asList(11, 2, 10, 1), ids(RequestQueue.merge(music, books)));
    }

    @Test
    public void nullListsAreTolerated() {
        assertEquals(Collections.emptyList(), RequestQueue.merge(null, null));
        assertEquals(Collections.singletonList(1), ids(RequestQueue.merge(null, Collections.singletonList(req(1, null)))));
        assertEquals(Collections.singletonList(1), ids(RequestQueue.merge(Collections.singletonList(req(1, null)), null)));
    }

    @Test
    public void rowsWithoutTimestampGoLastAndKeepTheirOrder() {
        List<RequestModels.Request> music = Arrays.asList(req(1, null), req(2, "2026-12-25T20:00:00Z"));
        List<RequestModels.Request> books = Arrays.asList(req(3, ""), req(4, "2026-12-25T20:05:00Z"), req(5, null));
        assertEquals(Arrays.asList(4, 2, 1, 3, 5), ids(RequestQueue.merge(music, books)));
    }

    @Test
    public void fractionalSecondsSortCorrectlyAgainstWholeSeconds() {
        // Bindery sends nanoseconds; Go omits the fraction when it is zero (Lidseeker).
        assertEquals("2026-12-25T20:00:00.500000000", RequestQueue.timestampKey("2026-12-25T20:00:00.5Z"));
        assertEquals("2026-12-25T20:00:00.014613450", RequestQueue.timestampKey("2026-12-25T20:00:00.01461345Z"));
        assertEquals("2026-12-25T20:00:00.000000000", RequestQueue.timestampKey("2026-12-25T20:00:00Z"));
        List<RequestModels.Request> music = Collections.singletonList(req(1, "2026-12-25T20:00:00Z"));
        List<RequestModels.Request> books = Collections.singletonList(req(2, "2026-12-25T20:00:00.000000001Z"));
        assertEquals(Arrays.asList(2, 1), ids(RequestQueue.merge(music, books)));
    }

    @Test
    public void equalTimestampsKeepMusicThenAudiobooksOrder() {
        List<RequestModels.Request> music = Arrays.asList(req(1, "2026-12-25T20:00:00Z"), req(2, "2026-12-25T20:00:00Z"));
        List<RequestModels.Request> books = Collections.singletonList(req(3, "2026-12-25T20:00:00.000Z"));
        assertEquals(Arrays.asList(1, 2, 3), ids(RequestQueue.merge(music, books)));
    }

    @Test
    public void sourceTellsAudiobookRowsApart() {
        RequestModels.Request music = req(1, null);
        RequestModels.Request book = req(2, null);
        book.source = "audiobooks";
        assertTrue(book.isAudiobook());
        assertTrue(!music.isAudiobook());
    }

    @Test
    public void unknownTimestampFormatsDoNotCrash() {
        assertEquals("not-a-time", RequestQueue.timestampKey("not-a-time"));
        assertEquals("", RequestQueue.timestampKey("   "));
        assertEquals("2026-12-25T20:00:00+00:00", RequestQueue.timestampKey("2026-12-25T20:00:00+00:00"));
        List<RequestModels.Request> rows = RequestQueue.merge(
                Collections.singletonList(req(1, "2026-12-25T20:00:00Z")),
                Collections.singletonList(req(2, "2026-12-25T21:00:00+00:00")));
        assertEquals(2, rows.size());
    }
}

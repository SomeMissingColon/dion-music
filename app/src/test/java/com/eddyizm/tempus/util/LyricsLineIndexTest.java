package com.eddyizm.tempus.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class LyricsLineIndexTest {
    // Billie Jean-like: first line at 29.0 s
    private static final List<Integer> STARTS = Arrays.asList(29_000, 33_500, 46_700, 52_000);

    @Test
    public void beforeFirstLine_strict_highlightsNothing() {
        assertEquals(LyricsLineIndex.NONE, LyricsLineIndex.activeLine(STARTS, 0, false));
        assertEquals(LyricsLineIndex.NONE, LyricsLineIndex.activeLine(STARTS, 5_000, false));
        assertEquals(LyricsLineIndex.NONE, LyricsLineIndex.activeLine(STARTS, 28_999, false));
    }

    @Test
    public void beforeFirstLine_legacy_highlightsFirst() {
        assertEquals(0, LyricsLineIndex.activeLine(STARTS, 5_000, true));
    }

    @Test
    public void exactlyAtStart_isThatLine() {
        assertEquals(0, LyricsLineIndex.activeLine(STARTS, 29_000, false));
        assertEquals(2, LyricsLineIndex.activeLine(STARTS, 46_700, false));
    }

    @Test
    public void betweenLines_isEarlierLine() {
        assertEquals(1, LyricsLineIndex.activeLine(STARTS, 40_000, false));
        assertEquals(2, LyricsLineIndex.activeLine(STARTS, 49_000, false));
    }

    @Test
    public void afterLastLine_isLastLine() {
        assertEquals(3, LyricsLineIndex.activeLine(STARTS, 300_000, false));
        assertEquals(3, LyricsLineIndex.activeLine(STARTS, 300_000, true));
    }

    @Test
    public void lineWithoutStart_countsAsReached() {
        List<Integer> starts = Arrays.asList(null, 10_000, null, 20_000);
        assertEquals(0, LyricsLineIndex.activeLine(starts, 0, false));
        assertEquals(2, LyricsLineIndex.activeLine(starts, 15_000, false));
    }

    @Test
    public void emptyOrNull_isNone() {
        assertEquals(LyricsLineIndex.NONE, LyricsLineIndex.activeLine(Collections.emptyList(), 1_000, true));
        assertEquals(LyricsLineIndex.NONE, LyricsLineIndex.activeLine(null, 1_000, false));
    }
}

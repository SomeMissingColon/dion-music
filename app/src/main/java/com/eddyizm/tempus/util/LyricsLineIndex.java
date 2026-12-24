package com.eddyizm.tempus.util;

import java.util.List;

/** Picks the synced lyric line that is active at a playback position. No Android dependencies. */
public final class LyricsLineIndex {
    /** Returned when no line is active (empty list, or before the first timestamp in strict mode). */
    public static final int NONE = -1;

    private LyricsLineIndex() {
    }

    /**
     * Index of the last line whose start is at or before {@code positionMs}. A line without a start
     * counts as already reached. Before the first timed line the result is {@link #NONE}, or line 0
     * when {@code highlightFirstBeforeStart} is set (the stock behaviour).
     */
    public static int activeLine(List<Integer> starts, long positionMs, boolean highlightFirstBeforeStart) {
        if (starts == null || starts.isEmpty()) return NONE;
        int idx = highlightFirstBeforeStart ? 0 : NONE;
        for (int i = 0; i < starts.size(); i++) {
            Integer start = starts.get(i);
            if (start != null && start > positionMs) break;
            idx = i;
        }
        return idx;
    }
}

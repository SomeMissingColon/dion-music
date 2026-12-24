package com.eddyizm.tempus.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Plans a "start with a window, then fill in the rest" queue start for a long song list.
 *
 * Playback starts on the window [from, to) of the full list, which is the same 100-song window
 * the tap-to-play path has always used, so the tapped song starts as fast as before. The rest of
 * the list is then inserted in steps so the queue always holds one contiguous run [lo, hi) of
 * the full list, in list order: songs after the window are appended first (nearest first), then
 * songs before it are inserted at the top (nearest first). When every step is applied the queue
 * holds the whole list.
 *
 * Pure index arithmetic with no Android types, so it is unit tested directly.
 */
public final class QueueWindowPlan {

    /** One insert: full-list items [srcStart, srcEnd) go to queue index {@link #insertAt}. */
    public static final class Step {
        public final int srcStart;
        public final int srcEnd;
        /** Queue index to insert at, counted against the run [loBefore, hiBefore). */
        public final int insertAt;
        /** The run the queue must hold for this step to apply. */
        public final int loBefore;
        public final int hiBefore;

        Step(int srcStart, int srcEnd, int insertAt, int loBefore, int hiBefore) {
            this.srcStart = srcStart;
            this.srcEnd = srcEnd;
            this.insertAt = insertAt;
            this.loBefore = loBefore;
            this.hiBefore = hiBefore;
        }

        public int count() {
            return srcEnd - srcStart;
        }

        public int loAfter() {
            return Math.min(loBefore, srcStart);
        }

        public int hiAfter() {
            return Math.max(hiBefore, srcEnd);
        }

        @Override
        public String toString() {
            return "[" + srcStart + "," + srcEnd + ")@" + insertAt;
        }
    }

    public final int size;
    /** Window start in the full list (inclusive). */
    public final int from;
    /** Window end in the full list (exclusive). */
    public final int to;
    /** The tapped item's index inside the window. */
    public final int startIndex;

    private QueueWindowPlan(int size, int from, int to, int startIndex) {
        this.size = size;
        this.from = from;
        this.to = to;
        this.startIndex = startIndex;
    }

    /**
     * The window around {@code position}: up to {@code pre} items before it and {@code limit}
     * items in all, the same bounds as {@link MusicUtil#limitPlayableMedia}. A list no longer
     * than {@code limit} is its own window.
     */
    public static QueueWindowPlan around(int size, int position, int limit, int pre) {
        if (size < 0) throw new IllegalArgumentException("size " + size);
        if (limit <= 0) throw new IllegalArgumentException("limit " + limit);
        int pos = Math.max(0, Math.min(position, Math.max(0, size - 1)));
        if (size <= limit) return new QueueWindowPlan(size, 0, size, pos);

        int from = pos < pre ? 0 : pos - pre;
        int to = Math.min(from + limit, size);
        return new QueueWindowPlan(size, from, to, pos - from);
    }

    public int windowSize() {
        return to - from;
    }

    public boolean needsFill() {
        return from > 0 || to < size;
    }

    /**
     * The inserts that turn the window into the whole list, at most {@code batchSize} items each,
     * in the order they must be applied.
     */
    public List<Step> steps(int batchSize) {
        if (batchSize <= 0) throw new IllegalArgumentException("batchSize " + batchSize);
        if (!needsFill()) return Collections.emptyList();

        List<Step> steps = new ArrayList<>();
        int lo = from;
        int hi = to;

        // After the window: appended to the end of the run, nearest songs first.
        while (hi < size) {
            int end = Math.min(hi + batchSize, size);
            steps.add(new Step(hi, end, hi - lo, lo, hi));
            hi = end;
        }

        // Before the window: inserted at the top of the run, nearest songs first.
        while (lo > 0) {
            int start = Math.max(lo - batchSize, 0);
            steps.add(new Step(start, lo, 0, lo, hi));
            lo = start;
        }

        return steps;
    }
}

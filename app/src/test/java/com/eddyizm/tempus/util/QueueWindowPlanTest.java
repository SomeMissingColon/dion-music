package com.eddyizm.tempus.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import com.eddyizm.tempus.subsonic.models.Child;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class QueueWindowPlanTest {

    private static final int LIMIT = Constants.PLAYABLE_MEDIA_LIMIT;
    private static final int PRE = Constants.PRE_PLAYABLE_MEDIA;

    /**
     * Plays the plan against a list standing in for the player queue: starts on the window,
     * checks before each step that the queue holds the run the step expects, applies the insert,
     * and follows the tapped song as inserts above it shift its index.
     */
    private static List<Integer> simulate(QueueWindowPlan plan, int batch, int tapped) {
        List<Integer> queue = new ArrayList<>();
        for (int i = plan.from; i < plan.to; i++) queue.add(i);
        int current = plan.startIndex;
        assertEquals(tapped, (int) queue.get(current));

        for (QueueWindowPlan.Step step : plan.steps(batch)) {
            assertTrue("batch too big: " + step, step.count() > 0 && step.count() <= batch);
            assertEquals(step.hiBefore - step.loBefore, queue.size());
            assertEquals(step.loBefore, (int) queue.get(0));
            assertEquals(step.hiBefore - 1, (int) queue.get(queue.size() - 1));

            List<Integer> items = new ArrayList<>();
            for (int i = step.srcStart; i < step.srcEnd; i++) items.add(i);
            queue.addAll(step.insertAt, items);
            if (step.insertAt <= current) current += items.size();

            assertEquals(tapped, (int) queue.get(current));
            for (int i = 0; i < queue.size(); i++) {
                assertEquals("run not contiguous after " + step, step.loAfter() + i, (int) queue.get(i));
            }
            assertEquals(step.hiAfter() - step.loAfter(), queue.size());
        }
        return queue;
    }

    private static void assertWholeList(List<Integer> queue, int size) {
        assertEquals(size, queue.size());
        for (int i = 0; i < size; i++) assertEquals(i, (int) queue.get(i));
    }

    @Test
    public void bigPlaylistRow9_startsOnFirst100ThenAppendsTheRest() {
        QueueWindowPlan plan = QueueWindowPlan.around(566, 8, LIMIT, PRE);

        assertEquals(0, plan.from);
        assertEquals(100, plan.to);
        assertEquals(8, plan.startIndex);
        assertTrue(plan.needsFill());

        List<QueueWindowPlan.Step> steps = plan.steps(200);
        assertEquals("[100,300)@100", steps.get(0).toString());
        assertEquals("[300,500)@300", steps.get(1).toString());
        assertEquals("[500,566)@500", steps.get(2).toString());
        assertEquals(3, steps.size());

        assertWholeList(simulate(plan, 200, 8), 566);
    }

    @Test
    public void bigPlaylistRow560_insertsEverythingBeforeTheWindowNearestFirst() {
        QueueWindowPlan plan = QueueWindowPlan.around(566, 559, LIMIT, PRE);

        assertEquals(544, plan.from);
        assertEquals(566, plan.to);
        assertEquals(15, plan.startIndex);

        List<QueueWindowPlan.Step> steps = plan.steps(200);
        assertEquals("[344,544)@0", steps.get(0).toString());
        assertEquals("[144,344)@0", steps.get(1).toString());
        assertEquals("[0,144)@0", steps.get(2).toString());
        assertEquals(3, steps.size());

        List<Integer> queue = simulate(plan, 200, 559);
        assertWholeList(queue, 566);
        // Previous from the tapped song is the row above it in the playlist.
        assertEquals(558, (int) queue.get(queue.indexOf(559) - 1));
    }

    @Test
    public void middleOfTheList_fillsBothSidesInOrder() {
        QueueWindowPlan plan = QueueWindowPlan.around(231, 120, LIMIT, PRE);

        assertEquals(105, plan.from);
        assertEquals(205, plan.to);
        assertEquals(15, plan.startIndex);

        List<QueueWindowPlan.Step> steps = plan.steps(200);
        assertEquals("[205,231)@100", steps.get(0).toString());
        assertEquals("[0,105)@0", steps.get(1).toString());

        assertWholeList(simulate(plan, 200, 120), 231);
    }

    @Test
    public void shortList_isItsOwnWindowWithNothingToFill() {
        QueueWindowPlan plan = QueueWindowPlan.around(39, 0, LIMIT, PRE);

        assertEquals(0, plan.from);
        assertEquals(39, plan.to);
        assertEquals(0, plan.startIndex);
        assertFalse(plan.needsFill());
        assertTrue(plan.steps(200).isEmpty());
    }

    @Test
    public void exactlyTheLimit_needsNoFill() {
        QueueWindowPlan plan = QueueWindowPlan.around(LIMIT, LIMIT - 1, LIMIT, PRE);

        assertFalse(plan.needsFill());
        assertEquals(LIMIT - 1, plan.startIndex);
    }

    @Test
    public void oneOverTheLimit_fillsTheLastSong() {
        QueueWindowPlan plan = QueueWindowPlan.around(LIMIT + 1, 0, LIMIT, PRE);

        assertEquals(1, plan.steps(200).size());
        assertWholeList(simulate(plan, 200, 0), LIMIT + 1);
    }

    @Test
    public void everyPositionAndSeveralBatchSizes_endWithTheWholeListInOrder() {
        int[] sizes = {101, 150, 231, 566, 1203};
        int[] batches = {1, 7, 100, 200, 500, 5000};
        for (int size : sizes) {
            for (int batch : batches) {
                for (int pos = 0; pos < size; pos += (size > 300 ? 13 : 1)) {
                    QueueWindowPlan plan = QueueWindowPlan.around(size, pos, LIMIT, PRE);
                    // Same bounds as limitPlayableMedia: near the end the window is shorter.
                    assertTrue(plan.windowSize() <= LIMIT);
                    assertTrue(plan.from <= pos && pos < plan.to);
                    assertWholeList(simulate(plan, batch, pos), size);
                }
            }
        }
    }

    @Test
    public void windowMatchesLimitPlayableMedia() {
        List<Child> songs = new ArrayList<>();
        for (int i = 0; i < 566; i++) songs.add(mock(Child.class));

        for (int pos : new int[]{0, 8, 14, 15, 16, 300, 465, 466, 500, 559, 565}) {
            QueueWindowPlan plan = QueueWindowPlan.around(songs.size(), pos, LIMIT, PRE);
            List<Child> limited = MusicUtil.limitPlayableMedia(songs, pos);

            assertEquals(plan.windowSize(), limited.size());
            assertSame(songs.get(plan.from), limited.get(0));
            assertSame(songs.get(plan.to - 1), limited.get(limited.size() - 1));
            assertSame(songs.get(pos), limited.get(plan.startIndex));
        }
    }

    @Test
    public void positionOutOfRange_isClamped() {
        QueueWindowPlan pastTheEnd = QueueWindowPlan.around(566, 9999, LIMIT, PRE);
        assertEquals(565, pastTheEnd.from + pastTheEnd.startIndex);
        assertEquals(0, QueueWindowPlan.around(566, -3, LIMIT, PRE).startIndex);
        assertEquals(0, QueueWindowPlan.around(0, 0, LIMIT, PRE).windowSize());
    }

    @Test(expected = IllegalArgumentException.class)
    public void zeroBatch_isRejected() {
        QueueWindowPlan.around(566, 8, LIMIT, PRE).steps(0);
    }
}

package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** How closely the Timeline is recorded: what each level asks for, and what it keeps. */
public class DetailTest {
    private static Detail.Plan plan(int level) { return new Detail.Plan(level, Power.OFF); }

    @Test
    public void closerLevelByLevel() {
        for (int i = Detail.LOW; i < Detail.HIGH; i++) {
            Detail.Plan a = plan(i), b = plan(i + 1);
            assertTrue(a.movingMs > b.movingMs && a.movingM > b.movingM && a.stillMs > b.stillMs && a.stillM > b.stillM);
        }
        // Medium is how it was before there was a choice
        Detail.Plan m = plan(Detail.MEDIUM);
        assertEquals(Power.MOVING_MS[Power.OFF], m.movingMs);
        assertEquals(Power.STILL_MS[Power.OFF], m.stillMs);
        assertEquals(Power.STILL_AFTER[Power.OFF], m.stillAfter);
        assertEquals(Power.MOVING_M[Power.OFF], m.movingM, 0);
        assertEquals(Power.STILL_M[Power.OFF], m.stillM, 0);
        // two positions fit in before it counts as staying, or a slow level would never see a move
        for (int i = Detail.LOW; i <= Detail.HIGH; i++) assertTrue(plan(i).stillAfter >= 3 * plan(i).movingMs);
    }

    @Test
    public void powerSavingComesOnTop() {
        for (int s = Power.SAVING; s <= Power.SUPER; s++) {
            for (int i = Detail.LOW; i <= Detail.HIGH; i++) {
                Detail.Plan p = new Detail.Plan(i, s);
                assertFalse(p.close);
                assertTrue(p.movingMs >= Power.MOVING_MS[s] && p.movingMs >= plan(i).movingMs && p.stillAfter >= 3 * p.movingMs);
            }
            assertEquals("saving is the same for Medium and High", new Detail.Plan(Detail.MEDIUM, s).movingMs, new Detail.Plan(Detail.HIGH, s).movingMs);
        }
        assertEquals(3 * 60_000, new Detail.Plan(Detail.LOW, Power.SAVING).movingMs);
    }

    /** Points kept of a drive with one position every `every` seconds, at `speed` metres a second. */
    private static int kept(Detail.Plan p, int seconds, int every, float speed, int turnEvery) {
        int n = 0, last = -1000;
        for (int t = 0; t < seconds; t += every)
            if (p.takes((t - last) * 1000L, (t - last) * speed, 5, 5, turnEvery > 0 && t / turnEvery != last / turnEvery)) { n++; last = t; }
        return n;
    }

    @Test
    public void whatHighKeeps() {
        Detail.Plan h = plan(Detail.HIGH);
        assertEquals("a straight road: one in ten seconds", 60, kept(h, 600, 5, 25, 0));
        assertTrue("streets: one at each turn too", kept(h, 600, 5, 10, 35) > 65);
        assertEquals("in front of a red light: one a minute", 10, kept(h, 600, 5, 0, 0));
        assertEquals("a phone that says it every second", 60, kept(h, 600, 1, 25, 0));
        assertFalse("a cell tower between good ones", h.takes(20_000, 400, 800, 5, false));
        assertTrue("... which is better than nothing in a tunnel", h.takes(50_000, 400, 800, 5, false));
        assertTrue("the first good one after a rough one", h.takes(2_000, 100, 5, 60, false));
        assertFalse("the same moment twice", h.takes(0, 0, 5, 60, true));
    }

    @Test
    public void theOthersAsBefore() {
        for (int i = Detail.LOW; i <= Detail.MEDIUM; i++) {
            Detail.Plan p = plan(i);
            assertFalse(p.takes(14_000, 500, 5, 5, true));
            assertTrue(p.takes(14_000, 0, 4, 5, false));
            assertTrue(p.takes(15_000, 0, 900, 5, false));
        }
    }
}

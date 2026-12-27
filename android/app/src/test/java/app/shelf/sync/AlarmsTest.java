package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlarmManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;

import java.util.Calendar;
import java.util.TimeZone;

/** Alarms: when the next one is, what happens at that moment, and after a restart. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AlarmsTest {
    private static final long MIN = 60_000;
    private Context c;

    @Before
    public void setUp() {
        c = RuntimeEnvironment.getApplication();
        ShadowAlarmManager.setCanScheduleExactAlarms(true);
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Dubai"));
    }

    private static JSONObject alarm(String time, String repeat, long due) throws Exception {
        return new JSONObject().put("id", 1).put("time", time).put("label", "Up").put("pic", 0).put("repeat", repeat).put("chain", new JSONArray()).put("on", true).put("tone", 3).put("snooze", 5).put("level", 1).put("due", due);
    }

    private static JSONObject state(JSONObject... l) throws Exception {
        JSONArray a = new JSONArray();
        for (JSONObject x : l) a.put(x);
        return new JSONObject().put("alarms", a).put("queue", new JSONArray());
    }

    private JSONObject now() throws Exception { return new JSONObject(AlarmClock.read(c)); }
    private ShadowAlarmManager.ScheduledAlarm next() { return shadowOf(c.getSystemService(AlarmManager.class)).peekNextScheduledAlarm(); }
    private Intent rings() { return shadowOf((Application) c).getNextStartedService(); }

    @Test
    public void theRightDay() throws Exception {
        Calendar d = Calendar.getInstance();
        d.set(2026, Calendar.DECEMBER, 27, 8, 0, 0); // a Sunday
        d.set(Calendar.MILLISECOND, 0);
        long now = d.getTimeInMillis(), day = 24 * 60 * MIN;
        assertEquals("later today", now + 30 * MIN, AlarmClock.next(alarm("08:30", "", 0), now));
        assertEquals("tomorrow", now + day - 60 * MIN, AlarmClock.next(alarm("07:00", "", 0), now));
        assertEquals("this very minute is tomorrow's", now + day, AlarmClock.next(alarm("08:00", "", 0), now));
        assertEquals("Monday", now + day - 60 * MIN, AlarmClock.next(alarm("07:00", "12345", 0), now));
        assertEquals("Sundays only, and today's is over", now + 7 * day - 60 * MIN, AlarmClock.next(alarm("07:00", "0", 0), now));
    }

    @Test
    public void ringsAndSetsTheNext() throws Exception {
        long now = System.currentTimeMillis();
        AlarmClock.store(c, state(alarm("06:00", "0123456", now + 5 * MIN), alarm("07:00", "", now + 9 * MIN)));
        assertEquals("the first one wakes the phone", now + 5 * MIN, next().getTriggerAtMs());
        assertNull(rings());

        AlarmClock.store(c, state(alarm("06:00", "0123456", now - 100), alarm("07:00", "", now - 50), alarm("05:00", "", now - 90 * MIN)));
        AlarmClock.refresh(c, AlarmClock.FIRE);
        JSONArray l = now().getJSONArray("alarms");
        assertEquals("both, and not the one from long ago", 2, now().getJSONArray("queue").length());
        assertTrue("every day: on again", l.getJSONObject(0).getBoolean("on") && l.getJSONObject(0).getLong("due") > now);
        assertFalse("once: done", l.getJSONObject(1).getBoolean("on"));
        assertFalse(l.getJSONObject(2).getBoolean("on"));
        assertEquals(AlarmSound.class.getName(), rings().getComponent().getClassName());
        assertEquals(l.getJSONObject(0).getLong("due"), next().getTriggerAtMs());
    }

    @Test
    public void afterARestart() throws Exception {
        long now = System.currentTimeMillis();
        AlarmClock.store(c, state(alarm("06:00", "", now - 100)));
        AlarmClock.refresh(c, Intent.ACTION_LOCKED_BOOT_COMPLETED);
        assertNull("Android allows no sound from here", rings());
        assertNotNull(next());
        assertTrue("so it rings in two seconds", next().getTriggerAtMs() < now + 10_000);
    }

    @Test
    public void timer() throws Exception {
        long now = System.currentTimeMillis();
        AlarmClock.store(c, state().put("timerTone", 5).put("timer", new JSONObject().put("end", now + 10 * MIN)));
        assertEquals(now + 10 * MIN, next().getTriggerAtMs());
        AlarmClock.toggleTimer(c);
        assertNull("paused", next());
        assertTrue(Math.abs(now().getJSONObject("timer").getLong("left") - 10 * MIN) < 5_000);
        AlarmClock.toggleTimer(c);
        assertNotNull(next());
        AlarmClock.store(c, now().put("timer", new JSONObject().put("end", now - 1)));
        AlarmClock.refresh(c, AlarmClock.FIRE);
        assertEquals(5, now().getJSONArray("queue").getJSONObject(0).getInt("tone"));
        assertNull(now().optJSONObject("timer"));
    }

    @Test
    public void everySoundIsThere() {
        for (int i = 0; i < 9; i++) assertTrue(c.getResources().openRawResourceFd(AlarmSound.resource(i)).getLength() > 10_000);
        assertEquals("a sound from a later version", AlarmSound.resource(0), AlarmSound.resource(42));
    }

    @Test
    public void inTheMenu() {
        assertEquals("go-do-alarms", Go.find(c, "do:alarms").id());
        Go.run(c, "do:alarms");
        assertEquals(AlarmsActivity.class.getName(), shadowOf((Application) c).getNextStartedActivity().getComponent().getClassName());
    }
}

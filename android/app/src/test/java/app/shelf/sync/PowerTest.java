package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

/** Power saving: how often things run at each level, and choosing one. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PowerTest {
    private Context c;

    @Before
    public void setUp() { c = RuntimeEnvironment.getApplication(); }

    @Test
    public void slowerLevelByLevel() {
        assertEquals(15, Power.syncMinutes(Power.OFF, 15));
        assertEquals(60, Power.syncMinutes(Power.SAVING, 15));
        assertEquals(360, Power.syncMinutes(Power.SUPER, 15));
        assertEquals("a folder you set to once a day stays so", 1440, Power.syncMinutes(Power.SUPER, 1440));
        for (int i = Power.OFF; i <= Power.SUPER; i++) assertEquals("only by hand stays so", 0, Power.syncMinutes(i, 0));
        for (int i = Power.OFF; i < Power.SUPER; i++) {
            assertTrue(Power.MOVING_MS[i] < Power.MOVING_MS[i + 1] && Power.STILL_MS[i] <= Power.STILL_MS[i + 1] && Power.UPLOAD_EVERY[i] < Power.UPLOAD_EVERY[i + 1]);
            // two positions fit in before it counts as staying, or a slow level would never see a move
            assertTrue(Power.STILL_AFTER[i + 1] >= 3 * Power.MOVING_MS[i + 1]);
        }
    }

    @Test
    public void offUntilChosen() {
        assertEquals(Power.OFF, Power.level(c));
        c.getSharedPreferences("power", Context.MODE_PRIVATE).edit().putInt("level", 9).commit();
        assertEquals("a level from a later version", Power.SUPER, Power.level(c));
    }

    private static void all(View v, List<View> out) {
        out.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) all(((ViewGroup) v).getChildAt(i), out);
    }

    private static View card(AlertDialog d, String name) {
        List<View> l = new ArrayList<>();
        all(d.getWindow().getDecorView(), l);
        for (View v : l) if (v.isClickable() && String.valueOf(v.getContentDescription()).startsWith(name)) return v;
        throw new AssertionError("no " + name);
    }

    @Test
    public void oneTapChooses() {
        Activity a = Robolectric.buildActivity(Activity.class).setup().get();
        int[] told = {0};
        Power.choose(a, () -> told[0]++);
        AlertDialog d = (AlertDialog) ShadowAlertDialog.getLatestDialog();
        List<View> l = new ArrayList<>();
        all(d.getWindow().getDecorView(), l);
        StringBuilder said = new StringBuilder();
        for (View v : l) if (v instanceof TextView) said.append(((TextView) v).getText()).append('\n');
        assertTrue(said.toString(), said.toString().contains("Never slowed: the panic button"));
        assertTrue(card(d, "Off").getContentDescription().toString().startsWith("Off, chosen"));
        try { card(d, "Super saving").performClick(); } catch (IllegalStateException e) { /* no WorkManager in this test */ }
        ShadowLooper.idleMainLooper();
        assertEquals(Power.SUPER, Power.level(c));
        assertFalse(d.isShowing());
        assertEquals(1, told[0]);
        assertNotEquals(Power.icon(Power.OFF), Power.icon(Power.SUPER));
        assertTrue(ClipWatch.state(c).equals("Off"));

        Power.choose(a, () -> told[0]++);
        d = (AlertDialog) ShadowAlertDialog.getLatestDialog();
        card(d, "Super saving, chosen").performClick();
        assertEquals("the same again changes nothing", 1, told[0]);
    }
}

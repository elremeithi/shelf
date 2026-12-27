package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSettings;

/** The code in the middle of the screen. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CodePopTest {
    private final Context c = RuntimeEnvironment.getApplication();

    @Before public void before() { ShadowSettings.setCanDrawOverlays(true); }
    @After public void after() { CodePop.close(); }

    private static TextView find(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return (TextView) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            TextView t = find(((ViewGroup) v).getChildAt(i), text);
            if (t != null) return t;
        }
        return null;
    }

    private View shows(boolean copied) throws Exception {
        CodePop.show(c, "482913", "Bank", "Your code is 482913", copied, 0);
        for (int i = 0; i < 100 && CodePop.shown == null; i++) { Thread.sleep(20); Shadows.shadowOf(Looper.getMainLooper()).idle(); }
        return CodePop.shown;
    }

    @Test
    public void copiesAndGoes() throws Exception {
        View v = shows(false);
        assertNotNull(v);
        assertNotNull(find(v, "482 913"));
        find(v, "Copy").performClick();
        assertNull(CodePop.shown);
        assertEquals("482913", c.getSystemService(android.content.ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString());
    }

    @Test
    public void dismissed() throws Exception {
        View v = shows(true);
        assertNotNull(find(v, "Copy again"));
        find(v, "Dismiss").performClick();
        assertNull(CodePop.shown);
        v = shows(false);
        v.performClick(); // at once: that tap was meant for something else
        assertNotNull(CodePop.shown);
        Thread.sleep(520);
        v.performClick();
        assertNull(CodePop.shown);
    }

    @Test
    public void onlyWhenWanted() throws Exception {
        Codes.sp(c).edit().putBoolean("pop", false).commit();
        assertNull(shows(false));
        assertFalse(CodePop.on(c));
        Codes.sp(c).edit().putBoolean("pop", true).commit();
        ShadowSettings.setCanDrawOverlays(false);
        assertNull(shows(false));
        assertTrue(CodePop.on(c));
        ShadowSettings.setCanDrawOverlays(true);
        org.robolectric.android.controller.ActivityController<CodesActivity> a = org.robolectric.Robolectric.buildActivity(CodesActivity.class).setup();
        assertNull(shows(false)); // RaidPilot's own screen is in front
        a.pause();
        assertNotNull(shows(false));
        a.resume();
        assertNull(CodePop.shown);
        a.destroy();
    }
}

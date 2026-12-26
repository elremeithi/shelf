package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class NavigateTest {
    private static Navigate.To to(String json) throws Exception { return Navigate.of(new JSONObject(json)); }

    @Test
    public void linksThatStartTheWayThere() throws Exception {
        Navigate.To t = to("{\"name\":\"City Clinic & Co\",\"lat\":25.197197,\"lon\":55.274376}");
        assertEquals("google.navigation:q=25.197197,55.274376&mode=d", Navigate.link(t, Navigate.VELA, true));
        assertEquals("https://waze.com/ul?ll=25.197197,55.274376&navigate=yes", Navigate.link(t, "com.waze", true));
        assertEquals("geo:25.197197,55.274376?q=25.197197,55.274376%28City%20Clinic%20%26%20Co%29", Navigate.link(t, "app.organicmaps", false));
        assertEquals("google.navigation:q=-33.850000,151.200000&mode=w", Navigate.link(to("{\"lat\":-33.85,\"lon\":151.2,\"mode\":\"w\"}"), "x", true));
        assertEquals("google.navigation:q=1.000000,2.000000&mode=d", Navigate.link(to("{\"lat\":1,\"lon\":2,\"mode\":\"&x=\"}"), "x", true));
    }

    @Test
    public void anAddressWithoutAPosition() throws Exception {
        Navigate.To t = to("{\"name\":\"Grandma\",\"address\":\"1 Example St, Town & Co\"}");
        assertFalse(t.located());
        assertTrue(t.usable());
        assertEquals("google.navigation:q=1%20Example%20St%2C%20Town%20%26%20Co&mode=d", Navigate.link(t, "x", true));
        assertEquals("https://waze.com/ul?q=1%20Example%20St%2C%20Town%20%26%20Co&navigate=yes", Navigate.link(t, "com.waze", true));
        assertEquals("geo:0,0?q=1%20Example%20St%2C%20Town%20%26%20Co", Navigate.link(t, "x", false));
        assertFalse(to("{\"name\":\"Nowhere\"}").usable());
        assertFalse(to("{\"lat\":91,\"lon\":2}").usable());
    }
}

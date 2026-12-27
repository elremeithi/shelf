package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Keeping WireGuard on: what a look does. */
public class WireguardTest {
    private static final class Fake implements Wireguard.Phone {
        boolean up, online = true, obeys = true;
        Wireguard.Reach asks = Wireguard.Reach.ANSWERS, after = Wireguard.Reach.ANSWERS;
        final List<String> did = new ArrayList<>();
        @Override public boolean up() { return up; }
        @Override public boolean online() { return online; }
        @Override public Wireguard.Reach asks() { return asks; }
        @Override public void send(String what) {
            did.add(what);
            if (!obeys) return;
            if (what.equals("STOP_TUNNEL")) up = false;
            if (what.equals("START_TUNNEL")) { up = true; asks = after; }
        }
        @Override public boolean waits(boolean want) { return up == want; }
    }

    @Test
    public void startsItWhenItsOff() {
        Fake f = new Fake();
        assertEquals(Wireguard.End.STARTED, Wireguard.look(f, false, false, false));
        assertEquals(Wireguard.End.ON, Wireguard.look(f, false, false, false));
        assertEquals("a tunnel that works is left alone", List.of("START_TUNNEL"), f.did);
        f = new Fake();
        f.obeys = false;
        assertEquals(Wireguard.End.REFUSED, Wireguard.look(f, false, false, false));
        f = new Fake();
        f.online = false;
        assertEquals(Wireguard.End.OFFLINE, Wireguard.look(f, false, false, false));
        assertTrue(f.did.isEmpty());
    }

    @Test
    public void offAndOnWhenItsStuck() {
        Fake f = new Fake();
        f.up = true;
        f.asks = Wireguard.Reach.SILENT;
        assertEquals(Wireguard.End.RESTARTED, Wireguard.look(f, false, false, false));
        assertEquals(List.of("STOP_TUNNEL", "START_TUNNEL"), f.did);
        f = new Fake();
        f.up = true;
        f.asks = f.after = Wireguard.Reach.SILENT;
        assertEquals(Wireguard.End.SILENT, Wireguard.look(f, false, false, true));
        assertTrue("not over and over", f.did.isEmpty());
        assertEquals(Wireguard.End.SILENT, Wireguard.look(f, false, false, false));
        f.did.clear();
        f.online = false;
        assertEquals("no internet isn't the tunnel's fault", Wireguard.End.ON, Wireguard.look(f, false, false, false));
        f.online = true;
        f.asks = Wireguard.Reach.CANT_TELL;
        assertEquals(Wireguard.End.ON, Wireguard.look(f, false, false, false));
        assertTrue(f.did.isEmpty());
        assertEquals("by hand", Wireguard.End.RESTARTED, Wireguard.look(f, false, true, true));
    }

    @Test
    public void autoTunnelDecides() {
        Fake f = new Fake();
        assertEquals(Wireguard.End.AUTO, Wireguard.look(f, true, false, false));
        assertEquals(List.of("START_AUTO_TUNNEL"), f.did);
    }

    @Test
    public void addresses() {
        assertEquals(80, Wireguard.address("10.0.0.1").getPort());
        assertEquals(8080, Wireguard.address(" 10.0.0.1:8080 ").getPort());
        assertEquals(443, Wireguard.address("https://hub.example.com/x?y").getPort());
        assertEquals("hub.example.com", Wireguard.address("https://hub.example.com/x?y").getHostString());
        assertEquals("fd00::1", Wireguard.address("[fd00::1]:81").getHostString());
        assertEquals("fd00::1", Wireguard.address("fd00::1").getHostString());
        assertNull(Wireguard.address(""));
        assertNull(Wireguard.address("10.0.0.1:x"));
        assertEquals(Wireguard.Reach.ANSWERS, Wireguard.reach(new java.net.ConnectException("failed to connect: ECONNREFUSED (Connection refused)")));
        assertEquals(Wireguard.Reach.SILENT, Wireguard.reach(new java.net.SocketTimeoutException("x")));
        assertEquals(Wireguard.Reach.CANT_TELL, Wireguard.reach(new java.net.SocketException("Binding socket to network failed: EPERM")));
    }
}

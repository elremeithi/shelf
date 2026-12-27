package app.shelf.sync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;

/** The phone's sender against the test server of s71-hub's apps/shelf/transfer, which starts it (TestJava). */
public final class TransferRun {
    private static byte[] file(int n) {
        byte[] x = new byte[n];
        for (int i = 0; i < n; i++) x[i] = (byte) (i * 7 + i / 251);
        return x;
    }

    private static Transfer to(String base, long[] at, ShelfClient.Cancel cancel) {
        return new Transfer((method, path) -> {
            HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(5000);
            c.setRequestProperty("X-Who", "me");
            return c;
        }, null, cancel, (done, all) -> {
            if (done < at[0] || done > all) throw new IOException("it went from " + at[0] + " to " + done + " of " + all);
            at[0] = done;
        });
    }

    private static void must(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        String base = a[0];
        int[] sizes = {0, 100, 3 << 20, (9 << 20) + 12345, 24 << 20};
        for (int i = 0; i < sizes.length; i++) {
            byte[] x = file(sizes[i]);
            long[] at = {-1};
            Transfer.Answer r = to(base, at, null).send("POST", "/in?name=java" + i, "text/x", x.length, "java-" + i, Transfer.of(x));
            must(r.code == 201 && r.json().optString("name").equals("java" + i) && at[0] == x.length, "sending " + x.length + ": " + r.code + ", " + at[0]);
            for (int have : new int[]{0, sizes[i] / 2}) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                o.write(x, 0, have);
                long n = to(base, new long[]{-1}, null).fetch("/out?name=java" + i, have, have == 0 ? -1 : x.length, o);
                must(n == x.length && Arrays.equals(o.toByteArray(), x), "fetching " + x.length + " from " + have);
            }
        }
        // stopped half way, and on from there
        byte[] x = file(30 << 20);
        long[] at = {-1};
        try {
            to(base, at, () -> at[0] > x.length / 2).send("POST", "/in?name=cut", "", x.length, "cut", Transfer.of(x));
            throw new AssertionError("it wasn't stopped");
        } catch (IOException e) { must("Cancelled".equals(e.getMessage()), "stopped: " + e); }
        long[] on = {-1}, first = {-1};
        Transfer t = new Transfer((m, p) -> {
            HttpURLConnection c = (HttpURLConnection) new URL(base + p).openConnection();
            c.setRequestMethod(m);
            c.setRequestProperty("X-Who", "me");
            return c;
        }, null, null, (done, all) -> { if (first[0] < 0) first[0] = done; on[0] = done; });
        must(t.send("POST", "/in?name=cut", "", x.length, "cut", Transfer.of(x)).code == 201 && first[0] > x.length / 4, "going on began at " + first[0]);
        // a file that isn't as long as it said, one that isn't there, and an address without parts
        for (int d : new int[]{-1, 1}) try {
            to(base, new long[]{-1}, null).send("POST", "/in?name=no", "", x.length + d, "wrong" + d, Transfer.of(x));
            throw new AssertionError("a wrong size was taken");
        } catch (Transfer.Refused e) { must(e.code == 0, "a wrong size: " + e); }
        try {
            to(base, new long[]{-1}, null).fetch("/out?name=nothing", 0, -1, new ByteArrayOutputStream());
            throw new AssertionError("it isn't there");
        } catch (Transfer.Refused e) { must(e.code == 404, "not there: " + e.code); }
        try {
            to(base, new long[]{-1}, null).fetch("/plain", 0, -1, new ByteArrayOutputStream());
            throw new AssertionError("it has no parts");
        } catch (Transfer.Unknown e) { /* the plain way then */ }
        System.out.println("ok");
    }
}

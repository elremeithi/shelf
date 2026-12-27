package app.shelf.sync;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A hub that writes down what it's asked, and that this phone is signed in to. */
final class FakeHub implements Closeable {
    final List<String> got = Collections.synchronizedList(new ArrayList<>()); // "path body"
    final Map<String, String> says = Collections.synchronizedMap(new HashMap<>()); // by path; {"ok":true} for the others
    volatile int status = 200;
    private final ServerSocket at;

    FakeHub(Context c) throws IOException {
        at = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!at.isClosed()) {
                try (Socket s = at.accept()) { answer(s); } catch (IOException ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
        ClipClient.sp(c).edit().putString("hub", "http://127.0.0.1:" + at.getLocalPort()).putString("token", "t").commit();
    }

    /** What the n-th request said. */
    JSONObject said(int n) throws JSONException { return new JSONObject(got.get(n).substring(got.get(n).indexOf(' '))); }

    @Override public void close() throws IOException { at.close(); }

    private void answer(Socket s) throws IOException {
        InputStream in = s.getInputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream(), body = new ByteArrayOutputStream();
        for (int b; !head.toString("UTF-8").endsWith("\r\n\r\n") && (b = in.read()) >= 0; ) head.write(b);
        String h = head.toString("UTF-8");
        if (h.isEmpty()) return;
        Matcher len = Pattern.compile("(?i)content-length: *(\\d+)").matcher(h);
        for (int left = len.find() ? Integer.parseInt(len.group(1)) : 0, b; left > 0 && (b = in.read()) >= 0; left--) body.write(b);
        String path = h.split(" ")[1];
        if (path.startsWith("/api/pieces")) { // like a hub from before it took files in pieces
            s.getOutputStream().write("HTTP/1.1 404 X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            return;
        }
        got.add(path + " " + body.toString("UTF-8"));
        byte[] out = (status != 200 ? "{\"error\":\"no\"}" : says.getOrDefault(path, "{\"ok\":true}")).getBytes(StandardCharsets.UTF_8);
        s.getOutputStream().write(("HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        s.getOutputStream().write(out);
        s.getOutputStream().flush();
    }
}

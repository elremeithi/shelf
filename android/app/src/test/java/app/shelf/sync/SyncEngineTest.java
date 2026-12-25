package app.shelf.sync;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

/**
 * Runs the sync engine against a real Shelf server:
 *   SHELF_TEST_URL=http://127.0.0.1:8097 SHELF_TEST_DATA=/path/served/by/shelf SHELF_TEST_USER=u SHELF_TEST_PASS=p
 * The phone side is a plain folder here; on the phone it is a storage-access-framework tree.
 */
public class SyncEngineTest {
    static final long OLD = System.currentTimeMillis() - 3_600_000;

    String url = System.getenv("SHELF_TEST_URL"), data = System.getenv("SHELF_TEST_DATA");
    ShelfClient client;
    File phone, server;
    MemState state = new MemState();
    List<String> log = new ArrayList<>();

    @Before
    public void setUp() throws IOException {
        Assume.assumeTrue("set SHELF_TEST_URL and SHELF_TEST_DATA to run against a server", url != null && !url.isEmpty() && data != null);
        client = new ShelfClient(url, System.getenv("SHELF_TEST_USER"), System.getenv("SHELF_TEST_PASS"), null);
        client.connect();
        String run = "t" + System.nanoTime();
        phone = Files.createTempDirectory("phone").toFile();
        server = new File(data, run);
        remote = "/" + run + "/Backup/Phone"; // does not exist yet: the sync must create it
    }

    String remote;

    SyncEngine.Result sync(SyncEngine.Mode mode) { return sync(mode, () -> false); }

    SyncEngine.Result sync(SyncEngine.Mode mode, ShelfClient.Cancel cancel) {
        SyncEngine.Listener l = new SyncEngine.Listener() {
            public void onStatus(String t) { log.add(t); }
            public void onFile(String p, long d, long t) {}
        };
        SyncEngine.Result r = new SyncEngine(client, new DirStore(phone), state, l, cancel).run(1, remote, mode);
        System.out.println(mode + ": " + r.summary() + (r.errors.isEmpty() ? "" : " " + r.errors));
        return r;
    }

    File srv(String p) { return new File(server, "Backup/Phone/" + p); }

    // ---- move to server ------------------------------------------------------

    @Test
    public void moveUploadsVerifiesThenDeletesLocal() throws Exception {
        byte[] big = random(20_000_000); // several chunks
        put(phone, "IMG_1.jpg", "photo one".getBytes(), OLD);
        put(phone, "Videos/clip 1.mp4", big, OLD);
        put(phone, "same.txt", "identical".getBytes(), OLD);
        put(phone, "clash.txt", "phone version".getBytes(), OLD);
        put(phone, "ünïcødé name.txt", "u".getBytes(), OLD);
        put(phone, "recording.mp4", "still being written".getBytes(), System.currentTimeMillis());
        put(srv(""), "same.txt", "identical".getBytes(), OLD);
        put(srv(""), "clash.txt", "server version".getBytes(), OLD);
        put(srv(""), "server-only.txt", "keep me".getBytes(), OLD);

        SyncEngine.Result r = sync(SyncEngine.Mode.MOVE);
        assertNull(r.fatal);
        assertEquals(0, r.failed);
        assertEquals(4, r.uploaded);   // IMG_1, clip, clash (as a copy), unicode
        assertEquals(5, r.deletedLocal);
        assertEquals(1, r.skippedRecent);

        assertArrayEquals(big, read(srv("Videos/clip 1.mp4")));
        assertEquals("photo one", text(srv("IMG_1.jpg")));
        assertEquals("server version", text(srv("clash.txt")));   // the server file survives
        assertEquals("phone version", text(srv("clash (2).txt"))); // and the phone one is kept beside it
        assertEquals("keep me", text(srv("server-only.txt")));
        assertEquals("identical", text(srv("same.txt")));
        assertEquals(OLD / 1000, srv("IMG_1.jpg").lastModified() / 1000); // dates are kept
        assertEquals(List.of("recording.mp4"), names(phone));            // only the busy file is left
        assertFalse(new File(phone, "Videos").exists());                 // emptied folders are tidied
    }

    @Test
    public void interruptedUploadResumes() throws Exception {
        byte[] big = random(30_000_000);
        put(phone, "big.bin", big, OLD);
        AtomicBoolean stop = new AtomicBoolean();
        SyncEngine.Listener l = new SyncEngine.Listener() {
            public void onStatus(String t) {}
            public void onFile(String p, long done, long total) { if (done > 12_000_000) stop.set(true); }
        };
        SyncEngine.Result first = new SyncEngine(client, new DirStore(phone), state, l, stop::get).run(1, remote, SyncEngine.Mode.MOVE);
        assertEquals("Stopped", first.fatal);
        assertTrue(new File(phone, "big.bin").exists());
        assertFalse(srv("big.bin").exists());
        File[] parts = srv("").listFiles((d, n) -> n.startsWith(".shelf-part-"));
        assertEquals(1, parts.length);
        long kept = parts[0].length();
        assertTrue("part file holds the finished chunks: " + kept, kept >= ShelfClient.CHUNK);

        SyncEngine.Result second = sync(SyncEngine.Mode.MOVE);
        assertEquals(1, second.uploaded);
        assertArrayEquals(big, read(srv("big.bin")));
        assertFalse(new File(phone, "big.bin").exists());
        assertEquals(0, srv("").listFiles((d, n) -> n.startsWith(".shelf-part-")).length);
    }

    // ---- two-way -------------------------------------------------------------

    @Test
    public void twoWayNeverDeletesAndKeepsEveryVersion() throws Exception {
        put(phone, "phone.txt", "from phone".getBytes(), OLD);
        put(phone, "Album/both.jpg", "same bytes".getBytes(), OLD);
        put(phone, "differs.txt", "phone edit".getBytes(), OLD);
        put(srv(""), "Album/both.jpg", "same bytes".getBytes(), OLD + 5000);
        put(srv(""), "server.txt", "from server".getBytes(), OLD);
        put(srv(""), "differs.txt", "server edit".getBytes(), OLD);

        SyncEngine.Result r = sync(SyncEngine.Mode.TWO_WAY);
        assertNull(r.fatal);
        assertEquals(0, r.failed);
        assertEquals(1, r.conflicts);
        assertEquals("from phone", text(srv("phone.txt")));
        assertEquals("from server", text(new File(phone, "server.txt")));
        // Both versions of the conflicting file end up on both sides.
        assertEquals("server edit", text(srv("differs.txt")));
        assertEquals("phone edit", text(srv("differs (2).txt")));
        assertEquals("server edit", text(new File(phone, "differs.txt")));
        assertEquals("phone edit", text(new File(phone, "differs (2).txt")));

        SyncEngine.Result again = sync(SyncEngine.Mode.TWO_WAY);
        assertEquals("Up to date", again.summary());

        // A phone edit replaces the server file, and the old one goes to .shelf-versions.
        put(phone, "phone.txt", "edited on phone".getBytes(), OLD + 60_000);
        // A server edit comes down to the phone.
        put(srv(""), "server.txt", "edited on server".getBytes(), OLD + 60_000);
        r = sync(SyncEngine.Mode.TWO_WAY);
        assertEquals(1, r.uploaded);
        assertEquals(1, r.downloaded);
        assertEquals("edited on phone", text(srv("phone.txt")));
        File[] versions = srv(".shelf-versions").listFiles();
        assertEquals(1, versions.length);
        assertEquals("from phone", text(versions[0]));
        assertEquals("edited on server", text(new File(phone, "server.txt")));

        // Deleting on the phone never deletes on the server, and the file is not brought back.
        assertTrue(new File(phone, "phone.txt").delete());
        // Deleting on the server is not undone by re-uploading, and the phone keeps its copy.
        assertTrue(srv("server.txt").delete());
        r = sync(SyncEngine.Mode.TWO_WAY);
        assertEquals("Up to date", r.summary());
        assertEquals("edited on phone", text(srv("phone.txt")));
        assertFalse(new File(phone, "phone.txt").exists());
        assertEquals("edited on server", text(new File(phone, "server.txt")));
        assertFalse(srv("server.txt").exists());

        // New files after that still flow both ways.
        put(phone, "Album/new.jpg", "new photo".getBytes(), OLD + 120_000);
        put(srv(""), "Album/from web.png", "uploaded in the browser".getBytes(), OLD + 120_000);
        r = sync(SyncEngine.Mode.TWO_WAY);
        assertEquals(1, r.uploaded);
        assertEquals(1, r.downloaded);
        assertEquals("new photo", text(srv("Album/new.jpg")));
        assertEquals("uploaded in the browser", text(new File(phone, "Album/from web.png")));
    }

    // ---- passing on deletions --------------------------------------------------

    SyncEngine.Result sync(SyncEngine.Deletions d) { return sync(d, new DirStore(phone)); }

    SyncEngine.Result sync(SyncEngine.Deletions d, DirStore store) {
        SyncEngine.Listener l = new SyncEngine.Listener() {
            public void onStatus(String t) { log.add(t); }
            public void onFile(String p, long done, long t) {}
        };
        SyncEngine.Result r = new SyncEngine(client, store, state, l, () -> false).deletions(d).run(1, remote, SyncEngine.Mode.TWO_WAY);
        System.out.println(d + ": " + r.summary() + (r.errors.isEmpty() ? "" : " " + r.errors));
        assertNull(r.fatal);
        assertEquals(r.errors.toString(), 0, r.failed);
        return r;
    }

    /** What is in the server's trash: the names of the files. */
    List<String> trash() {
        List<String> out = new ArrayList<>();
        File[] slots = new File(data, ".s71-trash").listFiles(File::isDirectory);
        if (slots != null) for (File s : slots) for (File f : s.listFiles()) if (!f.getName().equals("old")) out.add(f.getName());
        java.util.Collections.sort(out);
        return out;
    }

    void needTrash() throws IOException {
        client.mkdirs(remote);
        Assume.assumeTrue("this Shelf has no trash", client.tree(remote).trash);
    }

    @Test
    public void deletionsGoToTheOtherSide() throws Exception {
        needTrash();
        String x = "x" + System.nanoTime();
        for (int i = 0; i < 8; i++) put(phone, "Notes/n" + i + ".md", ("note " + i).getBytes(), OLD);
        put(phone, "Trip/" + x + "a.md", "a".getBytes(), OLD);
        put(phone, "Trip/" + x + "b.md", "b".getBytes(), OLD);
        put(phone, "Home/" + x + "c.md", "c".getBytes(), OLD);
        put(phone, "early.md", "deleted before it was switched on".getBytes(), OLD);
        assertEquals(12, sync(SyncEngine.Deletions.LEAVE).uploaded);

        // What's gone before stays as it is, also later.
        assertTrue(new File(phone, "early.md").delete());
        assertTrue(srv("Notes/n7.md").delete());
        assertTrue(sync(SyncEngine.Deletions.SETTLE).settled);
        assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());
        assertTrue(srv("early.md").exists());
        assertTrue(new File(phone, "Notes/n7.md").exists());

        // The folder with its last file: both go on the server. One file on the server: it goes here.
        assertTrue(new File(phone, "Trip/" + x + "a.md").delete());
        assertTrue(new File(phone, "Trip/" + x + "b.md").delete());
        assertTrue(new File(phone, "Trip").delete());
        assertTrue(srv("Home/" + x + "c.md").delete());
        assertTrue(srv("Home").delete());
        SyncEngine.Result r = sync(SyncEngine.Deletions.PASS);
        assertEquals("1 removed from phone, 2 moved to the server's trash", r.summary());
        assertFalse(srv("Trip").exists());
        assertFalse(new File(phone, "Home").exists());
        assertTrue(trash().contains(x + "a.md") && trash().contains(x + "b.md"));
        assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());

        // A change wins over a deletion, whichever side it was on.
        assertTrue(new File(phone, "Notes/n0.md").delete());
        put(srv(""), "Notes/n0.md", "edited on the server".getBytes(), OLD + 60_000);
        assertTrue(srv("Notes/n1.md").delete());
        put(phone, "Notes/n1.md", "edited on the phone".getBytes(), OLD + 60_000);
        r = sync(SyncEngine.Deletions.PASS);
        assertEquals(0, r.deletedLocal + r.deletedServer);
        assertEquals("edited on the server", text(new File(phone, "Notes/n0.md")));
        assertEquals("edited on the phone", text(srv("Notes/n1.md")));

        // A new name is a deletion and a new file.
        Files.move(new File(phone, "Notes/n2.md").toPath(), new File(phone, "Notes/New name.md").toPath());
        r = sync(SyncEngine.Deletions.PASS);
        assertEquals("1 uploaded, 1 moved to the server's trash", r.summary());
        assertEquals("note 2", text(srv("Notes/New name.md")));

        // One that was left alone and comes back on the server is a new file.
        put(srv(""), "Notes/n7.md", "back".getBytes(), OLD + 90_000);
        assertEquals(1, sync(SyncEngine.Deletions.PASS).downloaded);
        assertEquals("back", text(new File(phone, "Notes/n7.md")));
    }

    @Test
    public void manyDeletionsAskFirst() throws Exception {
        needTrash();
        for (int i = 0; i < 12; i++) put(phone, "n" + i + ".md", ("note " + i).getBytes(), OLD);
        sync(SyncEngine.Deletions.SETTLE);
        for (int i = 0; i < 6; i++) assertTrue(new File(phone, "n" + i + ".md").delete());
        for (int k = 0; k < 2; k++) { // it goes on asking, and still brings what's new
            put(phone, "new" + k + ".md", "new".getBytes(), OLD);
            SyncEngine.Result r = sync(SyncEngine.Deletions.PASS);
            assertEquals("1 uploaded, 6 deletions wait for your answer", r.summary());
            assertEquals(6, r.heldPhone);
            assertTrue(srv("n0.md").exists());
        }
        assertEquals(6, sync(SyncEngine.Deletions.BRING_BACK).downloaded);
        assertTrue(new File(phone, "n0.md").exists());
        assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());

        for (int i = 0; i < 6; i++) assertTrue(srv("n" + i + ".md").delete());
        assertEquals(6, sync(SyncEngine.Deletions.PASS).heldServer);
        assertEquals(6, sync(SyncEngine.Deletions.PASS_ALL).deletedLocal);
        assertFalse(new File(phone, "n0.md").exists());

        // An empty folder is more often a card that was taken out, or a share that isn't there.
        for (String n : names(phone)) assertTrue(new File(phone, n).delete());
        assertEquals(8, sync(SyncEngine.Deletions.PASS).heldPhone);
        assertEquals(8, sync(SyncEngine.Deletions.PASS_ALL).deletedServer);
        assertEquals(List.of(), names(srv("")));
    }

    @Test
    public void aServerFolderThatIsGoneDeletesNothing() throws Exception {
        needTrash();
        put(phone, "only.md", "the only one".getBytes(), OLD);
        sync(SyncEngine.Deletions.SETTLE);
        assertTrue(srv("only.md").delete());
        assertTrue(srv("").delete());
        SyncEngine.Result r = sync(SyncEngine.Deletions.PASS);
        assertEquals(1, r.heldServer);
        assertTrue(new File(phone, "only.md").exists());
    }

    @Test
    public void nothingIsDeletedWhenAListIsNotWhole() throws Exception {
        needTrash();
        for (int i = 0; i < 9; i++) put(phone, "n" + i + ".md", ("note " + i).getBytes(), OLD);
        sync(SyncEngine.Deletions.SETTLE);
        assertTrue(new File(phone, "n0.md").delete());
        DirStore part = new DirStore(phone);
        part.whole = false;
        SyncEngine.Result r = sync(SyncEngine.Deletions.PASS, part);
        assertEquals("Up to date. Deletions weren't passed on, because a part of the folder couldn't be read", r.summary());
        assertFalse(sync(SyncEngine.Deletions.SETTLE, part).settled);
        assertTrue(srv("n0.md").exists());
        assertEquals(1, sync(SyncEngine.Deletions.PASS).deletedServer);
    }

    @Test
    public void aNameThePhoneCannotHoldStaysOneFile() throws Exception {
        needTrash();
        for (int i = 0; i < 9; i++) put(srv(""), "n" + i + ".md", ("note " + i).getBytes(), OLD);
        put(srv(""), "10:30 call.md", "minutes".getBytes(), OLD);
        put(srv(""), "Trip: Rome/what?.md", "the plan".getBytes(), OLD);
        assertEquals(11, sync(SyncEngine.Deletions.SETTLE).downloaded);
        File call = new File(phone, "10_30 call.md"), plan = new File(phone, "Trip_ Rome/what_.md");
        assertEquals("minutes", text(call));
        assertEquals("the plan", text(plan));
        for (int i = 0; i < 2; i++) assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());

        // Edited here, edited there, deleted here, deleted there: always under the server's name.
        put(phone, "10_30 call.md", "minutes, longer".getBytes(), OLD + 60_000);
        put(srv(""), "Trip: Rome/what?.md", "a new plan".getBytes(), OLD + 60_000);
        assertEquals("1 uploaded, 1 downloaded", sync(SyncEngine.Deletions.PASS).summary());
        assertEquals("minutes, longer", text(srv("10:30 call.md")));
        assertEquals("a new plan", text(plan));
        assertTrue(call.delete());
        assertTrue(srv("Trip: Rome/what?.md").delete());
        assertTrue(srv("Trip: Rome").delete());
        assertEquals("1 removed from phone, 1 moved to the server's trash", sync(SyncEngine.Deletions.PASS).summary());
        assertEquals(9, names(srv("")).size());
        assertEquals(9, phone.list().length);
        assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());
    }

    @Test
    public void twoNamesThatAreOneOnThePhone() throws Exception {
        needTrash();
        for (int i = 0; i < 9; i++) put(srv(""), "n" + i + ".md", ("note " + i).getBytes(), OLD);
        put(srv(""), "a:b.md", "colon".getBytes(), OLD);
        put(srv(""), "a?b.md", "question".getBytes(), OLD);
        sync(SyncEngine.Deletions.SETTLE);
        for (int i = 0; i < 2; i++) assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());
        put(srv(""), "a*b.md", "star".getBytes(), OLD); // comes before the others, and doesn't take their place
        put(srv(""), "a_b.md", "plain".getBytes(), OLD);
        sync(SyncEngine.Deletions.PASS);
        for (int i = 0; i < 2; i++) assertEquals("Up to date", sync(SyncEngine.Deletions.PASS).summary());
        assertEquals(13, names(srv("")).size());
        assertEquals(13, names(phone).size());
        String[] want = {"a:b.md", "colon", "a?b.md", "question", "a*b.md", "star", "a_b.md", "plain"};
        for (int i = 0; i < want.length; i += 2) assertEquals(want[i + 1], text(srv(want[i])));
        TreeSet<String> here = new TreeSet<>();
        for (String n : names(phone)) if (n.startsWith("a")) here.add(text(new File(phone, n)));
        assertEquals(new TreeSet<>(List.of("colon", "question", "star", "plain")), here);
    }

    @Test
    public void picturesOfNotesComeAlong() throws Exception {
        needTrash();
        put(srv(""), "Trip/plan.md", "![](.attachments.12/map.png)".getBytes(), OLD);
        put(srv(""), "Trip/.attachments.12/map.png", "a map".getBytes(), OLD);
        put(srv(""), "Trip/.other/secret.txt", "hidden".getBytes(), OLD);
        assertEquals(2, sync(SyncEngine.Deletions.LEAVE).downloaded);
        assertEquals("a map", text(new File(phone, "Trip/.attachments.12/map.png")));
        assertFalse(new File(phone, "Trip/.other").exists());
        put(phone, "Trip/.attachments.12/photo.jpg", "a photo".getBytes(), OLD);
        put(phone, "Trip/.trashed-1-x.jpg", "Android's own trash".getBytes(), OLD);
        assertEquals(1, sync(SyncEngine.Deletions.LEAVE).uploaded);
        assertEquals("a photo", text(srv("Trip/.attachments.12/photo.jpg")));
        assertEquals("Up to date", sync(SyncEngine.Deletions.LEAVE).summary());
    }

    @Test
    public void manyIsMoreThanByTheWay() {
        assertFalse(SyncEngine.many(0, 0, true));
        assertFalse(SyncEngine.many(1, 1, true));   // the only one
        assertTrue(SyncEngine.many(2, 2, true));
        assertFalse(SyncEngine.many(4, 5, false));
        assertTrue(SyncEngine.many(5, 19, false));
        assertFalse(SyncEngine.many(5, 20, false));
        assertFalse(SyncEngine.many(200, 1000, false));
    }

    /** Large files both ways; run with SHELF_TEST_URL pointing at a proxy that drops connections. */
    @Test
    public void bigFilesSurviveDroppedConnections() throws Exception {
        byte[] down = random(70_000_000), upBytes = random(45_000_000);
        put(srv(""), "from server.mkv", down, OLD);
        put(phone, "from phone.mp4", upBytes, OLD);
        SyncEngine.Result r = sync(SyncEngine.Mode.TWO_WAY);
        assertNull(r.fatal);
        assertEquals(r.errors.toString(), 0, r.failed);
        assertArrayEquals(down, read(new File(phone, "from server.mkv")));
        assertArrayEquals(upBytes, read(srv("from phone.mp4")));
        assertEquals("Up to date", sync(SyncEngine.Mode.TWO_WAY).summary());
    }

    @Test
    public void wrongPasswordIsReported() {
        ShelfClient bad = new ShelfClient(url, "u", "wrong-password", null);
        try { bad.connect(); fail("login should fail"); }
        catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("wrong")); }
    }

    // ---- test doubles ----------------------------------------------------------

    /** A plain folder standing in for the phone's storage. */
    static class DirStore implements LocalStore {
        final File root;
        DirStore(File root) { this.root = root; }

        boolean pictures, whole = true;

        public Map<String, LocalStore.Item> list(boolean notePictures) {
            Map<String, LocalStore.Item> out = new TreeMap<>();
            pictures = notePictures;
            walk(root, "", out);
            return out;
        }

        public boolean whole() { return whole; }

        public boolean hasFolder(String p) { return new File(root, p).isDirectory(); }

        public boolean unchanged(LocalStore.Item f) { return ((File) f.handle).length() == f.size && ((File) f.handle).lastModified() == f.mtime; }

        public void removeFolderIfEmpty(String p) { new File(root, p).delete(); }

        void walk(File dir, String prefix, Map<String, LocalStore.Item> out) {
            File[] kids = dir.listFiles();
            if (kids == null) return;
            for (File f : kids) {
                if (f.getName().startsWith(".") && !(pictures && f.isDirectory() && LocalStore.notePictures(f.getName()))) continue;
                String p = prefix + f.getName();
                if (f.isDirectory()) walk(f, p + "/", out);
                else out.put(p, new LocalStore.Item(p, f.length(), f.lastModified(), f));
            }
        }

        public InputStream open(LocalStore.Item f) throws IOException { return new FileInputStream((File) f.handle); }

        File part(String p) {
            File f = new File(root, LocalStore.phoneName(p));
            return new File(f.getParentFile(), "." + f.getName() + ".shelfpart");
        }

        public long partialSize(String p) { return part(p).length(); }

        public OutputStream openPartial(String p, boolean append) throws IOException {
            part(p).getParentFile().mkdirs();
            return new FileOutputStream(part(p), append);
        }

        // As Android does: a name it can't hold gets another one, and one that's taken a number.
        public LocalStore.Item commitPartial(String p) throws IOException {
            String q = LocalStore.phoneName(p);
            for (int i = 1; !new File(root, p).exists() && new File(root, q).exists(); i++) q = LocalStore.phoneName(p).replaceFirst("(\\.[^./]*)?$", " (" + i + ")$1");
            File f = new File(root, q);
            Files.move(part(p).toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return new LocalStore.Item(q, f.length(), f.lastModified(), f);
        }

        public void delete(LocalStore.Item f) throws IOException {
            if (!((File) f.handle).delete()) throw new IOException("cannot delete " + f.path);
        }

        public void removeEmptyFolders() { prune(root, true); }

        boolean prune(File dir, boolean isRoot) {
            File[] kids = dir.listFiles();
            boolean empty = true;
            if (kids != null) for (File k : kids) {
                if (k.isDirectory()) { if (!prune(k, false)) empty = false; }
                else empty = false;
            }
            return !isRoot && empty && dir.delete();
        }
    }

    static class MemState implements StateStore {
        final Map<Long, Map<String, Rec>> all = new HashMap<>();
        public Map<String, Rec> load(long id) { return new HashMap<>(all.getOrDefault(id, Map.of())); }
        public void save(long id, Map<String, Rec> recs) { all.put(id, new HashMap<>(recs)); }
    }

    static void put(File dir, String rel, byte[] b, long mtime) throws IOException {
        File f = new File(dir, rel);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
        assertTrue(f.setLastModified(mtime));
    }

    static byte[] read(File f) throws IOException { return Files.readAllBytes(f.toPath()); }

    static String text(File f) throws IOException { return new String(read(f), StandardCharsets.UTF_8); }

    static List<String> names(File dir) {
        List<String> out = new ArrayList<>(new DirStore(dir).list(false).keySet());
        java.util.Collections.sort(out);
        return out;
    }

    static byte[] random(int n) {
        byte[] b = new byte[n];
        new Random(n).nextBytes(b);
        return b;
    }
}

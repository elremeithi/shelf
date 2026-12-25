package app.shelf.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.util.List;

import static org.junit.Assert.*;

/** Updating from 1.5 (one server) to 1.6 (several) keeps the login and the sync folders. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ServersMigrationTest {

    @Test
    public void oneServerBecomesTheFirstOfMany() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        // What 1.5 saved.
        SharedPreferences old = ctx.getSharedPreferences("server", Context.MODE_PRIVATE);
        old.edit().putString("url", "https://shelf.example.net").putString("user", "me").putString("pass", "pw").putString("token", "t1").commit();

        Prefs.Server s = Prefs.current(ctx);
        assertNotNull(s);
        assertEquals(1, s.id);
        assertEquals("https://shelf.example.net", s.url);
        assertEquals("me", s.user);
        assertEquals("pw", s.pass);
        assertEquals("t1", s.token);
        assertEquals("shelf.example.net", s.label());
        assertFalse("old keys are gone", old.contains("url"));
        assertEquals("https://shelf.example.net", Prefs.client(ctx).baseUrl());

        // A second server, then switching to it.
        Prefs.Server nas = new Prefs.Server();
        nas.name = "Home NAS";
        nas.url = "http://192.168.1.10:8080";
        long id = Prefs.save(ctx, nas);
        assertEquals(2, id);
        Prefs.setCurrent(ctx, id);
        assertEquals("Home NAS", Prefs.current(ctx).label());
        assertEquals("http://192.168.1.10:8080", Prefs.client(ctx).baseUrl());
        // Each server keeps its own login.
        assertEquals("https://shelf.example.net", Prefs.client(ctx, 1).baseUrl());

        // A new token is stored on the server it came from.
        java.lang.reflect.Method m = Prefs.class.getDeclaredMethod("saveToken", Context.class, long.class, String.class);
        m.setAccessible(true);
        m.invoke(null, ctx, 1L, "t2");
        assertEquals("t2", Prefs.server(ctx, 1).token);
        assertEquals("", Prefs.server(ctx, 2).token);

        // Editing keeps the id.
        Prefs.Server edit = Prefs.server(ctx, 2);
        edit.name = "NAS";
        assertEquals(2, Prefs.save(ctx, edit));
        assertEquals(2, Prefs.servers(ctx).size());

        // Removing the open one falls back to the other; ids are not reused.
        Prefs.remove(ctx, 2);
        assertEquals(1, Prefs.current(ctx).id);
        Prefs.Server third = new Prefs.Server();
        third.url = "http://10.0.0.5:8080";
        assertEquals(3, Prefs.save(ctx, third));
        List<Prefs.Server> all = Prefs.servers(ctx);
        assertEquals(2, all.size());

        Prefs.remove(ctx, 1);
        Prefs.remove(ctx, 3);
        assertNull(Prefs.current(ctx));
        assertFalse(Prefs.configured(ctx));
    }

    @Test
    public void freshInstallHasNoServer() {
        Context ctx = RuntimeEnvironment.getApplication();
        assertFalse(Prefs.configured(ctx));
        assertTrue(Prefs.servers(ctx).isEmpty());
    }

    @Test
    public void syncFoldersFromVersion1BelongToTheFirstServer() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        resetDb();
        // A database exactly as 1.5 created it, with one sync folder.
        File f = ctx.getDatabasePath("shelf.db");
        f.getParentFile().mkdirs();
        SQLiteDatabase v1 = SQLiteDatabase.openOrCreateDatabase(f, null);
        v1.execSQL("CREATE TABLE pairs (id INTEGER PRIMARY KEY AUTOINCREMENT, local_uri TEXT, local_name TEXT, remote TEXT, mode TEXT," +
                " interval INTEGER, wifi INTEGER, charging INTEGER, last_run INTEGER DEFAULT 0, last_result TEXT DEFAULT '', last_ok INTEGER DEFAULT 1)");
        v1.execSQL("CREATE TABLE state (pair INTEGER, path TEXT, ls INTEGER, lm INTEGER, rs INTEGER, rm INTEGER, PRIMARY KEY (pair, path))");
        v1.execSQL("INSERT INTO pairs (local_uri, local_name, remote, mode, interval, wifi, charging, last_result) VALUES ('content://x', 'Phone › DCIM/Camera', '/Phone/Camera', 'MOVE', 60, 1, 0, 'Up to date')");
        v1.execSQL("INSERT INTO state VALUES (1, 'a.jpg', 1, 2, 3, 4)");
        v1.setVersion(1);
        v1.close();

        List<Db.Pair> pairs = Db.get(ctx).pairs();
        assertEquals(1, pairs.size());
        Db.Pair p = pairs.get(0);
        assertEquals(1, p.serverId);
        assertEquals("/Phone/Camera", p.remotePath);
        assertEquals(SyncEngine.Mode.MOVE, p.mode);
        assertEquals("Up to date", p.lastResult);
        assertEquals("sync history survives", 1, Db.get(ctx).load(p.id).size());
        assertEquals("deletions stay where they are", Db.Pair.KEEP, p.deletes);

        // New folders remember their server.
        Db.Pair q = new Db.Pair();
        q.serverId = 7;
        q.localUri = "content://y";
        q.remotePath = "/Other";
        long qid = Db.get(ctx).save(q);
        assertEquals(7, Db.get(ctx).pair(qid).serverId);

        // Passing on deletions counts from the first sync that went through every file.
        q.deletes = Db.Pair.SETTLING;
        Db.get(ctx).save(q);
        assertEquals(SyncEngine.Deletions.SETTLE, SyncWorker.deletions(Db.get(ctx).pair(qid), null));
        Db.get(ctx).setDeletions(qid, false, 0, 0);
        assertEquals(Db.Pair.SETTLING, Db.get(ctx).pair(qid).deletes);
        Db.get(ctx).setDeletions(qid, true, 6, 1);
        assertEquals(Db.Pair.PASS, Db.get(ctx).pair(qid).deletes);
        assertEquals(7, Db.get(ctx).pair(qid).held());
        assertEquals(SyncEngine.Deletions.PASS, SyncWorker.deletions(Db.get(ctx).pair(qid), null));
        assertEquals(SyncEngine.Deletions.PASS_ALL, SyncWorker.deletions(Db.get(ctx).pair(qid), "PASS_ALL"));
        q.deletes = Db.Pair.KEEP;
        Db.get(ctx).save(q);
        Db.get(ctx).setDeletions(qid, true, 0, 0); // switched off while a sync ran
        assertEquals(Db.Pair.KEEP, Db.get(ctx).pair(qid).deletes);
        assertEquals(SyncEngine.Deletions.LEAVE, SyncWorker.deletions(Db.get(ctx).pair(qid), "PASS_ALL"));
        assertEquals("1 file is gone from the phone but still on the server.\n6 files are gone from the server but still on the phone.", SyncWorker.heldText(1, 6));
        resetDb();
    }

    private static void resetDb() throws Exception {
        Field f = Db.class.getDeclaredField("instance");
        f.setAccessible(true);
        Db d = (Db) f.get(null);
        if (d != null) d.close();
        f.set(null, null);
    }
}

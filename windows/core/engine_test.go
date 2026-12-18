package core

import (
	"bytes"
	"io"
	"log"
	"math/rand"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// The tests run against a real Shelf server, built from this repository.
var (
	srvURL  string
	srvRoot string
)

func TestMain(m *testing.M) {
	dir, _ := os.MkdirTemp("", "shelf-srv")
	bin := filepath.Join(dir, "shelf")
	build := exec.Command("go", "build", "-o", bin, ".")
	build.Dir = filepath.Join("..", "..")
	if out, err := build.CombinedOutput(); err != nil {
		os.Stderr.Write(out)
		os.Exit(1)
	}
	srvRoot = filepath.Join(dir, "data")
	os.MkdirAll(srvRoot, 0o755)
	ln, _ := net.Listen("tcp", "127.0.0.1:0")
	addr := ln.Addr().String()
	ln.Close()
	cmd := exec.Command(bin)
	cmd.Env = append(os.Environ(), "SHELF_ROOT="+srvRoot, "SHELF_CACHE="+filepath.Join(dir, "cache"), "SHELF_ADDR="+addr, "SHELF_USER=u", "SHELF_PASSWORD=p")
	if err := cmd.Start(); err != nil {
		panic(err)
	}
	srvURL = "http://" + addr
	for i := 0; i < 100; i++ {
		if res, err := http.Get(srvURL + "/api/me"); err == nil {
			res.Body.Close()
			break
		}
		time.Sleep(50 * time.Millisecond)
	}
	code := m.Run()
	cmd.Process.Kill()
	os.RemoveAll(dir)
	os.Exit(code)
}

var old = time.Now().Add(-time.Hour)

func put(t *testing.T, dir, rel string, b []byte, mt time.Time) {
	t.Helper()
	p := filepath.Join(dir, filepath.FromSlash(rel))
	os.MkdirAll(filepath.Dir(p), 0o755)
	if err := os.WriteFile(p, b, 0o644); err != nil {
		t.Fatal(err)
	}
	os.Chtimes(p, mt, mt)
}

func read(t *testing.T, p string) []byte {
	t.Helper()
	b, err := os.ReadFile(p)
	if err != nil {
		t.Fatalf("read %s: %v", p, err)
	}
	return b
}

func random(n int) []byte {
	b := make([]byte, n)
	rand.New(rand.NewSource(int64(n))).Read(b)
	return b
}

type fixture struct {
	local, remote, srv string
	c                  *Client
	state              StateStore
}

func newFixture(t *testing.T, base string) *fixture {
	run := strings.ReplaceAll(t.Name(), "/", "_") + "-" + filepath.Base(t.TempDir())
	f := &fixture{local: t.TempDir(), remote: "/" + run + "/Backup/PC", state: StateStore{Dir: t.TempDir()}}
	f.srv = filepath.Join(srvRoot, run, "Backup", "PC")
	f.c = NewClient(base, "u", "p", "")
	if _, err := f.c.Connect(); err != nil {
		t.Fatal(err)
	}
	return f
}

func (f *fixture) sync(t *testing.T, mode string, cancel func() bool, file func(string, int64, int64)) *Result {
	e := &Engine{C: f.c, Local: f.local, State: f.state, Cancel: cancel, File: file}
	r := e.Run(1, f.remote, mode)
	t.Logf("%s: %s %v", mode, r.Summary(), r.Errors)
	return r
}

func TestMoveUploadsVerifiesThenDeletes(t *testing.T) {
	f := newFixture(t, srvURL)
	big := random(20_000_000)
	put(t, f.local, "IMG_1.jpg", []byte("photo one"), old)
	put(t, f.local, "Videos/clip 1.mp4", big, old)
	put(t, f.local, "same.txt", []byte("identical"), old)
	put(t, f.local, "clash.txt", []byte("pc version"), old)
	put(t, f.local, "ünïcødé name.txt", []byte("u"), old)
	put(t, f.local, "recording.mp4", []byte("still being written"), time.Now())
	put(t, f.local, "desktop.ini", []byte("[.ShellClassInfo]"), old)
	put(t, f.srv, "same.txt", []byte("identical"), old)
	put(t, f.srv, "clash.txt", []byte("server version"), old)

	r := f.sync(t, ModeMove, nil, nil)
	if r.Fatal != "" || r.Failed != 0 || r.Uploaded != 4 || r.DeletedLocal != 5 || r.SkippedRecent != 1 {
		t.Fatalf("result %+v", r)
	}
	if !bytes.Equal(read(t, filepath.Join(f.srv, "Videos", "clip 1.mp4")), big) {
		t.Fatal("big file differs on the server")
	}
	if string(read(t, filepath.Join(f.srv, "clash.txt"))) != "server version" || string(read(t, filepath.Join(f.srv, "clash (2).txt"))) != "pc version" {
		t.Fatal("the server file must survive and the PC copy be kept beside it")
	}
	fi, _ := os.Stat(filepath.Join(f.srv, "IMG_1.jpg"))
	if fi.ModTime().Unix() != old.Unix() {
		t.Fatalf("date not kept: %v", fi.ModTime())
	}
	left, _ := os.ReadDir(f.local)
	var names []string
	for _, d := range left {
		names = append(names, d.Name())
	}
	if strings.Join(names, ",") != "desktop.ini,recording.mp4" {
		t.Fatalf("left on the PC: %v (Videos must be tidied away, desktop.ini never synced)", names)
	}
}

func TestInterruptedUploadResumes(t *testing.T) {
	f := newFixture(t, srvURL)
	big := random(30_000_000)
	put(t, f.local, "big.bin", big, old)
	var stop atomic.Bool
	r := f.sync(t, ModeMove, stop.Load, func(_ string, done, _ int64) {
		if done > 12_000_000 {
			stop.Store(true)
		}
	})
	if r.Fatal != "Stopped" {
		t.Fatalf("first run: %+v", r)
	}
	parts, _ := filepath.Glob(filepath.Join(f.srv, ".shelf-part-*"))
	if len(parts) != 1 {
		t.Fatalf("parts %v", parts)
	}
	if fi, _ := os.Stat(parts[0]); fi.Size() < UploadChunk {
		t.Fatalf("part holds %d bytes", fi.Size())
	}
	r = f.sync(t, ModeMove, nil, nil)
	if r.Uploaded != 1 || !bytes.Equal(read(t, filepath.Join(f.srv, "big.bin")), big) {
		t.Fatalf("second run: %+v", r)
	}
	if _, err := os.Stat(filepath.Join(f.local, "big.bin")); !os.IsNotExist(err) {
		t.Fatal("local copy should be gone")
	}
}

func TestTwoWayNeverDeletesAndKeepsVersions(t *testing.T) {
	f := newFixture(t, srvURL)
	put(t, f.local, "pc.txt", []byte("from pc"), old)
	put(t, f.local, "Album/both.jpg", []byte("same bytes"), old)
	put(t, f.local, "differs.txt", []byte("pc edit"), old)
	put(t, f.srv, "Album/both.jpg", []byte("same bytes"), old.Add(5*time.Second))
	put(t, f.srv, "server.txt", []byte("from server"), old)
	put(t, f.srv, "differs.txt", []byte("server edit"), old)

	r := f.sync(t, ModeTwoWay, nil, nil)
	if r.Fatal != "" || r.Failed != 0 || r.Conflicts != 1 {
		t.Fatalf("first: %+v", r)
	}
	check := func(p, want string) {
		t.Helper()
		if got := string(read(t, p)); got != want {
			t.Fatalf("%s = %q, want %q", p, got, want)
		}
	}
	check(filepath.Join(f.srv, "pc.txt"), "from pc")
	check(filepath.Join(f.local, "server.txt"), "from server")
	check(filepath.Join(f.srv, "differs.txt"), "server edit")
	check(filepath.Join(f.srv, "differs (2).txt"), "pc edit")
	check(filepath.Join(f.local, "differs.txt"), "server edit")
	check(filepath.Join(f.local, "differs (2).txt"), "pc edit")
	// Downloaded files carry the server's date.
	fi, _ := os.Stat(filepath.Join(f.local, "server.txt"))
	if fi.ModTime().Unix() != old.Unix() {
		t.Fatalf("downloaded date %v", fi.ModTime())
	}
	if s := f.sync(t, ModeTwoWay, nil, nil).Summary(); s != "Up to date" {
		t.Fatalf("second run: %s", s)
	}

	put(t, f.local, "pc.txt", []byte("edited on pc"), old.Add(time.Minute))
	put(t, f.srv, "server.txt", []byte("edited on server"), old.Add(time.Minute))
	r = f.sync(t, ModeTwoWay, nil, nil)
	if r.Uploaded != 1 || r.Downloaded != 1 {
		t.Fatalf("edits: %+v", r)
	}
	check(filepath.Join(f.srv, "pc.txt"), "edited on pc")
	vers, _ := filepath.Glob(filepath.Join(f.srv, ".shelf-versions", "*"))
	if len(vers) != 1 || string(read(t, vers[0])) != "from pc" {
		t.Fatalf("versions %v", vers)
	}
	check(filepath.Join(f.local, "server.txt"), "edited on server")

	os.Remove(filepath.Join(f.local, "pc.txt"))
	os.Remove(filepath.Join(f.srv, "server.txt"))
	if s := f.sync(t, ModeTwoWay, nil, nil).Summary(); s != "Up to date" {
		t.Fatalf("after deletes: %s", s)
	}
	check(filepath.Join(f.srv, "pc.txt"), "edited on pc")
	check(filepath.Join(f.local, "server.txt"), "edited on server")
	if _, err := os.Stat(filepath.Join(f.local, "pc.txt")); !os.IsNotExist(err) {
		t.Fatal("a file deleted on the PC must not come back")
	}
}

// cutter is a proxy that drops every download response after a few MB.
func cutter(t *testing.T, cuts *atomic.Int64) string {
	target, _ := url.Parse(srvURL)
	rp := httputil.NewSingleHostReverseProxy(target)
	rp.ModifyResponse = func(res *http.Response) error {
		if strings.HasPrefix(res.Request.URL.Path, "/files/") && res.ContentLength > 3<<20 {
			cuts.Add(1)
			res.Body = struct {
				io.Reader
				io.Closer
			}{io.MultiReader(io.LimitReader(res.Body, 3<<20), errReader{}), res.Body}
		}
		return nil
	}
	rp.ErrorHandler = func(w http.ResponseWriter, r *http.Request, err error) { w.WriteHeader(502) }
	rp.ErrorLog = log.New(io.Discard, "", 0)
	ln, _ := net.Listen("tcp", "127.0.0.1:0")
	srv := &http.Server{Handler: rp}
	go srv.Serve(ln)
	t.Cleanup(func() { srv.Close() })
	return "http://" + ln.Addr().String()
}

type errReader struct{}

func (errReader) Read([]byte) (int, error) { return 0, io.ErrUnexpectedEOF }

func TestDownloadsSurviveDroppedConnections(t *testing.T) {
	var cuts atomic.Int64
	f := newFixture(t, cutter(t, &cuts))
	big := random(40_000_000)
	put(t, f.srv, "film.mkv", big, old)
	r := f.sync(t, ModeTwoWay, nil, nil)
	if r.Failed != 0 || r.Downloaded != 1 || !bytes.Equal(read(t, filepath.Join(f.local, "film.mkv")), big) {
		t.Fatalf("%+v", r)
	}
	if cuts.Load() < 3 {
		t.Fatalf("the proxy should have cut several responses, cut %d", cuts.Load())
	}
	if parts, _ := filepath.Glob(filepath.Join(f.local, ".*"+partExt)); len(parts) != 0 {
		t.Fatalf("leftover parts %v", parts)
	}
}

func TestConfigSealsSecretsAndRemovesServers(t *testing.T) {
	dir := t.TempDir()
	Protect = func(b []byte) ([]byte, error) { return append([]byte("sealed:"), b...), nil }
	Unprotect = func(b []byte) ([]byte, error) { return bytes.TrimPrefix(b, []byte("sealed:")), nil }
	defer func() {
		Protect = func(b []byte) ([]byte, error) { return b, nil }
		Unprotect = Protect
	}()
	c, _ := LoadConfig(dir)
	a := c.SaveServer(&Server{Name: "Home NAS", URL: "http://192.168.1.10:8080", User: "me", Pass: "secret", Token: "tok"})
	b := c.SaveServer(&Server{URL: "https://shelf.example.net"})
	c.SetCurrent(b)
	p1 := c.SavePair(&Pair{ServerID: a, Local: `C:\Users\me\Pictures`, Remote: "/PC/Pictures", Mode: ModeTwoWay, Interval: 60})
	c.SavePair(&Pair{ServerID: b, Local: `D:\Scans`, Remote: "/Scans", Mode: ModeMove})
	if err := c.Save(); err != nil {
		t.Fatal(err)
	}
	raw := string(read(t, filepath.Join(dir, "config.json")))
	if strings.Contains(raw, "secret") || strings.Contains(raw, `"tok"`) {
		t.Fatalf("secrets stored in the clear: %s", raw)
	}
	c2, err := LoadConfig(dir)
	if err != nil {
		t.Fatal(err)
	}
	if s := c2.Server(a); s.Pass != "secret" || s.Token != "tok" || s.Label() != "Home NAS" {
		t.Fatalf("server back: %+v", s)
	}
	if c2.CurrentServer().Label() != "shelf.example.net" || c2.Pair(p1).Remote != "/PC/Pictures" {
		t.Fatal("current server or pair lost")
	}
	gone := c2.RemoveServer(b)
	if len(gone) != 1 || len(c2.PairList()) != 1 || c2.CurrentServer().ID != a {
		t.Fatalf("remove: gone %d, pairs %d", len(gone), len(c2.PairList()))
	}
	if c2.SaveServer(&Server{URL: "x"}) != 3 {
		t.Fatal("ids must not be reused")
	}
}

package core

import (
	"crypto/rand"
	"embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"net"
	"net/http"
	"os"
	"strconv"
	"strings"
)

//go:embed ui
var uiFS embed.FS

// InjectJS is added to every Shelf page in the file window: the logo, the
// server dropdown and the Sync folders button, and the automatic sign-in.
//
//go:embed ui/inject.js
var InjectJS string

// UI is the local settings page, on 127.0.0.1 with a random port. Only
// requests carrying the secret key, addressed to that exact host, are
// answered, so web pages cannot drive it.
type UI struct {
	App  *App
	Key  string
	Addr string
}

func StartUI(a *App) (*UI, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	k := make([]byte, 24)
	rand.Read(k)
	u := &UI{App: a, Key: hex.EncodeToString(k), Addr: ln.Addr().String()}
	go http.Serve(ln, u.handler())
	return u, nil
}

// URL opens the settings page.
func (u *UI) URL() string { return "http://" + u.Addr + "/#k=" + u.Key }

func (u *UI) handler() http.Handler {
	mux := http.NewServeMux()
	static, _ := fs.Sub(uiFS, "ui")
	files := http.FileServer(http.FS(static))
	mux.Handle("GET /", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'")
		files.ServeHTTP(w, r)
	}))
	api := func(pattern string, h func(r *http.Request) (any, error)) {
		mux.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			if r.Header.Get("X-Key") != u.Key {
				http.Error(w, "forbidden", http.StatusForbidden)
				return
			}
			out, err := h(r)
			w.Header().Set("Content-Type", "application/json")
			w.Header().Set("Cache-Control", "no-store")
			if err != nil {
				w.WriteHeader(http.StatusBadRequest)
				json.NewEncoder(w).Encode(map[string]string{"error": err.Error()})
				return
			}
			if out == nil {
				out = map[string]bool{"ok": true}
			}
			json.NewEncoder(w).Encode(out)
		})
	}
	api("GET /api/state", u.state)
	api("POST /api/server/save", u.saveServer)
	api("POST /api/server/current", u.setCurrent)
	api("POST /api/server/remove", u.removeServer)
	api("POST /api/pair/save", u.savePair)
	api("POST /api/pair/remove", u.removePair)
	api("POST /api/pair/forget", u.forgetPair)
	api("POST /api/sync", u.sync)
	api("POST /api/stop", u.stop)
	api("POST /api/pick-folder", u.pickFolder)
	api("GET /api/remote/ls", u.remoteLs)
	api("POST /api/remote/mkdir", u.remoteMkdir)
	api("POST /api/autostart", u.autostart)
	api("POST /api/show", func(*http.Request) (any, error) {
		if u.App.Show != nil {
			u.App.Show()
		}
		return nil, nil
	})
	api("POST /api/open-files", func(*http.Request) (any, error) {
		if u.App.OpenFiles != nil {
			u.App.OpenFiles()
		}
		return nil, nil
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Refuse other host names (DNS rebinding) and cross-site requests.
		if r.Host != u.Addr {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		if o := r.Header.Get("Origin"); o != "" && o != "http://"+u.Addr {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		mux.ServeHTTP(w, r)
	})
}

func body(r *http.Request, v any) error {
	return json.NewDecoder(http.MaxBytesReader(nil, r.Body, 1<<20)).Decode(v)
}

type serverView struct {
	ID      int64  `json:"id"`
	Label   string `json:"label"`
	Name    string `json:"name"`
	URL     string `json:"url"`
	User    string `json:"user"`
	Current bool   `json:"current"`
}

type pairView struct {
	Pair
	ServerLabel string `json:"serverLabel"`
	Live        *Live  `json:"live"`
	Pending     bool   `json:"pending"`
}

func (u *UI) state(*http.Request) (any, error) {
	c := u.App.Cfg
	cur := c.CurrentServer()
	var servers []serverView
	for _, s := range c.ServerList() {
		servers = append(servers, serverView{s.ID, s.Label(), s.Name, s.URL, s.User, cur != nil && s.ID == cur.ID})
	}
	var pairs []pairView
	for _, p := range c.PairList() {
		v := pairView{Pair: p}
		if s := c.Server(p.ServerID); s != nil {
			v.ServerLabel = s.Label()
		}
		if l, running, pending := u.App.LiveOf(p.ID); running {
			v.Live = &l
		} else {
			v.Pending = pending
		}
		pairs = append(pairs, v)
	}
	c.mu.Lock()
	auto := c.Autostart
	c.mu.Unlock()
	return map[string]any{
		"servers": servers, "pairs": pairs, "autostart": auto, "version": u.App.Version,
		"canPickFolder": u.App.PickFolder != nil, "canAutostart": u.App.SetAutostart != nil, "canOpenFiles": u.App.OpenFiles != nil,
	}, nil
}

func (u *UI) saveServer(r *http.Request) (any, error) {
	var in struct {
		ID                    int64
		Name, URL, User, Pass string
	}
	if err := body(r, &in); err != nil {
		return nil, err
	}
	if strings.TrimSpace(in.URL) == "" {
		return nil, errors.New("enter the server address")
	}
	c := u.App.Cfg
	s := &Server{}
	if in.ID != 0 {
		old := c.Server(in.ID)
		if old == nil {
			return nil, errors.New("that server was removed")
		}
		*s = *old
		if in.Pass == "" && in.User == old.User {
			in.Pass = old.Pass // editing without retyping the password keeps it
		}
	}
	cl := NewClient(in.URL, strings.TrimSpace(in.User), in.Pass, "")
	if _, err := cl.Connect(); err != nil {
		return nil, fmt.Errorf("could not connect: %w", err)
	}
	s.Name, s.URL, s.User, s.Pass, s.Token = strings.TrimSpace(in.Name), cl.Base, cl.User, in.Pass, cl.Token()
	id := c.SaveServer(s)
	c.SetCurrent(id)
	return map[string]int64{"id": id}, c.Save()
}

func (u *UI) setCurrent(r *http.Request) (any, error) {
	var in struct{ ID int64 }
	if err := body(r, &in); err != nil {
		return nil, err
	}
	if u.App.Cfg.Server(in.ID) == nil {
		return nil, errors.New("unknown server")
	}
	u.App.Cfg.SetCurrent(in.ID)
	if err := u.App.Cfg.Save(); err != nil {
		return nil, err
	}
	if u.App.OpenFiles != nil {
		u.App.OpenFiles()
	}
	return nil, nil
}

func (u *UI) removeServer(r *http.Request) (any, error) {
	var in struct{ ID int64 }
	if err := body(r, &in); err != nil {
		return nil, err
	}
	for _, p := range u.App.Cfg.RemoveServer(in.ID) {
		u.App.Stop(p.ID)
		u.App.state().Forget(p.ID)
	}
	return nil, u.App.Cfg.Save()
}

func (u *UI) savePair(r *http.Request) (any, error) {
	var in Pair
	if err := body(r, &in); err != nil {
		return nil, err
	}
	c := u.App.Cfg
	if c.Server(in.ServerID) == nil {
		return nil, errors.New("choose a server")
	}
	in.Local = strings.TrimSpace(in.Local)
	if fi, err := os.Stat(in.Local); err != nil || !fi.IsDir() {
		return nil, fmt.Errorf("the folder %q does not exist on this PC", in.Local)
	}
	remote, err := NormalizeRemote(in.Remote)
	if err != nil {
		return nil, err
	}
	in.Remote = remote
	if in.Mode != ModeMove {
		in.Mode = ModeTwoWay
	}
	if in.Interval < 0 {
		in.Interval = 0
	}
	if in.ID != 0 {
		old := c.Pair(in.ID)
		if old == nil {
			return nil, errors.New("that sync folder was removed")
		}
		// A different target or rule starts the comparison over.
		if old.Remote != in.Remote || old.Mode != in.Mode || old.Local != in.Local || old.ServerID != in.ServerID {
			u.App.state().Forget(in.ID)
		}
		in.LastRun, in.LastResult, in.LastOK = old.LastRun, old.LastResult, old.LastOK
	}
	id := c.SavePair(&in)
	return map[string]int64{"id": id}, c.Save()
}

func idOf(r *http.Request) (int64, error) {
	var in struct{ ID int64 }
	err := body(r, &in)
	return in.ID, err
}

func (u *UI) removePair(r *http.Request) (any, error) {
	id, err := idOf(r)
	if err != nil {
		return nil, err
	}
	u.App.Stop(id)
	u.App.Cfg.RemovePair(id)
	u.App.state().Forget(id)
	return nil, u.App.Cfg.Save()
}

func (u *UI) forgetPair(r *http.Request) (any, error) {
	id, err := idOf(r)
	if err == nil {
		u.App.state().Forget(id)
	}
	return nil, err
}

func (u *UI) sync(r *http.Request) (any, error) {
	id, err := idOf(r)
	if err == nil {
		u.App.SyncNow(id)
	}
	return nil, err
}

func (u *UI) stop(r *http.Request) (any, error) {
	id, err := idOf(r)
	if err == nil {
		u.App.Stop(id)
	}
	return nil, err
}

func (u *UI) pickFolder(*http.Request) (any, error) {
	if u.App.PickFolder == nil {
		return nil, errors.New("type the folder path")
	}
	p, err := u.App.PickFolder()
	return map[string]string{"path": p}, err
}

func (u *UI) remoteLs(r *http.Request) (any, error) {
	sid, _ := strconv.ParseInt(r.URL.Query().Get("server"), 10, 64)
	if u.App.Cfg.Server(sid) == nil {
		return nil, errors.New("unknown server")
	}
	p, err := NormalizeRemote(r.URL.Query().Get("p"))
	if err != nil {
		return nil, err
	}
	entries, err := u.App.Cfg.Client(sid).List(p)
	var ae *APIError
	if errors.As(err, &ae) && ae.Status == 404 {
		return map[string]any{"path": p, "dirs": []string{}, "missing": true}, nil
	}
	if err != nil {
		return nil, err
	}
	dirs := []string{}
	for _, e := range entries {
		if e.Dir {
			dirs = append(dirs, e.Name)
		}
	}
	return map[string]any{"path": p, "dirs": dirs}, nil
}

func (u *UI) remoteMkdir(r *http.Request) (any, error) {
	var in struct {
		Server int64
		Path   string
	}
	if err := body(r, &in); err != nil {
		return nil, err
	}
	p, err := NormalizeRemote(in.Path)
	if err != nil {
		return nil, err
	}
	return map[string]string{"path": p}, u.App.Cfg.Client(in.Server).Mkdirs(p)
}

func (u *UI) autostart(r *http.Request) (any, error) {
	var in struct{ On bool }
	if err := body(r, &in); err != nil {
		return nil, err
	}
	if u.App.SetAutostart != nil {
		if err := u.App.SetAutostart(in.On); err != nil {
			return nil, err
		}
	}
	c := u.App.Cfg
	c.mu.Lock()
	c.Autostart = in.On
	c.mu.Unlock()
	return nil, c.Save()
}

// TokenFor returns a fresh session token for the saved server at this
// origin, for the automatic sign-in in the file window.
func (a *App) TokenFor(origin string) string {
	for _, s := range a.Cfg.ServerList() {
		// The origin matches the server's address (which may add a path prefix).
		if !strings.HasPrefix(strings.ToLower(s.URL)+"/", strings.TrimRight(strings.ToLower(origin), "/")+"/") {
			continue
		}
		cl := a.Cfg.Client(s.ID)
		if _, err := cl.Connect(); err != nil {
			return ""
		}
		return cl.Token()
	}
	return ""
}

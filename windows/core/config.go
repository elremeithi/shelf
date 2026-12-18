package core

import (
	"encoding/base64"
	"encoding/json"
	"net/url"
	"os"
	"path/filepath"
	"sync"
)

// Protect and Unprotect seal secrets (passwords, session tokens) before they
// reach the disk. The Windows build sets them to DPAPI, which ties them to
// the Windows user account.
var (
	Protect   = func(b []byte) ([]byte, error) { return b, nil }
	Unprotect = func(b []byte) ([]byte, error) { return b, nil }
)

type Server struct {
	ID    int64  `json:"id"`
	Name  string `json:"name"`
	URL   string `json:"url"`
	User  string `json:"user"`
	Pass  string `json:"-"`
	Token string `json:"-"`
}

// Label is the name to show: the one given, or the host name.
func (s *Server) Label() string {
	if s.Name != "" {
		return s.Name
	}
	if u, err := url.Parse(s.URL); err == nil && u.Host != "" {
		return u.Hostname()
	}
	return s.URL
}

// Pair is one sync folder: a folder on this PC and one on a server.
type Pair struct {
	ID         int64  `json:"id"`
	ServerID   int64  `json:"server"`
	Local      string `json:"local"`
	Remote     string `json:"remote"`
	Mode       string `json:"mode"`     // "two-way" or "move"
	Interval   int    `json:"interval"` // minutes; 0 = only with Sync now
	LastRun    int64  `json:"lastRun"`
	LastResult string `json:"lastResult"`
	LastOK     bool   `json:"lastOk"`
}

type Config struct {
	mu         sync.Mutex
	dir        string
	Servers    []*Server `json:"servers"`
	Current    int64     `json:"current"`
	NextServer int64     `json:"nextServer"`
	Pairs      []*Pair   `json:"pairs"`
	NextPair   int64     `json:"nextPair"`
	Autostart  bool      `json:"autostart"`
}

type diskServer struct {
	*Server
	Pass  string `json:"pass"`
	Token string `json:"token"`
}

type diskConfig struct {
	Servers    []diskServer `json:"servers"`
	Current    int64        `json:"current"`
	NextServer int64        `json:"nextServer"`
	Pairs      []*Pair      `json:"pairs"`
	NextPair   int64        `json:"nextPair"`
	Autostart  bool         `json:"autostart"`
}

func seal(s string) string {
	if s == "" {
		return ""
	}
	b, err := Protect([]byte(s))
	if err != nil {
		return ""
	}
	return base64.StdEncoding.EncodeToString(b)
}

func unseal(s string) string {
	if s == "" {
		return ""
	}
	b, err := base64.StdEncoding.DecodeString(s)
	if err != nil {
		return ""
	}
	p, err := Unprotect(b)
	if err != nil {
		return ""
	}
	return string(p)
}

// LoadConfig reads dir/config.json, or starts empty.
func LoadConfig(dir string) (*Config, error) {
	c := &Config{dir: dir, NextServer: 1, NextPair: 1}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	b, err := os.ReadFile(filepath.Join(dir, "config.json"))
	if os.IsNotExist(err) {
		return c, nil
	}
	if err != nil {
		return nil, err
	}
	var d diskConfig
	if err := json.Unmarshal(b, &d); err != nil {
		return nil, err
	}
	for _, s := range d.Servers {
		if s.Server == nil {
			continue
		}
		s.Server.Pass, s.Server.Token = unseal(s.Pass), unseal(s.Token)
		c.Servers = append(c.Servers, s.Server)
	}
	c.Current, c.NextServer, c.Pairs, c.NextPair, c.Autostart = d.Current, max(d.NextServer, 1), d.Pairs, max(d.NextPair, 1), d.Autostart
	return c, nil
}

func (c *Config) Dir() string { return c.dir }

// Save writes the settings atomically. Callers hold no lock.
func (c *Config) Save() error {
	c.mu.Lock()
	d := diskConfig{Current: c.Current, NextServer: c.NextServer, Pairs: c.Pairs, NextPair: c.NextPair, Autostart: c.Autostart}
	for _, s := range c.Servers {
		d.Servers = append(d.Servers, diskServer{Server: s, Pass: seal(s.Pass), Token: seal(s.Token)})
	}
	c.mu.Unlock()
	b, _ := json.MarshalIndent(d, "", "  ")
	p := filepath.Join(c.dir, "config.json")
	if err := os.WriteFile(p+".tmp", b, 0o600); err != nil {
		return err
	}
	return os.Rename(p+".tmp", p)
}

func (c *Config) Server(id int64) *Server {
	c.mu.Lock()
	defer c.mu.Unlock()
	for _, s := range c.Servers {
		if s.ID == id {
			return s
		}
	}
	return nil
}

// CurrentServer is the server open in the file window, or nil.
func (c *Config) CurrentServer() *Server {
	if s := c.Server(c.Current); s != nil {
		return s
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.Servers) > 0 {
		c.Current = c.Servers[0].ID
		return c.Servers[0]
	}
	return nil
}

func (c *Config) SetCurrent(id int64) { c.mu.Lock(); c.Current = id; c.mu.Unlock() }

// SaveServer adds (ID 0) or replaces a server and returns its ID.
func (c *Config) SaveServer(s *Server) int64 {
	c.mu.Lock()
	defer c.mu.Unlock()
	if s.ID == 0 {
		s.ID = c.NextServer
		c.NextServer++
		c.Servers = append(c.Servers, s)
		return s.ID
	}
	for i, o := range c.Servers {
		if o.ID == s.ID {
			c.Servers[i] = s
		}
	}
	return s.ID
}

// RemoveServer forgets a server and its sync folders. No files are touched.
func (c *Config) RemoveServer(id int64) []*Pair {
	c.mu.Lock()
	defer c.mu.Unlock()
	var gone []*Pair
	keep := c.Pairs[:0]
	for _, p := range c.Pairs {
		if p.ServerID == id {
			gone = append(gone, p)
		} else {
			keep = append(keep, p)
		}
	}
	c.Pairs = keep
	servers := c.Servers[:0]
	for _, s := range c.Servers {
		if s.ID != id {
			servers = append(servers, s)
		}
	}
	c.Servers = servers
	if c.Current == id {
		c.Current = 0
		if len(c.Servers) > 0 {
			c.Current = c.Servers[0].ID
		}
	}
	return gone
}

func (c *Config) Pair(id int64) *Pair {
	c.mu.Lock()
	defer c.mu.Unlock()
	for _, p := range c.Pairs {
		if p.ID == id {
			return p
		}
	}
	return nil
}

// PairList is a snapshot of the sync folders.
func (c *Config) PairList() []Pair {
	c.mu.Lock()
	defer c.mu.Unlock()
	out := make([]Pair, len(c.Pairs))
	for i, p := range c.Pairs {
		out[i] = *p
	}
	return out
}

func (c *Config) ServerList() []Server {
	c.mu.Lock()
	defer c.mu.Unlock()
	out := make([]Server, len(c.Servers))
	for i, s := range c.Servers {
		out[i] = *s
	}
	return out
}

func (c *Config) SavePair(p *Pair) int64 {
	c.mu.Lock()
	defer c.mu.Unlock()
	if p.ID == 0 {
		p.ID = c.NextPair
		c.NextPair++
		c.Pairs = append(c.Pairs, p)
		return p.ID
	}
	for i, o := range c.Pairs {
		if o.ID == p.ID {
			c.Pairs[i] = p
		}
	}
	return p.ID
}

func (c *Config) RemovePair(id int64) {
	c.mu.Lock()
	defer c.mu.Unlock()
	keep := c.Pairs[:0]
	for _, p := range c.Pairs {
		if p.ID != id {
			keep = append(keep, p)
		}
	}
	c.Pairs = keep
}

// SetResult records the outcome of a sync run.
func (c *Config) SetResult(id int64, when int64, result string, ok bool) {
	c.mu.Lock()
	for _, p := range c.Pairs {
		if p.ID == id {
			p.LastRun, p.LastResult, p.LastOK = when, result, ok
		}
	}
	c.mu.Unlock()
}

// Client returns an API client for a saved server that stores new tokens.
func (c *Config) Client(id int64) *Client {
	s := c.Server(id)
	if s == nil {
		return NewClient("", "", "", "")
	}
	cl := NewClient(s.URL, s.User, s.Pass, s.Token)
	cl.OnToken = func(t string) {
		c.mu.Lock()
		for _, o := range c.Servers {
			if o.ID == id {
				o.Token = t
			}
		}
		c.mu.Unlock()
		c.Save()
	}
	return cl
}

package core

import (
	"path/filepath"
	"sync"
	"sync/atomic"
	"time"
)

// Live is what a running sync is doing, for the settings page and the tray.
type Live struct {
	Status string `json:"status"`
	File   string `json:"file"`
	Done   int64  `json:"done"`
	Total  int64  `json:"total"`
}

// App ties settings, scheduled syncs and the platform's window together.
type App struct {
	Cfg     *Config
	Version string

	// Set by the platform layer (Windows); nil where not available.
	PickFolder   func() (string, error)
	OpenFiles    func() // show the file window on the current server
	Show         func() // bring the window to the front (a second start of the app)
	SetAutostart func(on bool) error
	Notify       func(title, msg string) // a sync problem

	mu      sync.Mutex
	live    map[int64]*Live
	stops   map[int64]*atomic.Bool
	pending map[int64]bool
	queue   chan int64
}

func NewApp(cfg *Config, version string) *App {
	return &App{Cfg: cfg, Version: version, live: map[int64]*Live{}, stops: map[int64]*atomic.Bool{}, pending: map[int64]bool{}, queue: make(chan int64, 256)}
}

// AutostartFlag is whether starting with Windows is switched on.
func (a *App) AutostartFlag() bool { a.Cfg.mu.Lock(); defer a.Cfg.mu.Unlock(); return a.Cfg.Autostart }

func (a *App) SetAutostartFlag(on bool) {
	a.Cfg.mu.Lock()
	a.Cfg.Autostart = on
	a.Cfg.mu.Unlock()
	a.Cfg.Save()
}

func (a *App) state() StateStore { return StateStore{Dir: filepath.Join(a.Cfg.Dir(), "state")} }

// Start runs syncs one at a time, and starts scheduled ones when due.
func (a *App) Start() {
	go func() {
		for id := range a.queue {
			a.run(id)
		}
	}()
	go func() {
		for {
			now := time.Now().UnixMilli()
			for _, p := range a.Cfg.PairList() {
				if p.Interval > 0 && now-p.LastRun >= int64(p.Interval)*60_000 {
					a.enqueue(p.ID)
				}
			}
			time.Sleep(30 * time.Second)
		}
	}()
}

func (a *App) enqueue(id int64) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.pending[id] || a.live[id] != nil {
		return
	}
	a.pending[id] = true
	a.queue <- id
}

// SyncNow queues one folder, or (id < 0) every two-way folder.
func (a *App) SyncNow(id int64) {
	if id >= 0 {
		a.enqueue(id)
		return
	}
	for _, p := range a.Cfg.PairList() {
		if p.Mode == ModeTwoWay {
			a.enqueue(p.ID)
		}
	}
}

func (a *App) Stop(id int64) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if s := a.stops[id]; s != nil {
		s.Store(true)
	}
	delete(a.pending, id) // a queued run is skipped
}

func (a *App) LiveOf(id int64) (Live, bool, bool) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if l := a.live[id]; l != nil {
		return *l, true, false
	}
	return Live{}, false, a.pending[id]
}

// Busy reports how many folders are syncing or waiting, for the tray.
func (a *App) Busy() int {
	a.mu.Lock()
	defer a.mu.Unlock()
	return len(a.live) + len(a.pending)
}

func (a *App) run(id int64) {
	a.mu.Lock()
	if !a.pending[id] {
		a.mu.Unlock()
		return // stopped while waiting
	}
	delete(a.pending, id)
	p := a.Cfg.Pair(id)
	if p == nil || a.Cfg.Server(p.ServerID) == nil {
		a.mu.Unlock()
		return
	}
	live := &Live{Status: "Starting"}
	stop := &atomic.Bool{}
	a.live[id], a.stops[id] = live, stop
	pair := *p
	a.mu.Unlock()

	e := &Engine{
		C:      a.Cfg.Client(pair.ServerID),
		Local:  pair.Local,
		State:  a.state(),
		Cancel: stop.Load,
		Status: func(s string) {
			a.mu.Lock()
			live.Status, live.File, live.Done, live.Total = s, "", 0, 0
			a.mu.Unlock()
		},
		File: func(f string, d, t int64) {
			a.mu.Lock()
			live.File, live.Done, live.Total = f, d, t
			a.mu.Unlock()
		},
	}
	res := e.Run(pair.ID, pair.Remote, pair.Mode)
	ok := res.Fatal == "" && res.Failed == 0
	summary := res.Summary()
	for i, er := range res.Errors {
		if i == 3 {
			break
		}
		summary += "\n" + er
	}
	a.Cfg.SetResult(id, time.Now().UnixMilli(), summary, ok)
	a.Cfg.Save()
	a.mu.Lock()
	delete(a.live, id)
	delete(a.stops, id)
	a.mu.Unlock()
	if !ok && res.Fatal != "Stopped" && a.Notify != nil {
		a.Notify("Sync problem: "+filepath.Base(pair.Local), res.Summary())
	}
}

// Shelf Sync for Windows: the Shelf file browser in a window, folder sync in
// the background, and a tray icon.
package main

import (
	_ "embed"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
	"unsafe"

	"fyne.io/systray"
	webview2 "github.com/jchv/go-webview2"
	"github.com/sqweek/dialog"
	"golang.org/x/sys/windows"

	"shelfsync/core"
)

//go:embed winres/icon.ico
var trayIcon []byte

const webview2Download = "https://go.microsoft.com/fwlink/p/?LinkId=2124703"

var (
	user32       = windows.NewLazySystemDLL("user32.dll")
	setForegnd   = user32.NewProc("SetForegroundWindow")
	messageBoxW  = user32.NewProc("MessageBoxW")
	showWindowFn = user32.NewProc("ShowWindow")
)

func init() { runtime.LockOSThread() } // the window lives on the main thread

type shell struct {
	app  *core.App
	ui   *core.UI
	data string

	mu     sync.Mutex
	w      webview2.WebView
	next   string // address to open in the next window
	showCh chan struct{}
}

func main() {
	tray := flag.Bool("tray", false, "start in the system tray without a window")
	flag.Parse()

	appData, _ := os.UserConfigDir() // %APPDATA%
	data := filepath.Join(appData, "ShelfSync")
	if forwardToRunning(data) {
		return
	}
	mutex, err := windows.CreateMutex(nil, false, windows.StringToUTF16Ptr(`Local\ShelfSync`))
	if errors.Is(err, windows.ERROR_ALREADY_EXISTS) {
		// Another copy is starting up; give it a moment and ask it to show.
		time.Sleep(1500 * time.Millisecond)
		forwardToRunning(data)
		return
	}
	defer windows.CloseHandle(mutex)

	core.Protect, core.Unprotect = dpapiProtect, dpapiUnprotect
	cfg, err := core.LoadConfig(data)
	if err != nil {
		messageBox("Shelf Sync", "Cannot read the settings in "+data+":\n"+err.Error())
		return
	}
	s := &shell{data: data, showCh: make(chan struct{}, 1)}
	s.app = core.NewApp(cfg, version)
	s.app.PickFolder = pickFolder
	s.app.SetAutostart = setAutostart
	s.app.OpenFiles = func() { s.open(s.filesURL()) }
	s.app.Show = func() { s.open("") }
	s.app.Notify = func(title, msg string) { systray.SetTooltip(trim(title+": "+msg, 120)) }
	s.app.Start()
	if s.ui, err = core.StartUI(s.app); err != nil {
		messageBox("Shelf Sync", "Cannot start: "+err.Error())
		return
	}
	// Lets a second start of the app find this one.
	os.WriteFile(filepath.Join(data, "running.json"), fmt.Appendf(nil, `{"addr":%q,"key":%q}`, s.ui.Addr, s.ui.Key), 0o600)
	defer os.Remove(filepath.Join(data, "running.json"))

	go s.runTray()

	first := !*tray
	for {
		if first {
			s.window()
		}
		first = true
		<-s.showCh
	}
}

// forwardToRunning asks an already running copy to show its window.
func forwardToRunning(data string) bool {
	b, err := os.ReadFile(filepath.Join(data, "running.json"))
	if err != nil {
		return false
	}
	var r struct{ Addr, Key string }
	if json.Unmarshal(b, &r) != nil {
		return false
	}
	req, _ := http.NewRequest("POST", "http://"+r.Addr+"/api/show", strings.NewReader("{}"))
	req.Header.Set("X-Key", r.Key)
	c := &http.Client{Timeout: 3 * time.Second}
	res, err := c.Do(req)
	if err != nil {
		return false
	}
	res.Body.Close()
	return res.StatusCode == 200
}

func (s *shell) filesURL() string {
	if srv := s.app.Cfg.CurrentServer(); srv != nil {
		return srv.URL + "/"
	}
	return s.ui.URL()
}

// open shows the window at an address ("" keeps the page it is on).
func (s *shell) open(addr string) {
	s.mu.Lock()
	w := s.w
	if w == nil {
		s.next = addr
		s.mu.Unlock()
		select {
		case s.showCh <- struct{}{}:
		default:
		}
		return
	}
	s.mu.Unlock()
	w.Dispatch(func() {
		if addr != "" {
			w.Navigate(addr)
		}
		hwnd := uintptr(w.Window())
		showWindowFn.Call(hwnd, 9) // SW_RESTORE
		setForegnd.Call(hwnd)
	})
}

// window opens the file window and returns when it is closed; syncing and
// the tray carry on.
func (s *shell) window() {
	local, _ := os.UserCacheDir() // %LOCALAPPDATA%
	w := webview2.NewWithOptions(webview2.WebViewOptions{
		AutoFocus: true,
		DataPath:  filepath.Join(local, "ShelfSync", "WebView2"),
		WindowOptions: webview2.WindowOptions{
			Title: "Shelf", Width: 1280, Height: 860, IconId: 1, Center: true,
		},
	})
	if w == nil {
		if messageBoxYesNo("Shelf Sync", "Shelf Sync needs the Microsoft Edge WebView2 Runtime to show files. It is part of Windows 11 and most Windows 10 PCs.\n\nOpen the download page now? Folder sync keeps running in the tray either way.") {
			exec.Command("rundll32", "url.dll,FileProtocolHandler", webview2Download).Start()
		}
		return
	}
	w.Bind("shelfDesk_info", s.info)
	w.Bind("shelfDesk_switch", func(id int64) {
		if s.app.Cfg.Server(id) == nil {
			return
		}
		s.app.Cfg.SetCurrent(id)
		s.app.Cfg.Save()
		u := s.filesURL()
		w.Dispatch(func() { w.Navigate(u) })
	})
	w.Bind("shelfDesk_openSync", func() { u := s.ui.URL(); w.Dispatch(func() { w.Navigate(u) }) })
	w.Bind("shelfDesk_token", s.token)
	w.Init(core.InjectJS)

	s.mu.Lock()
	s.w = w
	addr := s.next
	s.next = ""
	s.mu.Unlock()
	if addr == "" {
		addr = s.filesURL()
	}
	w.Navigate(addr)
	w.Run()
	s.mu.Lock()
	s.w = nil
	s.mu.Unlock()
	w.Destroy()
}

func (s *shell) info() string {
	type sv struct {
		ID    int64  `json:"id"`
		Label string `json:"label"`
	}
	out := struct {
		Current int64 `json:"current"`
		Servers []sv  `json:"servers"`
	}{Servers: []sv{}}
	if cur := s.app.Cfg.CurrentServer(); cur != nil {
		out.Current = cur.ID
	}
	for _, srv := range s.app.Cfg.ServerList() {
		out.Servers = append(out.Servers, sv{srv.ID, srv.Label()})
	}
	b, _ := json.Marshal(out)
	return string(b)
}

// token is called on the window's thread, so it never waits long.
func (s *shell) token(origin string) string {
	ch := make(chan string, 1)
	go func() { ch <- s.app.TokenFor(origin) }()
	select {
	case t := <-ch:
		return t
	case <-time.After(4 * time.Second):
		return "" // the page shows its own login
	}
}

func (s *shell) runTray() {
	runtime.LockOSThread()
	systray.Run(func() {
		systray.SetIcon(trayIcon)
		systray.SetTitle("Shelf Sync")
		systray.SetTooltip("Shelf Sync")
		systray.SetOnTapped(func() { s.open("") })
		open := systray.AddMenuItem("Open Shelf", "Browse the server")
		syncs := systray.AddMenuItem("Sync folders…", "Sync settings and status")
		now := systray.AddMenuItem("Sync all now", "Sync every two-way folder now")
		systray.AddSeparator()
		auto := systray.AddMenuItemCheckbox("Start with Windows", "Start in the tray when you sign in", s.autostartOn())
		systray.AddSeparator()
		quit := systray.AddMenuItem("Quit", "Stop syncing and close Shelf Sync")
		go func() {
			for {
				select {
				case <-open.ClickedCh:
					s.open(s.filesURL())
				case <-syncs.ClickedCh:
					s.open(s.ui.URL())
				case <-now.ClickedCh:
					s.app.SyncNow(-1)
				case <-auto.ClickedCh:
					on := !auto.Checked()
					if err := setAutostart(on); err == nil {
						if on {
							auto.Check()
						} else {
							auto.Uncheck()
						}
						s.app.SetAutostartFlag(on)
					}
				case <-quit.ClickedCh:
					systray.Quit()
				}
			}
		}()
		go func() {
			for {
				if n := s.app.Busy(); n > 0 {
					systray.SetTooltip(fmt.Sprintf("Shelf Sync: syncing %d folder(s)", n))
				}
				// The settings page can switch starting with Windows too.
				if on := s.app.AutostartFlag(); on != auto.Checked() {
					if on {
						auto.Check()
					} else {
						auto.Uncheck()
					}
				}
				time.Sleep(3 * time.Second)
			}
		}()
	}, func() {
		os.Remove(filepath.Join(s.data, "running.json"))
		os.Exit(0)
	})
}

func (s *shell) autostartOn() bool { return s.app.AutostartFlag() }

func pickFolder() (string, error) {
	// The folder dialog needs COM on the calling thread.
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	windows.CoInitializeEx(0, windows.COINIT_APARTMENTTHREADED)
	defer windows.CoUninitialize()
	p, err := dialog.Directory().Title("Choose a folder to sync").Browse()
	if errors.Is(err, dialog.ErrCancelled) {
		return "", nil
	}
	return p, err
}

func messageBox(title, text string) {
	t, _ := windows.UTF16PtrFromString(title)
	m, _ := windows.UTF16PtrFromString(text)
	messageBoxW.Call(0, uintptr(unsafe.Pointer(m)), uintptr(unsafe.Pointer(t)), 0x40) // MB_ICONINFORMATION
}

func messageBoxYesNo(title, text string) bool {
	t, _ := windows.UTF16PtrFromString(title)
	m, _ := windows.UTF16PtrFromString(text)
	r, _, _ := messageBoxW.Call(0, uintptr(unsafe.Pointer(m)), uintptr(unsafe.Pointer(t)), 0x04|0x20) // MB_YESNO|MB_ICONQUESTION
	return r == 6                                                                                     // IDYES
}

func trim(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n-1] + "…"
}

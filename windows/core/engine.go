package core

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

// The sync rules are the same as in the Android app.
//
// Move: every file is uploaded, the server confirms it holds exactly those
// bytes (SHA-256), and only then is the local copy deleted.
//
// Two-way: new and changed files go both ways. Nothing is ever deleted by a
// sync, on either side; a file deleted on one side is left alone on the
// other. A local edit that replaces a server file moves the old one into the
// folder's hidden .shelf-versions, and when both sides changed a file, both
// copies are kept.
const (
	ModeTwoWay = "two-way"
	ModeMove   = "move"

	settle    = 60 * time.Second // files this new may still be being written
	slack     = 2000             // ms of modification time difference treated as equal
	partExt   = ".shelfpart"
	saveEvery = 25
)

type Result struct {
	Uploaded, Downloaded, DeletedLocal, Conflicts, Failed, SkippedRecent int
	Bytes                                                                int64
	Errors                                                               []string
	Fatal                                                                string
}

func (r *Result) Summary() string {
	if r.Fatal != "" {
		return r.Fatal
	}
	var p []string
	add := func(n int, s string) {
		if n > 0 {
			p = append(p, fmt.Sprintf("%d %s", n, s))
		}
	}
	add(r.Uploaded, "uploaded")
	add(r.Downloaded, "downloaded")
	add(r.DeletedLocal, "removed from this PC")
	add(r.Conflicts, "conflicts kept as copies")
	add(r.Failed, "failed")
	add(r.SkippedRecent, "still being written, next time")
	if len(p) == 0 {
		return "Up to date"
	}
	return strings.Join(p, ", ")
}

// Rec is what both sides looked like after the last two-way sync.
type Rec struct {
	LS, LM, RS, RM int64
}

// StateStore keeps Recs per sync folder in dir/<id>.json.
type StateStore struct{ Dir string }

func (s StateStore) file(id int64) string { return filepath.Join(s.Dir, fmt.Sprintf("%d.json", id)) }

func (s StateStore) Load(id int64) map[string]Rec {
	out := map[string]Rec{}
	b, err := os.ReadFile(s.file(id))
	if err == nil {
		json.Unmarshal(b, &out)
	}
	return out
}

func (s StateStore) Save(id int64, m map[string]Rec) error {
	os.MkdirAll(s.Dir, 0o700)
	b, _ := json.Marshal(m)
	if err := os.WriteFile(s.file(id)+".tmp", b, 0o600); err != nil {
		return err
	}
	return os.Rename(s.file(id)+".tmp", s.file(id))
}

func (s StateStore) Forget(id int64) { os.Remove(s.file(id)) }

type Engine struct {
	C       *Client
	Local   string // the folder on this PC
	State   StateStore
	Status  func(string)
	File    func(path string, done, total int64)
	Cancel  func() bool
	Now     time.Time
	res     *Result
	present map[string]bool // local folders, to know which to create
}

type localFile struct {
	size, mtime int64
}

// skipName reports names that are never synced: hidden files, our partial
// downloads, Windows and Office housekeeping files.
func skipName(name string) bool {
	l := strings.ToLower(name)
	return strings.HasPrefix(name, ".") || l == "desktop.ini" || l == "thumbs.db" || strings.HasPrefix(name, "~$") || strings.HasSuffix(l, ".tmp")
}

func (e *Engine) list() (map[string]localFile, error) {
	out := map[string]localFile{}
	root := filepath.Clean(e.Local)
	fi, err := os.Stat(root)
	if err != nil || !fi.IsDir() {
		return nil, fmt.Errorf("the folder %s is not available", e.Local)
	}
	err = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if p == root {
			return nil
		}
		if skipName(d.Name()) || isHiddenFile(p) {
			if d.IsDir() {
				return fs.SkipDir
			}
			return nil
		}
		if d.IsDir() || !d.Type().IsRegular() {
			return nil
		}
		info, err := d.Info()
		if err != nil {
			return nil
		}
		rel, _ := filepath.Rel(root, p)
		out[filepath.ToSlash(rel)] = localFile{info.Size(), info.ModTime().UnixMilli()}
		return nil
	})
	return out, err
}

func (e *Engine) abs(rel string) string { return filepath.Join(e.Local, filepath.FromSlash(rel)) }

func (e *Engine) cancelled() bool { return e.Cancel != nil && e.Cancel() }

func (e *Engine) status(s string) {
	if e.Status != nil {
		e.Status(s)
	}
}

func near(a, b int64) bool { return a-b <= slack && b-a <= slack }

func same(size, mtime, size2, mtime2 int64) bool { return size == size2 && near(mtime, mtime2) }

// NormalizeRemote cleans a server folder path.
func NormalizeRemote(p string) (string, error) {
	var segs []string
	for _, s := range strings.Split(strings.ReplaceAll(p, "\\", "/"), "/") {
		switch s {
		case "", ".":
		case "..":
			return "", errors.New("invalid server folder")
		default:
			segs = append(segs, s)
		}
	}
	return "/" + strings.Join(segs, "/"), nil
}

func join(root, rel string) string {
	if root == "/" {
		return "/" + rel
	}
	return root + "/" + rel
}

// Run syncs once and reports what happened.
func (e *Engine) Run(id int64, remote, mode string) *Result {
	e.res = &Result{}
	if e.Now.IsZero() {
		e.Now = time.Now()
	}
	root, err := NormalizeRemote(remote)
	if err == nil {
		err = e.run(id, root, mode)
	}
	if err != nil {
		if e.cancelled() {
			e.res.Fatal = "Stopped"
		} else {
			e.res.Fatal = message(err)
		}
	}
	return e.res
}

func (e *Engine) run(id int64, root, mode string) error {
	e.status("Checking the server folder")
	t, err := e.C.Tree(root)
	if err != nil {
		return err
	}
	if !t.Exists {
		e.status("Creating " + root + " on the server")
		if err := e.C.Mkdirs(root); err != nil {
			return err
		}
		if t, err = e.C.Tree(root); err != nil {
			return err
		}
	}
	if mode == ModeMove {
		return e.move(root, t)
	}
	conflicts, err := e.twoWay(id, root, t)
	if err == nil && conflicts > 0 && !e.cancelled() {
		// Conflict copies were made on the server; one more pass brings them here.
		if t, err = e.C.Tree(root); err == nil {
			_, err = e.twoWay(id, root, t)
		}
	}
	return err
}

func sha256File(p string, cancel func() bool) (string, error) {
	f, err := os.Open(p)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	buf := make([]byte, 1<<20)
	for {
		if cancel != nil && cancel() {
			return "", errCancelled
		}
		n, err := f.Read(buf)
		h.Write(buf[:n])
		if err == io.EOF {
			return hex.EncodeToString(h.Sum(nil)), nil
		}
		if err != nil {
			return "", err
		}
	}
}

func (e *Engine) move(root string, t *Tree) error {
	if !t.Writable {
		return fmt.Errorf("Shelf cannot write to %s on the server", root)
	}
	e.status("Reading the folder")
	files, err := e.list()
	if err != nil {
		return err
	}
	keys := sorted(files)
	streak := 0
	for i, p := range keys {
		if e.cancelled() {
			return errCancelled
		}
		f := files[p]
		if e.Now.UnixMilli()-f.mtime < settle.Milliseconds() {
			e.res.SkippedRecent++
			continue
		}
		e.status(fmt.Sprintf("Moving %d of %d: %s", i+1, len(keys), p))
		err := func() error {
			sum, err := sha256File(e.abs(p), e.Cancel)
			if err != nil {
				return err
			}
			r, onServer := t.Files[p]
			if onServer && r.Size == f.size {
				if h, err := e.C.Hash(join(root, p)); err == nil && h == sum {
					return e.deleteLocal(p)
				}
			}
			u, err := e.upload(root, p, f, sum, "keep")
			if err != nil {
				return err
			}
			if !strings.EqualFold(u.Sha256, sum) {
				return errors.New("checksum mismatch")
			}
			e.res.Uploaded++
			e.res.Bytes += f.size
			// Only now, with the server's copy confirmed, does the local copy go.
			return e.deleteLocal(p)
		}()
		if err != nil {
			streak++
			if e.failed(p, err, streak) {
				return err
			}
		} else {
			streak = 0
		}
	}
	e.removeEmptyFolders()
	return nil
}

func (e *Engine) deleteLocal(p string) error {
	if err := os.Remove(e.abs(p)); err != nil {
		return err
	}
	e.res.DeletedLocal++
	return nil
}

func (e *Engine) removeEmptyFolders() {
	var dirs []string
	filepath.WalkDir(e.Local, func(p string, d fs.DirEntry, err error) error {
		if err == nil && d.IsDir() && p != filepath.Clean(e.Local) {
			if skipName(d.Name()) {
				return fs.SkipDir
			}
			dirs = append(dirs, p)
		}
		return nil
	})
	sort.Slice(dirs, func(i, j int) bool { return len(dirs[i]) > len(dirs[j]) }) // deepest first
	for _, d := range dirs {
		os.Remove(d) // only succeeds when empty
	}
}

func sorted[T any](m map[string]T) []string {
	k := make([]string, 0, len(m))
	for p := range m {
		k = append(k, p)
	}
	sort.Strings(k)
	return k
}

func (e *Engine) twoWay(id int64, root string, t *Tree) (int, error) {
	e.status("Reading the folder")
	files, err := e.list()
	if err != nil {
		return 0, err
	}
	prev := e.State.Load(id)
	next := map[string]Rec{}
	for k, v := range prev {
		next[k] = v
	}
	all := map[string]bool{}
	for p := range files {
		all[p] = true
	}
	for p := range t.Files {
		all[p] = true
	}
	for p := range prev {
		all[p] = true
	}
	keys := sorted(all)
	conflicts, streak, sinceSave := 0, 0, 0
	for i, p := range keys {
		if e.cancelled() {
			break
		}
		l, hasL := files[p]
		r, hasR := t.Files[p]
		was, hasWas := prev[p]
		known := hasWas && hasL && same(l.size, l.mtime, was.LS, was.LM)
		if hasL && !known && e.Now.UnixMilli()-l.mtime < settle.Milliseconds() {
			e.res.SkippedRecent++
			continue
		}
		step := fmt.Sprintf("%d of %d: ", i+1, len(keys))
		err := func() error {
			switch {
			case hasL && hasR:
				lc := !hasWas || !same(l.size, l.mtime, was.LS, was.LM)
				rc := !hasWas || !same(r.Size, r.MTime, was.RS, was.RM)
				switch {
				case !lc && !rc:
					return nil
				case !hasWas || (lc && rc):
					if l.size == r.Size && (near(l.mtime, r.MTime) || e.sameContent(root, p)) {
						next[p] = Rec{l.size, l.mtime, r.Size, r.MTime}
						return nil
					}
					conflicts++
					return e.conflict(root, p, l, r, next)
				case lc:
					if !t.Writable {
						return nil
					}
					e.status(step + "uploading " + p)
					if _, err := e.upload(root, p, l, "", "backup"); err != nil {
						return err
					}
					e.res.Uploaded++
					e.res.Bytes += l.size
					next[p] = Rec{l.size, l.mtime, l.size, l.mtime}
				default:
					e.status(step + "downloading " + p)
					nl, err := e.download(root, p, r)
					if err != nil {
						return err
					}
					next[p] = Rec{nl.size, nl.mtime, r.Size, r.MTime}
				}
			case hasL:
				// Here only. Synced before means it was deleted on the server: leave it.
				if hasWas && same(l.size, l.mtime, was.LS, was.LM) {
					return nil
				}
				if !t.Writable {
					return nil
				}
				e.status(step + "uploading " + p)
				u, err := e.upload(root, p, l, "", "keep")
				if err != nil {
					return err
				}
				e.res.Uploaded++
				e.res.Bytes += l.size
				if u.Path == join(root, p) {
					next[p] = Rec{l.size, l.mtime, l.size, l.mtime}
				}
			case hasR:
				// On the server only. Synced before means it was deleted here: leave it.
				if hasWas && same(r.Size, r.MTime, was.RS, was.RM) {
					return nil
				}
				e.status(step + "downloading " + p)
				nl, err := e.download(root, p, r)
				if err != nil {
					return err
				}
				next[p] = Rec{nl.size, nl.mtime, r.Size, r.MTime}
			default:
				delete(next, p) // gone on both sides
			}
			return nil
		}()
		if err != nil {
			streak++
			if e.failed(p, err, streak) {
				e.State.Save(id, next)
				return conflicts, err
			}
			continue
		}
		streak = 0
		if sinceSave++; sinceSave >= saveEvery {
			e.State.Save(id, next)
			sinceSave = 0
		}
	}
	return conflicts, e.State.Save(id, next)
}

// conflict keeps the local version on the server under a new name, then takes the server's.
func (e *Engine) conflict(root, p string, l localFile, r RemoteFile, next map[string]Rec) error {
	e.status("Both sides changed " + p + ", keeping both")
	u, err := e.upload(root, p, l, "", "keep")
	if err != nil {
		return err
	}
	e.res.Uploaded++
	e.res.Bytes += l.size
	e.res.Conflicts++
	if !u.Duplicate {
		nl, err := e.download(root, p, r)
		if err != nil {
			return err
		}
		next[p] = Rec{nl.size, nl.mtime, r.Size, r.MTime}
	}
	return nil
}

func (e *Engine) sameContent(root, p string) bool {
	e.status("Comparing " + p)
	a, err := sha256File(e.abs(p), e.Cancel)
	if err != nil {
		return false
	}
	b, err := e.C.Hash(join(root, p))
	return err == nil && a == b
}

func (e *Engine) upload(root, p string, f localFile, sum, mode string) (*UploadResult, error) {
	if sum == "" {
		var err error
		if sum, err = sha256File(e.abs(p), e.Cancel); err != nil {
			return nil, err
		}
	}
	dir, name := path.Split(p)
	target := root
	if dir != "" {
		target = join(root, strings.TrimSuffix(dir, "/"))
	}
	open := func() (io.ReadSeekCloser, error) { return os.Open(e.abs(p)) }
	return e.C.Upload(target, name, f.size, f.mtime, sum, mode, open, func(d, t int64) {
		if e.File != nil {
			e.File(p, d, t)
		}
	}, e.Cancel)
}

func partPath(abs string) string {
	return filepath.Join(filepath.Dir(abs), "."+filepath.Base(abs)+partExt)
}

// download fetches a server file into a hidden part file next to it, which
// a later run continues, then gives it the server's date and moves it into place.
func (e *Engine) download(root, p string, r RemoteFile) (localFile, error) {
	dst := e.abs(p)
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return localFile{}, err
	}
	part := partPath(dst)
	var have int64
	if fi, err := os.Stat(part); err == nil && fi.Size() <= r.Size {
		have = fi.Size()
	}
	flag := os.O_WRONLY | os.O_CREATE
	if have > 0 {
		flag |= os.O_APPEND
	} else {
		flag |= os.O_TRUNC
	}
	f, err := os.OpenFile(part, flag, 0o644)
	if err != nil {
		return localFile{}, err
	}
	markHidden(part)
	err = e.C.Download(join(root, p), have, r.Size, f, func(d, t int64) {
		if e.File != nil {
			e.File(p, d, t)
		}
	}, e.Cancel)
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return localFile{}, err
	}
	mt := time.UnixMilli(r.MTime)
	os.Chtimes(part, mt, mt)
	unmarkHidden(part)
	if err := os.Rename(part, dst); err != nil {
		return localFile{}, err
	}
	e.res.Downloaded++
	e.res.Bytes += r.Size
	fi, err := os.Stat(dst)
	if err != nil {
		return localFile{}, err
	}
	return localFile{fi.Size(), fi.ModTime().UnixMilli()}, nil
}

// failed records a failure; true means stop (the connection looks gone).
func (e *Engine) failed(p string, err error, streak int) bool {
	if e.cancelled() {
		return true
	}
	e.res.Failed++
	if len(e.res.Errors) < 20 {
		e.res.Errors = append(e.res.Errors, p+": "+message(err))
	}
	var ae *APIError
	return !errors.As(err, &ae) && streak >= 3
}

func message(err error) string {
	var ne net.Error
	if errors.As(err, &ne) {
		return "Cannot reach the server (" + err.Error() + ")"
	}
	return err.Error()
}

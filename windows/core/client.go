// Package core is the platform-neutral part of Shelf Sync for Windows: the
// server API client, the folder sync engine, settings and the local settings
// page. The Windows window, tray and dialogs live in package main.
package core

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	UploadChunk   = 8 << 20  // far below Cloudflare's 100 MB request limit
	DownloadChunk = 16 << 20 // short requests survive proxies and flaky links
)

// APIError is an answer from the server with an HTTP error status.
type APIError struct {
	Status int
	Msg    string
}

func (e *APIError) Error() string { return e.Msg }

// Client talks to one Shelf server.
type Client struct {
	Base, User, Pass string
	mu               sync.Mutex
	token            string
	OnToken          func(string)
	HTTP             *http.Client
}

func NewClient(base, user, pass, token string) *Client {
	b := strings.TrimSpace(base)
	if !strings.HasPrefix(strings.ToLower(b), "http://") && !strings.HasPrefix(strings.ToLower(b), "https://") {
		b = "http://" + b
	}
	b = strings.TrimRight(b, "/")
	return &Client{Base: b, User: user, Pass: pass, token: token, HTTP: &http.Client{Timeout: 0}}
}

func (c *Client) Token() string { c.mu.Lock(); defer c.mu.Unlock(); return c.token }

func (c *Client) setToken(t string) {
	c.mu.Lock()
	c.token = t
	c.mu.Unlock()
	if c.OnToken != nil {
		c.OnToken(t)
	}
}

func (c *Client) do(method, path string, body io.Reader, size int64, hdr map[string]string, timeout time.Duration) (*http.Response, error) {
	req, err := http.NewRequest(method, c.Base+path, body)
	if err != nil {
		return nil, err
	}
	if size >= 0 && body != nil {
		req.ContentLength = size
	}
	req.Header.Set("X-Shelf", "1")
	if t := c.Token(); t != "" {
		req.Header.Set("Authorization", "Bearer "+t)
	}
	for k, v := range hdr {
		req.Header.Set(k, v)
	}
	hc := *c.HTTP
	if timeout > 0 {
		hc.Timeout = timeout
	}
	return hc.Do(req)
}

func decode(res *http.Response, out any) error {
	defer res.Body.Close()
	b, err := io.ReadAll(res.Body)
	if err != nil {
		return err
	}
	if res.StatusCode >= 400 {
		var e struct {
			Error  string `json:"error"`
			Offset *int64 `json:"offset"`
		}
		json.Unmarshal(b, &e)
		if res.StatusCode == 409 && e.Offset != nil {
			return &offsetError{*e.Offset}
		}
		msg := e.Error
		if msg == "" {
			msg = fmt.Sprintf("HTTP %d from the server", res.StatusCode)
		}
		return &APIError{res.StatusCode, msg}
	}
	if out == nil {
		return nil
	}
	if err := json.Unmarshal(b, out); err != nil {
		return errors.New("the server sent an unexpected answer; is this the address of a Shelf server?")
	}
	return nil
}

type offsetError struct{ offset int64 }

func (e *offsetError) Error() string { return "offset mismatch" }

// call runs a JSON request, logging in again once if the session expired.
func (c *Client) call(method, path string, in any, out any) error {
	for attempt := 0; attempt < 2; attempt++ {
		var body io.Reader
		size := int64(-1)
		if in != nil {
			b, _ := json.Marshal(in)
			body, size = bytes.NewReader(b), int64(len(b))
		}
		res, err := c.do(method, path, body, size, map[string]string{"Content-Type": "application/json"}, 60*time.Second)
		if err != nil {
			return err
		}
		err = decode(res, out)
		var ae *APIError
		if attempt == 0 && errors.As(err, &ae) && ae.Status == 401 && c.User != "" {
			if lerr := c.Login(); lerr != nil {
				return lerr
			}
			continue
		}
		return err
	}
	return nil
}

func q(s string) string { return url.QueryEscape(s) }

// Me is what /api/me reports.
type Me struct {
	App      string `json:"app"`
	Version  string `json:"version"`
	Build    string `json:"build"`
	Sync     int    `json:"sync"`
	Authed   bool   `json:"authed"`
	Login    bool   `json:"login"`
	Readonly bool   `json:"readonly"`
}

func (c *Client) Me() (*Me, error) {
	var m Me
	res, err := c.do("GET", "/api/me", nil, -1, nil, 20*time.Second)
	if err != nil {
		return nil, fmt.Errorf("cannot reach the server: %w", err)
	}
	if err := decode(res, &m); err != nil {
		return nil, err
	}
	return &m, nil
}

// Connect checks the address and logs in when needed.
func (c *Client) Connect() (*Me, error) {
	m, err := c.Me()
	if err != nil {
		return nil, err
	}
	if m.App != "shelf" || m.Sync < 1 {
		return nil, errors.New("this server does not support sync; update Shelf on the server to the latest version")
	}
	if !m.Authed {
		if err := c.Login(); err != nil {
			return nil, err
		}
	}
	return m, nil
}

func (c *Client) Login() error {
	b, _ := json.Marshal(map[string]string{"user": c.User, "password": c.Pass})
	req, _ := http.NewRequest("POST", c.Base+"/api/login", bytes.NewReader(b))
	req.Header.Set("Content-Type", "application/json")
	hc := *c.HTTP
	hc.Timeout = 30 * time.Second
	res, err := hc.Do(req)
	if err != nil {
		return fmt.Errorf("cannot reach the server: %w", err)
	}
	var out struct{ Token string }
	if err := decode(res, &out); err != nil {
		return err
	}
	c.setToken(out.Token)
	return nil
}

// Entry is one item of a folder listing.
type Entry struct {
	Name  string `json:"n"`
	Dir   bool   `json:"d"`
	Size  int64  `json:"s"`
	MTime int64  `json:"m"`
}

func (c *Client) List(p string) ([]Entry, error) {
	var out struct{ Entries []Entry }
	err := c.call("GET", "/api/ls?p="+q(p), nil, &out)
	return out.Entries, err
}

// RemoteFile is a file in a server tree: size and modification time (ms).
type RemoteFile struct {
	Size, MTime int64
}

type Tree struct {
	Exists, Writable bool
	Files            map[string]RemoteFile
}

func (c *Client) Tree(p string) (*Tree, error) {
	var raw struct {
		Exists   bool  `json:"exists"`
		Writable *bool `json:"writable"`
		Files    []struct {
			P string `json:"p"`
			S int64  `json:"s"`
			M int64  `json:"m"`
		} `json:"files"`
	}
	if err := c.call("GET", "/api/sync/tree?p="+q(p), nil, &raw); err != nil {
		return nil, err
	}
	t := &Tree{Exists: raw.Exists, Writable: raw.Writable == nil || *raw.Writable, Files: map[string]RemoteFile{}}
	for _, f := range raw.Files {
		t.Files[f.P] = RemoteFile{f.S, f.M}
	}
	return t, nil
}

func (c *Client) Hash(p string) (string, error) {
	var out struct{ Sha256 string }
	err := c.call("GET", "/api/sync/hash?p="+q(p), nil, &out)
	return out.Sha256, err
}

func (c *Client) Mkdirs(p string) error {
	return c.call("POST", "/api/sync/mkdir", map[string]string{"path": p}, nil)
}

// Progress reports bytes done of the current file.
type Progress func(done, total int64)

// UploadResult is the server's answer to the last chunk.
type UploadResult struct {
	Path      string `json:"path"`
	Size      int64  `json:"size"`
	Sha256    string `json:"sha256"`
	Duplicate bool   `json:"duplicate"`
}

// Source opens the file being uploaded, positioned at the start.
type Source func() (io.ReadSeekCloser, error)

func uploadID(path string, size, mtime int64, sum string) string {
	h := sha256.Sum256(fmt.Appendf(nil, "%s|%d|%d|%s", path, size, mtime, sum))
	return hex.EncodeToString(h[:16])
}

// Upload sends a file in chunks into dir/name. mode "keep" never replaces a
// different file on the server (it gets a new name); "backup" moves the old
// file to .shelf-versions first. A dropped connection resumes where the
// server says the file stopped.
func (c *Client) Upload(dir, name string, size, mtime int64, sum, mode string, open Source, prog Progress, cancel func() bool) (*UploadResult, error) {
	base := "/api/sync/upload?p=" + q(dir) + "&name=" + q(name) + "&id=" + uploadID(dir+"/"+name, size, mtime, sum)
	var st struct{ Offset int64 }
	if err := c.call("GET", base, nil, &st); err != nil {
		return nil, err
	}
	offset := st.Offset
	if offset > size {
		offset = 0
	}
	fails := 0
	for {
		if cancel != nil && cancel() {
			return nil, errCancelled
		}
		n := min(int64(UploadChunk), size-offset)
		last := offset+n >= size
		u := base + "&offset=" + strconv.FormatInt(offset, 10)
		if last {
			u += fmt.Sprintf("&final=1&size=%d&mtime=%d&sha256=%s&mode=%s", size, mtime, sum, mode)
		}
		res, err := c.sendChunk(u, open, offset, n, size, prog)
		if err == nil {
			if last {
				var r UploadResult
				if err = decode(res, &r); err == nil {
					if !strings.EqualFold(r.Sha256, sum) {
						return nil, errors.New("the server stored different content than was sent")
					}
					return &r, nil
				}
			} else {
				var o struct{ Offset int64 }
				if err = decode(res, &o); err == nil {
					offset, fails = o.Offset, 0
					continue
				}
			}
		}
		var oe *offsetError
		var ae *APIError
		switch {
		case errors.As(err, &oe):
			offset = oe.offset
			continue
		case errors.As(err, &ae) && ae.Status == 401 && c.User != "":
			if lerr := c.Login(); lerr != nil {
				return nil, lerr
			}
			continue
		case errors.As(err, &ae) && ae.Status < 500 && ae.Status != 408 && ae.Status != 429:
			return nil, err
		}
		if c.call("GET", base, nil, &st) == nil && st.Offset > offset {
			// Part of the chunk reached the server before the drop: carry on from there.
			offset, fails = st.Offset, 0
			continue
		}
		if fails++; fails > 8 {
			return nil, err
		}
		sleepBackoff(fails, cancel)
		if c.call("GET", base, nil, &st) == nil {
			offset = st.Offset
		}
	}
}

func (c *Client) sendChunk(u string, open Source, offset, n, total int64, prog Progress) (*http.Response, error) {
	f, err := open()
	if err != nil {
		return nil, err
	}
	defer f.Close()
	if _, err := f.Seek(offset, io.SeekStart); err != nil {
		return nil, err
	}
	body := &progressReader{r: io.LimitReader(f, n), done: offset, total: total, prog: prog}
	return c.do("PUT", u, body, n, map[string]string{"Content-Type": "application/octet-stream"}, 10*time.Minute)
}

type progressReader struct {
	r           io.Reader
	done, total int64
	prog        Progress
}

func (p *progressReader) Read(b []byte) (int, error) {
	n, err := p.r.Read(b)
	p.done += int64(n)
	if p.prog != nil && n > 0 {
		p.prog(p.done, p.total)
	}
	return n, err
}

var errCancelled = errors.New("stopped")

func sleepBackoff(attempt int, cancel func() bool) {
	d := min(30*time.Second, time.Second<<attempt)
	for end := time.Now().Add(d); time.Now().Before(end); {
		if cancel != nil && cancel() {
			return
		}
		time.Sleep(200 * time.Millisecond)
	}
}

// FileURL is the /files URL of a server path.
func (c *Client) FileURL(p string) string {
	var b strings.Builder
	b.WriteString(c.Base + "/files")
	for _, seg := range strings.Split(strings.Trim(p, "/"), "/") {
		b.WriteString("/" + url.PathEscape(seg))
	}
	return b.String()
}

// Download writes bytes offset..size of a server file to w, in range
// requests of DownloadChunk, re-requesting what a dropped connection lost and
// stopping if the file changes on the server meanwhile.
func (c *Client) Download(p string, offset, size int64, w io.Writer, prog Progress, cancel func() bool) error {
	done, fails := offset, 0
	validator := ""
	buf := make([]byte, 256<<10)
	for done < size {
		if cancel != nil && cancel() {
			return errCancelled
		}
		end := min(size, done+DownloadChunk) - 1
		before := done
		req, _ := http.NewRequest("GET", c.FileURL(p), nil)
		req.Header.Set("Range", fmt.Sprintf("bytes=%d-%d", done, end))
		if validator != "" {
			req.Header.Set("If-Range", validator)
		}
		if t := c.Token(); t != "" {
			req.Header.Set("Authorization", "Bearer "+t)
		}
		hc := *c.HTTP
		hc.Timeout = 5 * time.Minute
		res, err := hc.Do(req)
		if err == nil {
			switch {
			case res.StatusCode == 401 && c.User != "":
				res.Body.Close()
				if lerr := c.Login(); lerr != nil {
					return lerr
				}
				continue
			case res.StatusCode == http.StatusPartialContent:
				if !strings.HasPrefix(res.Header.Get("Content-Range"), fmt.Sprintf("bytes %d-", done)) {
					res.Body.Close()
					err = errors.New("the server sent the wrong part of the file")
					break
				}
				if validator == "" {
					validator = res.Header.Get("Last-Modified")
				}
				for {
					n, rerr := res.Body.Read(buf)
					if n > 0 {
						if _, werr := w.Write(buf[:n]); werr != nil {
							res.Body.Close()
							return werr
						}
						done += int64(n)
						if prog != nil {
							prog(done, size)
						}
					}
					if rerr != nil {
						if rerr != io.EOF {
							err = rerr // keep what arrived, ask for the rest
						}
						break
					}
					if cancel != nil && cancel() {
						res.Body.Close()
						return errCancelled
					}
				}
				res.Body.Close()
				if err == nil {
					fails = 0
					continue
				}
			case res.StatusCode == http.StatusOK && validator != "":
				res.Body.Close()
				return errors.New("the file changed on the server during the download")
			default:
				err = decode(res, nil)
				var ae *APIError
				if err == nil {
					err = fmt.Errorf("unexpected answer HTTP %d", res.StatusCode)
				} else if errors.As(err, &ae) && ae.Status < 500 && ae.Status != 408 && ae.Status != 429 {
					return err
				}
			}
		}
		if done > before {
			// The connection dropped but data came through: carry on at once.
			fails = 0
			continue
		}
		if fails++; fails > 10 {
			return err
		}
		sleepBackoff(fails, cancel)
	}
	return nil
}

#!/usr/bin/env python3
"""Fastmail itself on a tablet: the screen the app opens from the hub's Mail page.

  tablet.py <this version> <folder for the pictures>

It goes as far as Fastmail's public sign-in page and never signs in. phone.py says how the hub and
the tablet are set up. The app that's tested must be a debug build: only that lets us ask its page.
"""
import json, re, sys, time, urllib.request

APK, SHOTS = sys.argv[1:3]
sys.argv = [sys.argv[0], APK, APK, APK, SHOTS]
import websocket  # websocket-client
import phone
from phone import APP, adb, hub, key, menu, scroll_to, sh, shot, step, tap

ASK = """JSON.stringify({at: location.href, wide: innerWidth, ua: navigator.userAgent, page: document.body.className,
  text: document.body.innerText.slice(0, 300), made: performance.getEntriesByType('resource').map(r => r.name).filter(n => /\\/module\\/(desktop|mobile)\\//.test(n)).length,
  phone: performance.getEntriesByType('resource').some(r => /\\/module\\/mobile\\//.test(r.name))})"""


def page():
    """What Fastmail's page in the app says of itself"""
    pid = sh(f"pidof {APP}").split()[0]
    adb("forward", "tcp:9223", f"localabstract:webview_devtools_remote_{pid}")
    with urllib.request.urlopen("http://127.0.0.1:9223/json", timeout=20) as r:
        tabs = [t for t in json.load(r) if "fastmail.com" in t["url"]]
    assert len(tabs) == 1, tabs
    ws = websocket.create_connection(tabs[0]["webSocketDebuggerUrl"], timeout=20, suppress_origin=True)
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {"expression": ASK}}))
    while True:
        m = json.loads(ws.recv())
        if m.get("id") == 1:
            ws.close()
            return json.loads(m["result"]["result"]["value"])


def settled(t=60):
    end = time.time() + t
    while True:
        try:
            p = page()
            if p["made"] and re.search("(?i)log in|username|email", p["text"]):
                print({k: v for k, v in p.items() if k != "text"})
                return p
        except (AssertionError, OSError, KeyError) as e:
            p = repr(e)
        if time.time() > end:
            raise RuntimeError(f"Fastmail's sign-in page didn't come: {p}")
        time.sleep(2)


def turn(n):
    sh(f"settings put system accelerometer_rotation 0; settings put system user_rotation {n}")
    time.sleep(4)


def front():
    return sh("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")


def installed():
    """The app opens on a tablet, and signs in to the hub"""
    adb("install", "-g", APK, timeout=180)
    phone.fresh()
    phone.sign_in()


def opens():
    """The Mail page opens Fastmail itself, in the layout of a computer"""
    menu("Mail")
    tap(scroll_to("Fastmail itself"), 8)
    assert "FastmailActivity" in front(), front()
    p = settled()
    assert "Android" not in p["ua"] and "wv" not in p["ua"], p["ua"]
    assert not p["phone"] and "is-tablet" not in p["page"], p
    assert p["at"].startswith("https://app.fastmail.com/"), p["at"]


def both_ways():
    """There's room for the three panes held either way, and it stays the same page"""
    for n, name in ((0, "one-way"), (1, "other-way")):
        turn(n)
        p = settled()
        shot(name)
        assert p["wide"] >= 992, p["wide"]
        assert not p["phone"], p
    turn(0)


def keeps():
    """Going back leaves it open, and opening it again shows it as it was"""
    was = sh(f"pidof {APP}").split()[0]
    key("KEYCODE_BACK", 3)
    assert "FastmailActivity" not in front(), front()
    phone.launch()
    menu("Mail")
    tap(scroll_to("Fastmail itself"), 4)
    assert "FastmailActivity" in front(), front()
    assert sh(f"pidof {APP}").split()[0] == was
    settled(20)


def links():
    """A link to elsewhere opens in the browser, not here"""
    ws = json.load(urllib.request.urlopen("http://127.0.0.1:9223/json", timeout=20))
    ws = websocket.create_connection(next(t["webSocketDebuggerUrl"] for t in ws if "fastmail.com" in t["url"]), timeout=20, suppress_origin=True)
    for i, js in enumerate(("window.open('https://example.com/new')", "location.href='https://example.com/same'")):
        ws.send(json.dumps({"id": 9 + i, "method": "Runtime.evaluate", "params": {"expression": js, "userGesture": True}}))
        time.sleep(4)
        at = front()
        print(js, "->", at.strip()[:160])
        assert APP not in at, at
        sh(f"am start -n {APP}/.FastmailActivity")
        time.sleep(3)
    ws.close()
    assert "fastmail.com" in page()["at"]


phone.ready()
hub("PUT", "/api/services/mail", {"on": True}, phone.web)
hub("PUT", "/api/mail/settings", {"url": "", "public": "", "openAs": "", "newMail": False, "app": "fastmail"}, phone.web)
for f in (installed, opens, both_ways, keeps, links):
    step(f)
phone.finish()

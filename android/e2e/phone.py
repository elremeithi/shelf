#!/usr/bin/env python3
"""Uses the app on a real Android (an emulator) against a real hub, the way a person would.

  phone.py <the last 1.x> <the published 2.x> <this version> <folder for the pictures>

The APKs must be debug builds signed with the same key, or the update is refused. The hub runs
on this computer at port 8080 (HUB_PASSWORD), which the emulator reaches as 10.0.2.2. Every step
is tried even when one before it failed, and each leaves a picture. Only adb and Python are needed.
"""
import json, os, re, subprocess, sys, time, traceback, urllib.request
import xml.etree.ElementTree as ET

OLD, MID, NEW, SHOTS = sys.argv[1:5]
APP, HUB, SEEN, PASS = "app.shelf.sync", "http://127.0.0.1:8080", "http://10.0.2.2:8080", os.environ["HUB_PASSWORD"]
PIN = "1111"
BAD = re.compile(r"Can't open|didn't open|isn't answering|certificate isn't valid|keeps closing|has stopped|isn't responding", re.I)
os.makedirs(SHOTS, exist_ok=True)
results, shots = [], 0


def adb(*a, timeout=60, check=True):
    p = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    if check and p.returncode:
        raise RuntimeError(f"adb {' '.join(a)}: {(p.stderr or p.stdout).decode(errors='replace')[:400]}")
    return p.stdout.decode(errors="replace")


def sh(cmd, **k):
    return adb("shell", cmd, **k)


class Node:
    def __init__(self, e, inside=()):
        self.inside = inside  # what it's in, from the outermost on
        self.text, self.desc, self.cls = e.get("text", ""), e.get("content-desc", ""), e.get("class", "").split(".")[-1]
        self.pkg, self.password = e.get("package", ""), e.get("password") == "true"
        self.checked, self.box = e.get("checked") == "true", list(map(int, re.findall(r"-?\d+", e.get("bounds", "0 0 0 0"))))

    def __repr__(self):
        return f"{self.cls} {self.text or self.desc!r} {self.box}"

    @property
    def seen(self):
        return self.box[2] > self.box[0] and self.box[3] > self.box[1]


def nodes_of(xml):
    def walk(e, inside):
        for c in e:
            yield c, inside
            yield from walk(c, (*inside, c))
    return [n for n in (Node(e, inside) for e, inside in walk(ET.fromstring(xml), ())) if n.seen]


def in_menu(nodes):
    """Only the menu's own lines. The page behind it is on Android's list too, sometimes before the menu and
    sometimes after it, and its title may be the very word that's looked for."""
    shade = next((n for n in nodes if match(n, "Close the menu")), None)
    if not shade:
        return []
    beside = [e for e in shade.inside[-1] if e.get("class", "").endswith("ScrollView")]
    return [n for n in nodes if any(p is e for p in n.inside for e in beside)]


def screen():
    for _ in range(8):
        out = adb("exec-out", "uiautomator dump /dev/tty 2>&1", check=False, timeout=40)
        m = re.search(r"<\?xml.*</hierarchy>", out, re.S)
        if m:
            nodes = nodes_of(m.group(0))
            if any(re.match("Allow RaidPilot to send you notifications", n.text) for n in nodes):  # Android's own question
                tap(next(n for n in nodes if n.text == "Allow"))
                continue
            return nodes
        time.sleep(1)
    raise RuntimeError("the screen couldn't be read: " + out[:200])


def match(n, what, cls=None):
    return (cls is None or n.cls == cls) and any(re.fullmatch(what, s.strip()) for s in (n.text, n.desc) if s)


def wait(what, t=40, cls=None, ours=True):
    """The first thing on the screen whose text or description is `what`; with ours=False not one of the app's own."""
    end = time.time() + t
    empty, tries = None, 0
    while True:
        nodes = screen()
        for n in nodes:
            if match(n, what, cls) and (ours or n.pkg != APP):
                return n
        # Now and then Android has no text of a web page that is there for the eye. Said in the log, with a
        # picture, and then the app is left and opened again; when that didn't help, it's ended first. A page
        # that's really empty still fails.
        page = nodes[next((i for i, n in enumerate(nodes) if n.cls == "WebView" and n.pkg == APP), len(nodes)):]
        if page and not any(n.text or n.desc for n in page if n.cls != "WebView"):  # its title alone, or boxes without a word in them
            if empty is None:
                empty = time.time()
            elif tries < 2 and time.time() - empty > 15:
                print(f"NOTE no text of the page for 15 s, looking for {what!r}: see the picture", flush=True)
                shot("no-text")
                empty, end, tries = None, end + 25, tries + 1
                key("KEYCODE_HOME", 2)
                if tries == 2:
                    sh("am force-stop " + APP)
                launch()
        elif empty:
            empty = None
        if time.time() > end:
            raise RuntimeError(f"{what!r} isn't on the screen, which has: " + "; ".join(dict.fromkeys(n.text or n.desc for n in nodes if n.text or n.desc))[:900])
        time.sleep(1)


def there(what):
    return any(match(n, what) for n in screen())


def tap(n, rest=1.5):
    sh(f"input tap {(n.box[0] + n.box[2]) // 2} {(n.box[1] + n.box[3]) // 2}")
    time.sleep(rest)


def scroll_to(what, tries=8, of=lambda nodes: nodes):
    """`of` picks the part of the screen to look at."""
    def seen():
        return next((n for n in of(screen()) if match(n, what) and n.box[3] - n.box[1] > 8), None)

    w, h = size()
    mid = w // 2
    if of is in_menu:  # on a tablet the menu ends before the middle, and a swipe beside it closes it
        mid = next(((n.box[0] + n.box[2]) // 2 for n in in_menu(screen()) if n.box[2] - n.box[0] > 100), mid)
    low = None
    for _ in range(tries):
        n = seen()
        while n:  # a list that still glides would put the tap somewhere else
            time.sleep(.4)
            was, n = n, seen()
            if n and n.box == was.box:
                if n.box[3] < h - 130 or n.box == low:  # behind Android's own bar at the bottom a tap may not arrive
                    return n
                low = n.box
                break
        sh(f"input swipe {mid} {h * 7 // 10} {mid} {h * 4 // 10} 900")
        time.sleep(1)
    raise RuntimeError(f"{what!r} isn't there, also further down")


def size():
    a = re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]
    turned = re.search(r"mCurrentRotation=ROTATION_(90|270)", sh("dumpsys window | grep mCurrentRotation", check=False))
    w, h = map(int, a)
    return (h, w) if turned else (w, h)


def write(n, text):
    tap(n, 1)
    sh("input keyevent KEYCODE_MOVE_END; input keyevent " + " ".join(["KEYCODE_DEL"] * 60))
    sh(f"input text '{text}'")
    time.sleep(.5)


def key(k, rest=2):
    sh("input keyevent " + k)
    time.sleep(rest)


def shot(name):
    global shots
    shots += 1
    with open(f"{SHOTS}/{shots:02d}-{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=30).stdout)


def fine():
    """Nothing has crashed, and no page says that it couldn't open."""
    if not sh(f"pidof {APP}", check=False).strip():
        raise RuntimeError("the app isn't running")
    bad = [n.text for n in screen() if BAD.search(n.text)]
    if bad:
        raise RuntimeError("it says: " + "; ".join(bad))


def form(first, bar):
    """The top of a form isn't under the title bar, and its password isn't readable."""
    nodes = screen()
    t = next(n for n in nodes if n.text == bar)
    f = next(n for n in nodes if re.match(first, n.text) and n is not t)
    assert f.box[1] >= t.box[3], f"{f} is under the title {t}"


def hub(method, path, body=None, cookie=None):
    r = urllib.request.Request(HUB + path, method=method, data=None if body is None else json.dumps(body).encode(),
                               headers={"X-S71": "1", "Content-Type": "application/json", **({"Cookie": cookie} if cookie else {})})
    with urllib.request.urlopen(r, timeout=20) as a:
        return json.loads(a.read() or b"{}"), a.headers.get("Set-Cookie", "").split(";")[0]


def step(f):
    t, why = time.time(), ""
    try:
        f()
    except Exception as e:
        why = str(e) or repr(e)
        traceback.print_exc()
        try:
            print("on the screen:", "; ".join(map(repr, screen()))[:3000])
        except Exception as x:
            print(x)
    crash = adb("logcat", "-d", "-b", "crash", check=False)
    if APP in crash:
        why = (why + " CRASH: " if why else "CRASH: ") + crash[-3000:]
        adb("logcat", "-b", "crash", "-c", check=False)
    anr = [l for l in adb("logcat", "-d", "-s", "ActivityManager:E", check=False).splitlines() if "ANR in " + APP in l]
    if anr:
        why += " not responding: " + anr[-1]
        adb("logcat", "-c", check=False)
    try:
        shot(f.__name__.replace("_", "-"))
    except Exception as e:
        print("no picture:", e)
    results.append((f.__doc__, why))
    print(f"{'FAIL' if why else 'ok  '} {f.__doc__} ({time.time() - t:.0f} s){': ' + why if why else ''}", flush=True)


def launch():
    sh(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {APP}/.BrowseActivity", timeout=90)
    time.sleep(2)


def menu(entry):
    for _ in range(4):  # the app may be in the background, on a page of its own, or anywhere after a step that failed
        if there("Menu"):
            break
        if not there("Close the menu"):
            launch()
            if there("Menu"):
                break
        key("KEYCODE_BACK", 2)
    tap(wait("Menu", cls="ImageView"), 1.5)
    for i in range(3):
        n = scroll_to(entry, of=in_menu)
        tap(n, 3)
        if not there("Close the menu"):
            return
        print(f"NOTE the menu is still there after a tap on {n}:", "; ".join(repr(x) for x in screen() if x.text)[:900], sh("dumpsys window | grep mCurrentFocus", check=False).strip(), flush=True)
        if not i:
            shot("menu-tap")
    raise RuntimeError(f"a tap on {entry!r} does nothing")


def title():
    """The name in the app's own top bar."""
    top = min((n for n in screen() if match(n, "Menu", "ImageView")), key=lambda n: n.box[1])
    return next(n.text for n in screen() if n.cls == "TextView" and top.box[1] <= n.box[1] < top.box[3] and n.box[0] >= top.box[2] - 40 and n.text)


def expect_title(want, t=25):
    end = time.time() + t
    while True:
        try:
            got = title()
        except (ValueError, StopIteration):
            got = None
        if got == want:
            return
        if time.time() > end:
            raise RuntimeError(f"the title is {got!r}, not {want!r}")
        time.sleep(1)


def saved():
    return json.loads(re.search(r'name="servers">(.*?)</string>', sh(f"cat /data/data/{APP}/shared_prefs/server.xml"), re.S).group(1).replace("&quot;", '"'))


before = None


def old_version_set_up():
    """The version before: connect to the hub's Shelf"""
    global before
    adb("install", "-g", OLD, timeout=180)
    launch()
    wait("Connect")
    f = [n for n in screen() if n.cls == "EditText"]
    write(f[1], SEEN + "/app/shelf")
    write([n for n in screen() if n.cls == "EditText"][2], "admin")
    write([n for n in screen() if n.cls == "EditText"][3], PASS)
    tap(wait("Connect", cls="Button"), 6)
    before = saved()
    assert before[0]["url"] == SEEN + "/app/shelf" and before[0]["user"] == "admin", before


def update():
    """The published 2.x installs over it, keeps the server and opens the hub's sign-in"""
    adb("install", "-r", "-g", MID, timeout=180)
    assert "versionName=2" in sh(f"dumpsys package {APP} | grep versionName")
    now = saved()
    assert [(s["id"], s["url"], s["user"], s["pass"]) for s in now] == [(s["id"], s["url"], s["user"], s["pass"]) for s in before], (now, before)
    launch()
    wait("Use your password|Username", 60)
    fine()


def not_yet():
    """It doesn't offer to approve on this phone, which isn't set up for that yet"""
    assert not there("Approve on this phone")


def sign_in():
    """Sign in on the hub's own page"""
    if there("Use your password"):
        tap(wait("Use your password"), 2)
    f = [n for n in screen() if n.cls == "EditText"]
    write(f[0], "admin")
    write([n for n in screen() if n.cls == "EditText"][1], PASS)
    tap(wait("Sign in", cls="Button"), 5)
    expect_title("Dashboard", 40)
    fine()
    mine = [s for s in hub("GET", "/api/sessions", cookie=web)[0]["sessions"] if "RaidPilot app" in s.get("device", "")]
    assert mine, "it isn't in the hub's list of signed-in devices"


def this_version():
    """This version installs over that one, under its new name and still signed in"""
    adb("install", "-r", "-g", NEW, timeout=180)
    launch()
    expect_title("Dashboard", 40)
    assert saved()[0]["url"] == before[0]["url"], saved()
    fine()


def the_menu():
    """The menu has the hub's apps and the phone's own parts"""
    tap(wait("Menu", cls="ImageView"), 2)
    for want in ("Dashboard", "Clipboard", "Shelf", "Flowchat", "Podcasts"):
        scroll_to(want)


def the_menu_further_down():
    """... and the server's pages further down"""
    for want in ("Sync folders", "Clipboard sync", "Unlock the server", "Widgets and shortcuts", "Settings", "Sign out"):
        scroll_to(want)
    shot("menu-further-down")
    key("KEYCODE_BACK")
    expect_title("Dashboard")


def shelf():
    """Shelf opens in a section of its own, signed in"""
    menu("Shelf")
    expect_title("Shelf")
    time.sleep(6)
    fine()
    assert not there("Username"), "Shelf asks to sign in"


def flowchat():
    """Another app next to it"""
    menu("Flowchat")
    expect_title("Flowchat")
    time.sleep(6)
    fine()


def back():
    """Back goes to the app before, then Dashboard, and twice there leaves"""
    for _ in range(4):
        key("KEYCODE_BACK")
        if title() == "Shelf":
            break
    expect_title("Shelf")
    for _ in range(4):
        key("KEYCODE_BACK")
        if title() == "Dashboard":
            break
    expect_title("Dashboard")
    front = lambda: APP in sh("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")
    time.sleep(3)
    key("KEYCODE_BACK", 4)  # once stays, also when another one comes much later
    assert front(), "one press of back leaves the app"
    key("KEYCODE_BACK", 4)
    assert front(), "two presses with seconds between them leave the app"
    sh("input keyevent KEYCODE_BACK; sleep 0.4; input keyevent KEYCODE_BACK")
    time.sleep(2)
    assert not front(), "back twice doesn't leave the app"
    launch()
    expect_title("Dashboard")


def turned():
    """The phone on its side"""
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    time.sleep(4)
    expect_title("Dashboard")
    fine()


def upright():
    """... and upright again"""
    sh("settings put system user_rotation 0")
    time.sleep(3)
    expect_title("Dashboard")


def settings_page():
    """A page of the hub, further down in the menu"""
    menu("Settings")
    expect_title("Settings")
    fine()


def pc_tools():
    """Tools, a page newer than the app's first list"""
    menu("Tools")
    expect_title("Tools")
    fine()


def download():
    """A download lands in the phone's Downloads"""
    menu("Clipboard")
    expect_title("Clipboard")
    tap(scroll_to("Download for Windows"), 3)
    for _ in range(30):
        out = sh("ls -l /sdcard/Download/", check=False)
        m = re.search(r"\s(\d{6,})\s.*S71Hub.*\.exe\s*$", out, re.M)
        if m:
            time.sleep(1)
            return
        time.sleep(1)
    raise RuntimeError("no S71Hub.exe there: " + out)


def came_back():
    """Android ends the app in the background: it comes back where it was, still signed in"""
    menu("Shelf")
    expect_title("Shelf")
    time.sleep(3)
    key("KEYCODE_HOME", 4)
    sh(f"am kill {APP}")
    time.sleep(2)
    assert not sh(f"pidof {APP}", check=False).strip(), "it wasn't ended"
    launch()
    expect_title("Shelf", 40)
    time.sleep(4)
    fine()


def offline():
    """No network: it says so, and opens the page again afterwards"""
    sh("cmd connectivity airplane-mode enable")
    time.sleep(4)
    try:
        tap(wait("More", cls="ImageView"), 1)
        tap(wait("Reload"), 3)
        wait("Can't open.*", 40)
        shot("offline-says")
    finally:
        sh("cmd connectivity airplane-mode disable")
    time.sleep(12)
    tap(wait("Try again"), 6)
    expect_title("Shelf")
    fine()


def clipboard_sync():
    """Clipboard sync signs in with a sign-in of its own"""
    menu("Clipboard sync")
    form("Copy on your PC", "Clipboard sync")
    assert any(n.password for n in screen()), "the password can be read"
    go = scroll_to("Sign in")
    tap(go, 6)
    assert any("RaidPilot app" in s.get("device", "") and s.get("app") for s in hub("GET", "/api/sessions", cookie=web)[0]["sessions"]), "the phone isn't in the hub's list as an app"
    key("KEYCODE_BACK")


def copied():
    """Something copied on another device can be pasted on the phone"""
    hub("POST", "/api/clip", {"text": "Copied on the PC 4711"}, web)
    time.sleep(6)
    menu("Clipboard")
    expect_title("Clipboard")
    f = [n for n in screen() if n.cls == "EditText"][0]
    tap(f, 1)
    key("KEYCODE_PASTE", 1)
    got = [n.text for n in screen() if n.cls == "EditText"]
    assert "Copied on the PC 4711" in got, got


def add(what):
    """Adds a shortcut or widget with the app's own button, and says yes to Android's question."""
    menu("Widgets and shortcuts")
    tap(scroll_to("Add " + what, 18), 3)
    yes = wait("(?i)add to home screen|add automatically|add", 30, cls="Button", ours=False)
    shot("add-" + what.lower().replace(" ", "-"))
    tap(yes, 3)


def at_home(what):
    """Finds it on the home screen, on any of its pages."""
    pages = []
    for last in (False, True):
        # After something new was added, the first press shows the page it's on. The second goes to the first page.
        key("KEYCODE_HOME", 3)
        key("KEYCODE_HOME", 2)
        w, h = size()
        pages = []
        for i in range(6):
            nodes = screen()
            n = next((n for n in nodes if match(n, what)), None)
            if n:
                return n
            here = [n.text or n.desc for n in nodes if n.text or n.desc]
            if pages and pages[-1] == here:  # there's no further page
                break
            pages.append(here)
            if last:
                shot(f"home-page-{i + 1}")
            sh(f"input swipe {w * 9 // 10} {h // 2} {w // 10} {h // 2} 300")
            time.sleep(1.5)
    print("widgets that Android knows of:", re.sub(r"\s+", " ", sh(f"dumpsys appwidget | grep -E 'provider=.*{APP}|host=|views=' | tail -40", check=False))[:3000])
    raise RuntimeError(f"{what!r} isn't on the home screen, whose pages have: " + " | ".join("; ".join(p) for p in pages)[:1500])


def shortcuts():
    """Shortcuts of an app, a hub page and the phone's own part, each with its icon, open the right thing"""
    for name in ("Flowchat", "Places", "Firewall", "Unlock the server"):
        add(name)
    at_home("Flowchat")
    shot("shortcuts-at-home")
    tap(at_home("Flowchat"), 4)
    expect_title("Flowchat")
    tap(at_home("Places"), 4)  # the phone's own screen, as it's signed in for the clipboard
    wait("There are no places yet.*")
    shot("places-from-home")
    key("KEYCODE_BACK")
    tap(at_home("Firewall"), 4)
    expect_title("Firewall")
    tap(at_home("Unlock the server"), 4)
    wait("If you press.*|Set up this phone")
    key("KEYCODE_BACK")
    fine()


def widgets():
    """The five widgets land on the home screen and show something"""
    for name in ("Hub apps", "Server", "Pi-hole", "Clipboard", "Sync folders"):
        add(name)
    at_home("Podcasts")
    shot("widget-apps")
    at_home("Connect the hub to Unraid first")
    at_home("Connect the hub to Pi-hole first")
    shot("widgets-not-connected")
    at_home("Copied on the PC 4711")
    at_home("No sync folders yet")
    shot("widgets-lists")


def widget_taps():
    """A tap on a widget's app opens it, a tap on a copy puts it on the clipboard, and a new copy shows by itself"""
    tap(at_home("Podcasts"), 5)
    expect_title("Podcasts")
    hub("POST", "/api/clip", {"text": "Second copy 4712"}, web)
    time.sleep(5)
    at_home("Second copy 4712")
    tap(at_home("Copied on the PC 4711"), 2)
    menu("Clipboard")
    expect_title("Clipboard")
    tap([n for n in screen() if n.cls == "EditText"][0], 1)
    key("KEYCODE_PASTE", 1)
    got = [n.text for n in screen() if n.cls == "EditText"]
    assert "Copied on the PC 4711" in got, got


def widget_figures():
    """The Server and Pi-hole widgets with figures, drawn again when the phone is unlocked"""
    # The test's hub has no Unraid and no Pi-hole, so the app is given an answer as if it had.
    key("KEYCODE_HOME", 3)
    g = json.dumps({"at": int(time.time() * 1000), "why": "", "server": {"level": "ok", "text": "All systems normal", "used": 62, "total": 100, "hot": 46, "cpu": 18, "mem": 41, "running": 52, "containers": 54, "alerts": 0},
                    "torrents": {"down": 12300000, "up": 0, "active": 1}, "pihole": {"on": True, "queries": 7497, "blocked": 2586, "percent": 34.49}})
    with open("/tmp/widgets.xml", "w") as o:
        o.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"glance\">" + g.replace('"', "&quot;") + "</string>\n</map>\n")
    adb("push", "/tmp/widgets.xml", "/data/local/tmp/widgets.xml")
    sh(f"cat /data/local/tmp/widgets.xml > /data/data/{APP}/shared_prefs/widgets.xml; kill -9 $(pidof {APP})")  # Android starts clipboard sync again
    for _ in range(30):
        time.sleep(1)
        if sh(f"pidof {APP}", check=False).strip():
            break
    time.sleep(4)
    key("KEYCODE_SLEEP")
    key("KEYCODE_WAKEUP")
    key("KEYCODE_MENU")
    sh(f"input text {PIN}")
    key("KEYCODE_ENTER", 5)
    at_home("34.5% blocked")
    shot("widget-pihole")
    at_home("All systems normal")


def unlock_key():
    """The phone's key for approving and unlocking, after a PIN"""
    menu("Unlock the server")
    form("If you press", "Unlock the server")
    write([n for n in screen() if n.password][0], PASS)
    tap(wait("Set up this phone", cls="Button"), 8)
    wait("The server isn't locked", 40)
    key("KEYCODE_BACK")


def approve():
    """Sign out, then sign in with the phone's own prompt and PIN"""
    menu("Sign out")
    tap(wait("(?i)sign out", cls="Button"), 6)
    tap(wait("Approve on this phone", 40, cls="Button"), 6)
    time.sleep(2)
    shot("approve-prompt")
    sh(f"input text {PIN}")
    key("KEYCODE_ENTER", 8)
    expect_title("Dashboard", 40)
    fine()


def dark_and_large():
    """Large letters and a dark phone"""
    sh("settings put system font_scale 1.3; cmd uimode night yes")
    time.sleep(4)
    tap(wait("Menu", cls="ImageView"), 2)
    fine()
    shot("large-menu")
    key("KEYCODE_BACK")
    sh("settings put system font_scale 1.0")
    time.sleep(3)


def keyboard():
    """The keyboard comes up, the page makes room for it, and the field you type in stays visible"""
    def page():
        return max((n for n in screen() if n.cls == "WebView"), key=lambda n: n.box[3])

    if there("Use your password"):
        tap(wait("Use your password"), 2)
    before = page().box[3]
    sh(f"settings put secure show_ime_with_hard_keyboard 1; ime enable {IME}; ime set {IME}")
    time.sleep(2)
    tap([n for n in screen() if n.cls == "EditText"][-1], 5)
    shot("keyboard")
    after = page().box[3]
    f = [n for n in screen() if n.cls == "EditText" and n.pkg == APP][-1]
    assert after < before - size()[1] * .15, f"the page didn't make room: it ended at {before} and now at {after}"
    assert f.box[3] <= after, f"the field {f} is under the keyboard, which starts at {after}"


def fresh():
    """A new phone: type the hub's address"""
    sh(f"pm clear {APP}")
    launch()
    wait("Connect", cls="Button")
    form("The address you open", "Connect to RaidPilot")
    write([n for n in screen() if n.cls == "EditText"][0], SEEN)
    tap(wait("Connect", cls="Button"), 6)
    wait("Use your password|Username", 60)
    fine()


def older_hub():
    """A hub from before it knew the app: its own menu, bar and Panic button don't show under the app's"""
    docker = lambda *a: subprocess.run(["docker", *a], check=True, capture_output=True, text=True, timeout=240)
    docker("stop", "hub")
    docker("run", "-d", "--name", "older", "-p", "8080:8080", "-e", "HUB_PASSWORD=" + PASS, "-e", "TZ=UTC", os.environ["OLDER_HUB"])
    for _ in range(60):
        try:
            hub("GET", "/healthz")
            break
        except json.JSONDecodeError:
            break  # it answers, in plain words
        except OSError:
            time.sleep(1)
    fresh()
    if there("Use your password"):
        tap(wait("Use your password"), 2)
    f = [n for n in screen() if n.cls == "EditText"]
    write(f[0], "admin")
    write([n for n in screen() if n.cls == "EditText"][1], PASS)
    tap(wait("Sign in", cls="Button"), 8)
    expect_title("Home", 40)  # what that hub calls its first page
    time.sleep(3)
    bar = min(n.box[1] for n in screen() if n.cls == "WebView")
    own = [n for n in screen() if n.cls != "ImageView" and n.box[1] >= bar and (match(n, "Menu", "Button") or match(n, "Panic", "Button"))]
    assert not own, f"the page still shows its own: {own}"
    fine()


IME = web = None


def ready():
    """An unlocked phone, and a sign-in to the hub of its own to look with"""
    global IME, web
    IME = sh("settings get secure default_input_method").strip()
    web = hub("POST", "/api/login", {"user": "admin", "password": PASS})[1]
    try:
        hub("PUT", "/api/guides", {"quiet": True}, web)  # a setup guide opening by itself would be over what's tapped
    except urllib.error.HTTPError:
        pass  # an older hub has none
    adb("root", check=False)
    time.sleep(3)
    adb("wait-for-device")
    sh(f"ime disable {IME}")  # adb types without it, and it would cover the page
    sh(f"svc power stayon true; settings put system screen_off_timeout 1800000; locksettings set-pin {PIN}; settings put secure show_ime_with_hard_keyboard 0")
    sh("input keyevent KEYCODE_WAKEUP; input keyevent KEYCODE_MENU")
    time.sleep(1)
    sh(f"input text {PIN}")
    key("KEYCODE_ENTER")
    key("KEYCODE_HOME")
    adb("logcat", "-c", check=False)
    adb("logcat", "-b", "crash", "-c", check=False)
    print("Android", sh("getprop ro.build.version.release").strip(), "WebView", re.sub(r"\s+", " ", sh("dumpsys webviewupdate | grep 'Current WebView'", check=False)))


def unlock_screen():
    """Past the lock screen, with the PIN."""
    sh("wm dismiss-keyguard", check=False)
    time.sleep(2)
    if "mShowingLockscreen=true" in sh("dumpsys window policy; dumpsys window | grep -i lockscreen", check=False) or "isKeyguardShowing=true" in sh("dumpsys window", check=False):
        sh(f"input text {PIN}; input keyevent 66")
        time.sleep(2)


def finish():
    bad = [r for r in results if r[1]]
    print(f"\n{len(results) - len(bad)} of {len(results)} steps passed")
    for name, why in bad:
        print("  FAILED", name, "-", why[:300])
    if bad:
        print(adb("logcat", "-d", "-t", "400", check=False)[-12000:])
    sys.exit(1 if bad else 0)


def main():
    ready()
    for f in (old_version_set_up, update, not_yet, sign_in, this_version, the_menu, the_menu_further_down, shelf, flowchat, back, turned, upright, settings_page, pc_tools,
              download, came_back, offline, clipboard_sync, copied, shortcuts, widgets, widget_taps, widget_figures, unlock_key, approve, dark_and_large, fresh, keyboard, older_hub):
        step(f)
        if f in (old_version_set_up, update, sign_in, this_version) and results[-1][1]:
            break  # nothing after it can work
    finish()


if __name__ == "__main__":
    main()

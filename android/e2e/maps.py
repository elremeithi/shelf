#!/usr/bin/env python3
"""Names of places from map apps, on a real Android with the real Vela Maps and the real Shizuku;
and the other things the app does with Shizuku.

  maps.py <this version> <Vela Maps> <Shizuku> <folder for the pictures> <drives, places, privacy, tools or navigate>

Vela Maps changes often, and the way its drives are fetched (VelaTrips.java) rests on commands it
has for its own developers. This drives a short way in it and looks whether the hub gets the name
of where it went. phone.py says how the hub and the phone are set up.
"""
import functools, json, re, subprocess, sys, time, urllib.request

APK, VELA, SHIZUKU, SHOTS, PART = sys.argv[1:6]
sys.argv = [sys.argv[0], APK, APK, APK, SHOTS]
import phone
from phone import APP, adb, hub, key, menu, screen, scroll_to, sh, shot, step, tap, there, wait, write

TO = "Dolores Park, San Francisco"
FROM = (37.7650, -122.4350)


def dev(cmd, arg=None):
    said = sh(f"am broadcast -a app.vela.DEV -p app.vela --es cmd {cmd}" + (f" --es arg '{arg}'" if arg else ""))
    print("vela", cmd, arg or "", "->", said.strip().splitlines()[-1][:300], flush=True)
    return said


def turn_on(name, *keys):
    """Sets switches in one of Vela's own files, while it isn't running"""
    d = "/data/data/app.vela"
    file, mine = f"{d}/shared_prefs/{name}.xml", f"{SHOTS}/../{name}.xml"
    old = sh(f"cat {file}", check=False)
    print(name, "had:", re.sub(r"\s+", " ", old)[:600])
    lines = [l for l in old.splitlines() if re.match(r"\s+<", l) and not any(f'"{k}"' in l for k in keys)]
    lines += [f'    <boolean name="{k}" value="true" />' for k in keys]
    with open(mine, "w") as f:
        f.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + "\n".join(lines) + "\n</map>\n")
    adb("push", mine, file)
    sh(f"chown $(stat -c %u:%g {d}) {file}; chmod 660 {file}; restorecon {file}")


def suggestions():
    return hub("GET", "/api/timeline", cookie=phone.web)[0]["suggestions"]


def installed():
    """The app is installed and connected"""
    adb("install", "-g", APK, timeout=180)
    phone.fresh()
    phone.sign_in()


def signed_in():
    """The phone's own sign-in, which sends to the Timeline"""
    menu("Clipboard sync")
    write([n for n in screen() if n.cls == "EditText"][2], phone.PASS)
    tap(scroll_to("Sign in"), 6)
    shot("signed-in")
    assert any(s.get("app") for s in hub("GET", "/api/sessions", cookie=phone.web)[0]["sessions"]), "the phone isn't in the hub's list as an app"


def shared_text():
    """A place shared from a map app gives its name to the Timeline"""
    was = suggestions()
    sh("am start -a android.intent.action.SEND -t text/plain -n " + APP + "/.ClipSendActivity --es android.intent.extra.TEXT "
       "$'The Bean\\n12 Mission St\\nhttps://www.google.com/maps/search/?api=1&query=The%20Bean%2037.7601%2C-122.4201'")
    tap(wait("Timeline: use this name for the place"), 4)
    assert suggestions() == was + 1, suggestions()
    n = hub("GET", "/api/timeline/names?lat=37.7601&lon=-122.4201", cookie=phone.web)[0]["names"]
    assert n[0]["name"] == "The Bean", n
    # Waze puts the name in a sentence, so it's shown first
    sh("am start -a android.intent.action.SEND -t text/plain -n " + APP + "/.ClipSendActivity --es android.intent.extra.TEXT "
       "'Use Waze to drive to Corner Books: https://waze.com/ul/h9q8yy7bj5e'")
    tap(wait("Timeline: use this name for the place"), 3)
    shot("from-waze")
    assert there("Corner Books"), [x.text for x in screen()]
    tap(wait("Save"), 4)
    n = hub("GET", "/api/timeline/names?lat=37.7705&lon=-122.4205", cookie=phone.web)[0]["names"]
    assert any(x["name"] == "Corner Books" for x in n), n


def shizuku_runs():
    """Shizuku runs as the phone's shell"""
    adb("install", "-g", SHIZUKU, timeout=120)
    sh("am start -W -n moe.shizuku.privileged.api/moe.shizuku.manager.MainActivity", timeout=90)
    time.sleep(3)
    lib = re.search(r"package:(.*)/base\.apk", sh("pm path moe.shizuku.privileged.api")).group(1)
    print(sh(f"su shell {lib}/lib/x86_64/libshizuku.so", timeout=60)[-600:])
    time.sleep(4)
    assert "shizuku_server" in sh("ps -A -o USER,NAME | grep shizuku", check=False)
    key("KEYCODE_HOME")


def vela_drives():
    """A short drive in Vela Maps, which it records"""
    adb("install", "-g", VELA, timeout=240)
    print("Vela", sh("dumpsys package app.vela | grep -m1 versionName").strip())
    sh("am start -W -n $(cmd package resolve-activity --brief app.vela | tail -1)", timeout=90)
    time.sleep(12)
    shot("vela-first")
    print("its first screen:", "; ".join(dict.fromkeys(n.text or n.desc for n in screen() if n.text or n.desc))[:900])
    # "Save my trips" on and its first questions answered, as its own screens would leave them
    sh("am force-stop app.vela")
    turn_on("vela_settings", "trip_recording_on")
    turn_on("vela_onboarding", "welcome_done", "location_prompt_done", "voice_prompt_done", "donate_prompt_done", "car_prompt_done")
    adb("emu", "geo", "fix", str(FROM[1]), str(FROM[0]))
    sh("am start -W -n $(cmd package resolve-activity --brief app.vela | tail -1)", timeout=90)
    time.sleep(10)
    sh("setprop debug.vela.tune.devCommands 1")
    dev("state")
    dev("route", TO)
    time.sleep(15)
    shot("vela-route")
    for _ in range(6):
        if "ok: starting" in dev("start"):
            break
        time.sleep(5)
    for i in range(30):
        adb("emu", "geo", "fix", str(FROM[1] + i * .0002), str(FROM[0] - i * .0002))
        time.sleep(1)
    dev("state")
    shot("vela-drive")
    dev("end")
    time.sleep(3)
    said = dev("trip")
    path = re.search(r"/storage/\S+\.csv", said)
    assert path, said
    print(sh(f"head -c 700 {path.group(0)}"))
    sh(f"rm {path.group(0)}; setprop debug.vela.tune.devCommands 0")


def switch(what):
    """Turns a switch on, and looks whether it is"""
    scroll_to(what)
    tap(next(n for n in screen() if n.cls == "Switch" and n.desc == what), 3)


def is_on(what):
    scroll_to(what)
    return next(n for n in screen() if n.cls == "Switch" and n.desc == what).checked


def powers():
    """What Android lets the app do beyond its own screen: location all the time, no battery limits"""
    return sh(f"dumpsys package {APP} | grep 'ACCESS_.*LOCATION: granted'; dumpsys deviceidle whitelist | grep {APP}; cmd appops get {APP} RUN_ANY_IN_BACKGROUND", check=False)


def brought_over():
    """The app fetches the drive through Shizuku and the hub knows its name"""
    was = suggestions()
    before = powers()
    menu("Timeline recording")
    switch("Vela Maps: where my drives went")
    shot("asks-for-shizuku")
    if there("Allow all the time"):
        tap(wait("Allow all the time"), 4)
    assert is_on("Vela Maps: where my drives went")
    assert powers() == before, f"Shizuku for Vela's drives changed what the app may do: {before} -> {powers()}"
    switch("Also the way there")
    tap(scroll_to("Look for drives now"), 9)
    shot("brought-over-first")
    if suggestions() == was and there("Look for drives now"):
        tap(scroll_to("Look for drives now"), 9)
    assert sh("getprop debug.vela.tune.devCommands").strip() == "0", "Vela's switch is still on"
    left = sh("ls /storage/emulated/0/Android/data/app.vela/files/dev", check=False)
    assert ".csv" not in left, left
    assert suggestions() == was + 1, suggestions()
    n = hub("GET", "/api/timeline/names?lat=37.7597&lon=-122.4270", cookie=phone.web)[0]["names"]
    print("the hub's names near there:", n)
    days = hub("GET", "/api/timeline/month?month=" + time.strftime("%Y-%m") + "&tz=UTC", cookie=phone.web)[0]["days"]
    assert sum(days.values()) >= 2, days


def recording():
    """Recording the Timeline: one tap on "Allow everything with Shizuku" and it runs"""
    menu("Timeline recording")
    switch("Record my location")
    for n in screen():
        if re.fullmatch("Don.t allow", n.text):  # Android's own question: Shizuku answers it instead
            tap(n, 3)
            break
    tap(scroll_to("Allow everything with Shizuku"), 6)
    asked = next((n for n in screen() if n.pkg != APP and phone.match(n, "Allow all the time")), None)
    if asked:  # Shizuku's own question, the first time the app uses it
        tap(asked, 8)
    now = powers()
    print(now)
    assert "BACKGROUND_LOCATION: granted=true" in now and "FINE_LOCATION: granted=true" in now and f",{APP}," in now, now
    assert is_on("Record my location")


def followed():
    """A drive with a map app is recorded closely, and the trip says which app it was"""
    start = int(sh("date +%s%3N"))
    adb("emu", "geo", "fix", str(FROM[1]), str(FROM[0]), "20", "8", "0")
    sh("am start -W -n $(cmd package resolve-activity --brief app.vela | tail -1)", timeout=90)
    time.sleep(8)
    sh("setprop debug.vela.tune.devCommands 1")
    dev("route", TO)
    time.sleep(10)
    for _ in range(6):
        if "ok: starting" in dev("start"):
            break
        time.sleep(5)
    for i in range(55):  # 15 metres a second, one position a second
        adb("emu", "geo", "fix", f"{FROM[1] + i * .00017:.6f}", str(FROM[0]), "20", "8", "30")
        time.sleep(1)
        if i == 25:  # what Android really prints, for MapAppsTest
            print("who uses GPS:\n" + sh("dumpsys location | grep -A14 -m1 'gps provider:'", check=False)[:1800])
    dev("end")
    sh("setprop debug.vela.tune.devCommands 0")
    kept = [json.loads(l) for l in sh(f"cat /data/data/{APP}/files/timeline-queue.jsonl", check=False).splitlines()]
    mine = [p for p in kept if p["t"] >= start and p["lon"] > FROM[1] + .0005 and not p.get("fill")]
    print("kept on the way:", json.dumps(mine)[:1500])
    assert len(mine) >= 4, "the drive wasn't recorded closely"
    assert sum(p.get("via") == "Vela Maps" for p in mine) >= 3, "it doesn't say which app it was"
    menu("Timeline recording")
    shot("followed")
    tap(scroll_to("Send now"), 8)
    day = hub("GET", "/api/timeline/day?tz=UTC&date=" + time.strftime("%Y-%m-%d", time.gmtime(mine[-1]["t"] / 1000)), cookie=phone.web)[0]
    print("trips:", json.dumps(day["trips"])[:900])
    assert any(t.get("via") == "Vela Maps" and t["mode"] == "driving" and t["end"] >= mine[-1]["t"] for t in day["trips"]), day["trips"]


def day_now():
    t = int(sh("date +%s"))
    return hub("GET", "/api/timeline/day?tz=UTC&date=" + time.strftime("%Y-%m-%d", time.gmtime(t)), cookie=phone.web)[0]["stays"]


def arrive(lat, lon):
    """Stands at another spot, and the app begins anew there: lying still, it would notice the jump only minutes later"""
    sh("am force-stop " + APP)
    adb("emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", "20", "8", "0")
    phone.launch()
    time.sleep(5)
    key("KEYCODE_HOME")


def stay_at(lat, lon):
    """Stands at a spot until the app asks about it"""
    end = time.time() + 12 * 60
    while time.time() < end:
        adb("emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", "20", "8", "0")
        time.sleep(5)
        m = re.search(r"Are you at (.*)\?", sh("dumpsys notification --noredact | grep 'android.title=.*Are you at'", check=False))
        if m:
            shot("asks")
            sh("cmd statusbar expand-notifications")
            time.sleep(3)
            shot("question")
            print("asks:", m.group(1), "|", sh("dumpsys notification --noredact | grep 'android.text=.*Without an answer'", check=False).strip()[:300])
            return m.group(1)
    print(sh(f"cat /data/data/{APP}/shared_prefs/timeline.xml; tail -5 /data/data/{APP}/files/timeline-queue.jsonl; logcat -d -s ShelfTimeline | tail -20", check=False)[-3000:])
    raise RuntimeError("it didn't ask")


def which_place():
    """After a while at one spot, a notification asks which place it is, and the answers reach the hub"""
    hub("PUT", "/api/timeline/names/countries", {"countries": ["MC"]}, phone.web)
    for _ in range(40):
        if hub("GET", "/api/timeline/names?lat=43.7311&lon=7.4197", cookie=phone.web)[0]["names"]:
            break
        time.sleep(3)
    hub("PUT", "/api/timeline/settings", {"stayMinutes": 3}, phone.web)
    # noon where the phone is, as it doesn't ask at night; and five minutes instead of ten
    ahead = 12 - int(sh("date -u +%H"))
    sh(f"cmd alarm set-timezone Etc/GMT{-ahead:+d}")
    print("the phone's clock:", sh("date"))
    sh("am force-stop " + APP)
    file = f"/data/data/{APP}/shared_prefs/timeline.xml"
    d = f"/data/data/{APP}"
    sh(f"sed -i 's#</map>#<int name=\"askAfter\" value=\"5\" /></map>#' {file}; chown $(stat -c %u:%g {d}) {file}; chmod 660 {file}; restorecon {file}")
    assert "askAfter" in sh("cat " + file)
    adb("emu", "geo", "fix", "7.419700", "43.731100", "20", "8", "0")
    phone.launch()
    menu("Timeline recording")
    scroll_to("Ask me")
    shot("ask-switch")
    assert is_on("Ask me"), "it isn't on by itself"
    key("KEYCODE_HOME")
    first = stay_at(43.7311, 7.4197)
    tap(wait("Yes", ours=False), 6)
    sh("cmd statusbar collapse")
    arrive(43.7384, 7.4246)
    second = stay_at(43.7384, 7.4246)
    tap(wait("Somewhere else", ours=False), 4)
    shot("somewhere-else")
    write([n for n in screen() if n.cls == "EditText"][0] if any(n.cls == "EditText" for n in screen()) else scroll_to("Dad's office"), "My%scorner")
    key("KEYCODE_BACK", 1)
    tap(scroll_to("Save"), 6)
    menu_was = sh(f"cat {file}")
    assert "askAnswers" not in menu_was or "[]" in re.search(r'askAnswers">([^<]*)', menu_was).group(1), menu_was
    menu("Timeline recording")
    tap(scroll_to("Send now"), 8)
    stays = day_now()
    print("stays:", json.dumps(stays)[:2500])
    names = {s["named"]["name"]: s["named"].get("auto", False) for s in stays if s.get("named")}
    assert names.get(first) is False, (first, names)
    assert names.get("My corner") is False, (second, names)
    shot("asked-everywhere")
    scroll_to("Ask everywhere again")


def vacation():
    """Vacation mode asks where you are, once, and then about no place; the hub names it by itself"""
    away = lambda: hub("GET", "/api/timeline", cookie=phone.web)[0]["away"]
    menu("Timeline recording")
    scroll_to("I'm on vacation")
    shot("vacation-off")
    assert not is_on("I'm on vacation") and not away()["on"]
    tap(next(n for n in screen() if n.cls == "Switch" and n.desc == "I'm on vacation"), 3)
    shot("where-are-you")
    here = next(n for n in screen() if n.cls == "Button" and n.text not in ("Switch on",))
    print("the country it begins with:", here.text)
    tap(here, 3)
    shot("countries")
    tap(wait("(?i)cancel"), 2)
    write([n for n in screen() if n.cls == "EditText"][0], "Monte%sCarlo")
    key("KEYCODE_BACK", 1)
    tap(scroll_to("Switch on"), 6)
    now = away()
    print("the hub:", json.dumps(now))
    assert now["on"] and now["place"] == "Monte Carlo", now
    assert is_on("I'm on vacation")
    shot("vacation-on")
    spot, end = (43.7402, 7.4266), time.time() + 9 * 60  # it would ask after five minutes
    arrive(*spot)
    while time.time() < end:
        adb("emu", "geo", "fix", f"{spot[1]:.6f}", f"{spot[0]:.6f}", "20", "8", "0")
        time.sleep(8)
        assert "Are you at" not in sh("dumpsys notification --noredact | grep 'android.title='", check=False), "it asked"
    menu("Timeline recording")
    tap(scroll_to("Send now"), 8)
    last = day_now()[-1]
    print("the stay:", json.dumps(last)[:900])
    assert abs(last["lat"] - spot[0]) < .002 and (last.get("named") or {}).get("auto"), last
    # off on the page: the phone hears of it with its next points
    hub("POST", "/api/timeline/away", {"on": False}, phone.web)
    arrive(43.7450, 7.4300)
    menu("Timeline recording")
    tap(scroll_to("Send now"), 8)
    assert not is_on("I'm on vacation"), "the phone didn't hear that it's off"


def copies():
    """What's copied in another app goes to the other devices at once, with Shizuku"""
    menu("Clipboard sync")
    switch("Send what I copy right away")
    time.sleep(3)
    shot("copies-on")
    assert is_on("Send what I copy right away")
    text = "Copied on the phone 4712"
    sh("am start -W -a android.settings.APP_SEARCH_SETTINGS", timeout=60)
    time.sleep(4)
    box = next((n for n in screen() if n.cls == "EditText"), None)
    if not box:  # it shows the settings first
        tap(wait("Search.*"), 3)
    sh("input text 'Copied%son%sthe%sphone%s4712'")
    time.sleep(2)
    sh("input keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
    sh("input keycombination KEYCODE_CTRL_LEFT KEYCODE_C")
    time.sleep(6)
    shot("copied-elsewhere")
    got = [i.get("text") for i in clips()]
    assert text in got, got


def asks():
    """What the app asks Android's location service for: provider -> seconds between two positions"""
    out, on, at = {}, False, ""
    for l in sh("dumpsys location").splitlines():
        if re.match(r"\s*(Location Providers|Historical.*|.*Event Log):\s*$", l):
            on = "Location Providers" in l
        elif on and re.match(r"\s+\w+ provider\b", l):
            at = l.split()[0]
        elif on and APP in l and "Request[" in l and "PASSIVE" not in l:
            print(" ", at, l.strip()[:200])
            m = re.search(r"Request\[@\+?(?:(\d+)h)?(?:(\d+)m(?!s))?(?:(\d+)s)?", l)
            if m:
                h, mi, s = (int(x or 0) for x in m.groups())
                out[at] = min(out.get(at, 10**9), h * 3600 + mi * 60 + s)
    print("asks:", out)
    return out


def saves_power():
    """Power saving, beside the panic button, slows what can wait and nothing else"""
    phone.launch()
    menu("Dashboard")
    wait("Panic: lock the server down")
    adb("emu", "geo", "fix", "7.420000", "43.740000", "20", "8", "4")
    time.sleep(3)
    before = asks()
    assert before and min(before.values()) <= 300, before
    tap(wait("Power saving: Off"), 2)
    shot("power-saving")
    tap(wait("(?s)Super saving\\..*"), 4)
    wait("Power saving: Super saving")
    shot("super-saving")
    now = asks()
    assert "gps" not in now or now["gps"] >= 600, now
    assert now and min(now.values()) >= 180, now
    time.sleep(8)  # the connection is made again, with fewer signals
    hub("POST", "/api/clip", {"text": "Your verification code is 482913", "source": "copy"}, phone.web)
    for i in range(10):
        if "482 913" in sh("dumpsys notification --noredact"):
            break
        time.sleep(1)
    else:
        raise RuntimeError("the code didn't come")
    print(f"a one-time code took {i} s in super saving")
    menu("Timeline recording")
    wait("(?s).*Super saving is on.*")
    menu("Dashboard")
    tap(wait("Power saving: Super saving"), 2)
    tap(wait("(?s)Off\\..*"), 4)
    wait("Power saving: Off")
    after = asks()
    assert after and min(after.values()) <= 300, after


def closely():
    """How closely it records: High follows a drive by itself, and Low asks for less"""
    arrive(43.6000, 7.1000)
    menu("Timeline recording")
    assert there("Medium, chosen"), "Medium isn't what it is until you choose"
    tap(scroll_to("High"), 4)
    assert there("High, chosen")
    shot("high")
    assert asks().get("gps") == 5
    key("KEYCODE_HOME")
    start = int(sh("date +%s%3N"))
    for i in range(60):  # 15 metres a second, one position a second, and no map app
        adb("emu", "geo", "fix", f"{7.1000 + i * .000186:.6f}", "43.600000", "20", "8", "30")
        time.sleep(1)
    kept = [json.loads(l) for l in sh(f"cat /data/data/{APP}/files/timeline-queue.jsonl", check=False).splitlines()]
    mine = [p for p in kept if p["t"] >= start and p["lon"] > 7.1001 and abs(p["lat"] - 43.6) < .001]
    print("kept on the way:", json.dumps(mine)[:1500])
    took = (int(sh("date +%s%3N")) - start) / 1000
    assert took / 25 <= len(mine) <= took / 5, f"{len(mine)} points in {took:.0f} s"
    menu("Timeline recording")
    tap(scroll_to("Low"), 4)
    low = asks()
    assert low and min(low.values()) >= 180, low
    tap(scroll_to("Medium"), 4)
    usual = asks()
    assert usual.get("gps") == 60, usual


def privacy_check():
    """The app looks at what Google's apps may do here, and RaidPilot explains it"""
    menu("Privacy check")
    tap(wait("Allow Shizuku and check"), 3)
    shot("asks-shizuku")
    if there("Allow all the time"):
        tap(wait("Allow all the time"), 2)
    if there("Check this phone"):
        tap(wait("Check this phone"), 1)
    began = time.time()
    wait("See the report", t=240)
    print(f"the check took {time.time() - began:.0f} s")
    shot("checked")
    r = hub("GET", "/api/phoneprivacy", cookie=phone.web)[0]["report"]
    print(json.dumps({k: v for k, v in r.items() if k not in ("rows", "traffic", "tips", "jobs")}))
    for row in r["rows"]:
        print(f"  {row['name']}: {row['level']} (stock {row['stock']['level']}), last {row['last']}, " + "; ".join(f"{a['app']}: {a['what']}" for a in row["apps"][:3]))
    for j in r["jobs"]:
        print("  job:", j["name"], "->", j["now"], "| stock:", j["stock"])
    print("  tips:", r["tips"])
    print("  traffic:", r["traffic"][:5])
    level = {x["id"]: x["level"] for x in r["rows"]}
    assert level["location"] == 4 and level["numbers"] == 4 and level["control"] == 4, level
    assert r["apps"] > 25 and r["builtIn"] > 25 and r["rights"] > 50, (r["apps"], r["builtIn"], r["rights"])
    assert not r["missing"], r["missing"]
    assert r["sent"] > 0, r["traffic"]
    assert next(j for j in r["jobs"] if j["name"] == "Keyboard")["google"]
    # its switch at the phone shows up the next time
    sh("pm revoke com.google.android.googlequicksearchbox android.permission.RECORD_AUDIO", check=False)
    sh("settings put secure default_input_method com.example.none/.K", check=False)
    tap(wait("Check again"), 1)
    wait("See the report", t=240)
    changes = hub("GET", "/api/phoneprivacy", cookie=phone.web)[0]["report"]["changes"]
    print("changes:", changes)
    assert changes, "taking a right away changed nothing"
    tap(wait("See the report"), 8)
    shot("report")
    assert there("(?s).*What it can get.*") or there("(?s).*kinds of data that Google can get.*"), [x.text for x in screen()][:30]


def allow_shizuku():
    """Shizuku's own question, the first time"""
    if there("Allow all the time"):
        tap(wait("Allow all the time"), 3)


def watched(f):
    """Runs a step; when it fails, prints what the app was doing: its commands, its log and its threads."""
    @functools.wraps(f)
    def g():
        try:
            f()
        except Exception:
            pid = sh(f"pidof {APP}", check=False).split()
            print("LISTENERS", sh("settings get secure enabled_notification_listeners; dumpsys notification | grep -A12 'Live notification listeners'", check=False)[:1500])
            print("ACCESS", sh(f"cmd appops get {APP} RECEIVE_SENSITIVE_NOTIFICATIONS; dumpsys package {APP} | grep RECEIVE_SMS", check=False)[:500])
            print("SHELL", sh("ps -A -o USER,PID,PPID,ETIME,ARGS | grep -E '^shell' | grep -v ' ps '", check=False)[:2000])
            print("LOG", sh("logcat -d -s ShelfClip ClipWatch ShizukuRemoteProcess ShizukuServer ShizukuService | tail -40", check=False)[-5000:])
            if pid:
                t = sh(f"debuggerd -j {pid[0]}", check=False, timeout=60)
                print("THREADS", "\n\n".join(p for p in t.split("\n\n") if "app.shelf" in p or '"main"' in p)[:9000])
            raise
    return g


@watched
def codes():
    """One-time codes: one tap allows it all, and Android's own notification brings one"""
    menu("One-time codes")
    tap(scroll_to("Allow with Shizuku"), 3)
    allow_shizuku()
    wait("Everything it needs is allowed")
    shot("codes-allowed")
    print(sh(f"cmd appops get {APP} RECEIVE_SENSITIVE_NOTIFICATIONS", check=False))
    tap(wait("Check that it works"), 1)
    print(wait("(?s)It works: .*", t=30).text)
    shot("codes-work")


def post(what):
    """A notification, from Android's shell as any app's would be (as root, which adb is here, Android doesn't take it)"""
    out = sh("su 2000 cmd notification post " + what)
    print("post:", " ".join(out.split())[:200])


def clips():
    """What the hub has sent on; it may say null while that's nothing."""
    return hub("GET", "/api/clip", cookie=phone.web)[0]["items"] or []


def code_arrives(what, code, how):
    """Brings a code and looks for it in the app's list, and among what the hub sent on"""
    how()
    for _ in range(15):
        time.sleep(1)
        got = [i.get("code") for i in clips()]
        if code in got:
            break
    else:
        raise RuntimeError(f"{what}: {code} isn't in {got}")
    mine = sh(f"cat /data/data/{APP}/shared_prefs/codes.xml")
    assert code in mine, (what, mine)


@watched
def codes_come():
    """A text message, a chat, a mail in Arabic and a hard one: each code goes to the clipboard and the hub"""
    code_arrives("text message", "719335", lambda: adb("emu", "sms", "send", "5551234", "719335 is your Example verification code. Do not share it."))
    code_arrives("notification", "4417", lambda: post("-t 'Example Bank' b1 'Your OTP is 4417 for AED 1,250.00 at SHOP 88213 on 12/12. Call 600 123 456 if this was not you'"))
    code_arrives("conversation", "88-20-15".replace("-", ""), lambda: post("-S messaging --conversation 'Mail' --message 'Example:Hello there' --message 'Example:Use 882015 to finish signing in' b2 'x'"))
    code_arrives("Arabic", "602913", lambda: post("-t 'بريد' b3 'رمز التحقق الخاص بك هو 602913 وهو صالح لمدة 10 دقائق'"))
    was = len(clips())
    post("-t 'Shop' b4 'Your order 5521873 for AED 250 arrives on 24 December between 1400 and 1800'")
    time.sleep(5)
    assert len(clips()) == was, "an order number was taken for a code"
    # it's on the clipboard: another app can paste it
    sh("am start -W -a android.settings.APP_SEARCH_SETTINGS", timeout=60)
    time.sleep(4)
    if not any(n.cls == "EditText" for n in screen()):
        tap(wait("Search.*"), 3)
    key("KEYCODE_PASTE", 3)
    shot("pasted")
    assert any("602913" in n.text for n in screen()), [n.text for n in screen()][:20]
    key("KEYCODE_HOME")


@watched
def codes_mend():
    """Android stops passing notifications on, and the app puts it back"""
    sh(f"cmd notification disallow_listener {APP}/{APP}.CodeListener")
    sh(f"cmd appops set {APP} RECEIVE_SENSITIVE_NOTIFICATIONS default")
    time.sleep(2)
    menu("One-time codes")
    for _ in range(20):
        time.sleep(1)
        if "CodeListener" in sh("settings get secure enabled_notification_listeners"):
            break
    else:
        raise RuntimeError("the listener wasn't put back")
    time.sleep(3)
    code_arrives("after it was mended", "330918", lambda: post("-t 'Example' b5 'Login code: 330918'"))


def tools_apps():
    """Two apps to try the rest with: Vela Maps, and one in several parts"""
    adb("install", VELA, timeout=240)
    parts = SHIZUKU.rsplit("/", 1)[0] + "/parts"
    adb("install-multiple", f"{parts}/base.apk", f"{parts}/split_config.xxhdpi.apk")


def trouble():
    """The Troubleshooter: an app crashes, and one text file says so, without what's private"""
    app = "com.google.android.deskclock"  # one that doesn't catch its own crashes
    sh(f"log -t ClockTest 'mail sam@example.com from {app}'; monkey -p {app} -c android.intent.category.LAUNCHER 1")
    time.sleep(8)
    print("running:", sh(f"pidof {app}", check=False).strip(), "| crash:", sh(f"am crash {app}", check=False).strip())
    time.sleep(6)
    print("Android kept:", sh("dumpsys dropbox | grep -E 'crash|anr' | tail -n 5", check=False), sh(f"dumpsys activity exit-info {app} | head -n 30", check=False))
    menu("Troubleshooter")
    shot("trouble")
    tap(wait("Which app\\?.*"), 2)
    shot("trouble-apps")
    tap(wait("Close"), 1)  # the X at the top right
    assert not there("No app in particular"), "the X doesn't close it"
    tap(wait("Which app\\?.*"), 2)
    tap(wait("Clock"), 2)
    wait("App: Clock")
    began = time.time()
    tap(scroll_to("Make the file"), 1)
    wait("Your file is ready", t=240)
    print(f"it took {time.time() - began:.0f} s")
    shot("trouble-file")
    text = sh(f"su root cat /data/data/{APP}/cache/trouble/phone-problem.txt", timeout=60)
    print(len(text), "characters\n" + text[:3000])
    print("sections:", [(p.split("\n", 1)[0], len(p)) for p in text.split("\n## ")[1:]])
    assert f"({app})" in text and "sam@example.com" not in text and re.search(r"ClockTest\s*: mail <mail-\d+>", text), "what's private"
    print("the crash in it:", text.split("## Reports of crashes and freezes")[1][:2500])
    assert re.search(rf"_app_crash {app}", text), "the crash"
    assert "ClockTest" in text, "the log"
    assert "versionName=" in text and "granted=" in text, "the app"
    assert 5_000 < len(text) < 450_000, len(text)
    key("KEYCODE_HOME")


def malware():
    """The malware check: a harmless app that looks like a bank trojan is found, before and after it's installed, and removed; off, the database is gone"""
    trap = "/sdcard/Download/flashlight.apk"
    subprocess.run(["adb", "push", "android/app/src/test/resources/trap.apk", trap], check=True, stdout=subprocess.DEVNULL)
    kept = lambda: sh(f"su root ls /data/data/{APP}/no_backup/malware 2>/dev/null", check=False).split()
    menu("Malware check")
    wait("Malware check")
    shot("malware-off")
    assert not kept(), kept()
    switch("Malware check")
    tap(scroll_to("Check this phone"), 1)
    began = time.time()
    wait("No malware found.*", t=600)
    print(f"the first check, with fetching the lists, took {time.time() - began:.0f} s:", kept())
    assert {"reports", "servers", "spies", "spyfiles", "danger", "apps"} <= set(kept()), kept()
    shot("malware-fine")
    # it comes on the phone by hand
    print(sh(f"cp {trap} /data/local/tmp/trap.apk && pm install -t --bypass-low-target-sdk-block /data/local/tmp/trap.apk", check=False, timeout=120))
    began = time.time()
    tap(scroll_to("Check again"), 1)
    wait("1 app isn't safe", t=120)
    print(f"the next one took {time.time() - began:.0f} s")
    shot("malware-bad")
    tap(scroll_to(".*, Not safe"), 2)
    wait("It can use your phone in your place")
    shot("malware-why")
    tap(scroll_to("Remove it"), 1)
    tap(wait("(?i)Remove"), 2)
    wait("No malware found.*", t=60)
    assert "com.example.flashlight" not in sh("pm list packages")
    # the file, before it's installed
    sh("content call --uri content://media --method scan_volume --arg external_primary", check=False)
    time.sleep(5)
    row = re.search(r"_id=(\d+), _display_name=flashlight.apk", sh("content query --uri content://media/external/file --projection _id:_display_name", check=False))
    sh(f"su 2000 am start -n {APP}/.MalwareActivity -a android.intent.action.VIEW -t application/vnd.android.package-archive -d content://media/external/file/{row[1]} --grant-read-uri-permission")
    wait("Don't install it", t=60)
    shot("malware-file")
    # off: everything goes
    menu("Malware check")
    switch("Malware check")
    tap(wait("(?i)Switch off"), 3)
    wait("Fetches its database first.*")
    assert not kept(), kept()
    shot("malware-off-again")
    key("KEYCODE_HOME")


def alarm():
    """An alarm rings on the minute over the locked phone, and after a restart before the phone was unlocked once"""
    menu("Alarms")
    time.sleep(3)
    print("access:", [n for n in screen() if phone.match(n, "Alarms & reminders.*|Notifications.*|Full-screen alarms.*|High priority alerts.*|Alarm access")])
    if there("Alarm access") and there("Close"):
        shot("alarm-access")
        tap(wait("Close"), 1)
    wait("My alarms")
    shot("alarms")
    tap(wait("Add alarm"), 2)
    tap(scroll_to("Save alarm"), 3)  # 07:00, once
    shot("alarm-set")
    print("Android's next alarm clock:", sh("dumpsys alarm | grep -A3 -i 'next alarm clock'", check=False))
    zone = sh("date +%z").strip()
    off = (int(zone[1:3]) * 60 + int(zone[3:5])) * 60 * (-1 if zone[0] == "-" else 1)
    rings = lambda: "AlarmSound" in sh(f"dumpsys activity services {APP}")

    def clock(h, m, s):
        """The next time it's this late, on the phone's own clock."""
        now = int(sh("date +%s"))
        day = (now + off) // 86400
        at = day * 86400 + h * 3600 + m * 60 + s - off
        print("clock:", sh(f"cmd alarm set-time {(at if at > now else at + 86400) * 1000}", check=False).strip(), sh("date").strip())

    def heard(t=60):
        end = time.time() + t
        while not rings():
            assert time.time() < end, sh("dumpsys alarm | grep -A3 -i 'next alarm clock'; date", check=False)
            time.sleep(1)
        print("rings at", sh("date").strip())

    was = time.time()
    sh("settings put global auto_time 0; settings put global auto_time_zone 0")
    try:
        key("KEYCODE_HOME", 1)
        key("KEYCODE_SLEEP", 2)
        clock(6, 59, 40)
        time.sleep(3)
        assert not rings(), "too early"
        heard()
        time.sleep(4)
        assert "mWakefulness=Awake" in sh("dumpsys power"), "the screen stays dark"
        print("sound:", sh("dumpsys audio | grep -i 'USAGE_ALARM' | grep -i started | head -n 3", check=False))
        assert "state:started" in sh("dumpsys audio | grep USAGE_ALARM", check=False), "no sound"
        shot("alarm-rings")
        tap(wait("Dismiss"), 3)
        assert not rings(), "it goes on"
        sh(f"locksettings verify --old {phone.PIN}", check=False)
        key("KEYCODE_WAKEUP", 1)
        phone.unlock_screen()

        menu("Alarms")
        tap(wait("Toggle Alarm"), 2)
        phone.adb("reboot")
        phone.adb("wait-for-device", timeout=180)
        end = time.time() + 240
        while sh("getprop sys.boot_completed", check=False).strip() != "1":
            assert time.time() < end, "it doesn't start"
            time.sleep(2)
        time.sleep(10)
        state = sh("dumpsys user | grep -m1 State:", check=False)
        print("after the restart:", state.strip())
        clock(6, 59, 40)
        heard()
        assert "LOCKED" in sh("dumpsys user | grep -m1 State:", check=False), "it was unlocked"
        time.sleep(4)
        shot("alarm-locked")
        if there("System UI isn't responding"):  # the emulator, busy starting
            tap(wait("Wait"), 5)
        tap(wait("(?i)stop alarm"), 3)  # Android writes its buttons in capitals
        assert not rings(), "it goes on"
    finally:
        sh(f"cmd alarm set-time {int(time.time()) * 1000}; settings put global auto_time 1", check=False)
        print("the clock was changed for", round(time.time() - was), "s")


def awake():
    """An app that the phone puts to sleep is kept awake, also after the phone changes it"""
    sh("cmd appops set app.vela RUN_ANY_IN_BACKGROUND ignore; am set-standby-bucket app.vela rare")
    state = lambda: (sh("dumpsys deviceidle whitelist"), sh("cmd appops get app.vela RUN_ANY_IN_BACKGROUND"), sh("am get-standby-bucket app.vela").strip())
    menu("Keep apps awake")
    write(next(n for n in screen() if n.cls == "EditText"), "vela")
    key("KEYCODE_ESCAPE", 1)
    tap(wait("Vela.*, not kept awake"), 6)
    wait("Vela.*, kept awake")
    shot("awake")
    white, ops, bucket = state()
    print(ops.strip(), "| bucket", bucket)
    assert "app.vela" in white and "ignore" not in ops and int(bucket) <= 20, (ops, bucket)
    sh("dumpsys deviceidle whitelist -app.vela; cmd appops set app.vela RUN_ANY_IN_BACKGROUND ignore")
    key("KEYCODE_HOME")
    menu("Keep apps awake")
    time.sleep(6)
    white, ops, bucket = state()
    assert "app.vela" in white and "ignore" not in ops, ops
    wait("(?s).*Put back.*Vela.*")
    shot("awake-again")


def savings():
    """Super saving in the app and Android's own battery saver: what's kept awake goes on (checked by the next two)"""
    menu("Dashboard")
    tap(wait("Power saving: Off"), 2)
    tap(wait("(?s)Super saving\\..*"), 4)
    wait("Power saving: Super saving")
    sh("cmd battery unplug; cmd battery set level 40; settings put global low_power 1")
    time.sleep(2)
    assert "mIsBatterySaverEnabled=true" in sh("dumpsys power | grep -i mIsBatterySaverEnabled", check=False) or sh("settings get global low_power").strip() == "1"


@watched
def hotspot():
    """The hotspot's Wi-Fi goes off, and the app brings the phone back to it; another name, and how often"""
    print(sh("cmd wifi status").splitlines()[:4], sh("cmd wifi list-networks"), sh("cmd wifi list-scan-results"))
    on = lambda: next((l for l in sh("cmd wifi status").splitlines() if l.startswith("Wifi is connected to")), "")
    assert "AndroidWifi" in on(), "the emulator has no Wi-Fi"
    number = next(l.split()[0] for l in sh("cmd wifi list-networks").splitlines() if "AndroidWifi" in l)
    path = sh(f"pm path {APP}").strip().split(":", 1)[1]
    said = sh(f"su 2000 sh -c 'CLASSPATH={path} app_process /system/bin app.shelf.sync.WifiJoin {number}'", timeout=60).strip()
    print("the helper that joins a known network:", said)
    assert said == "joining", said
    menu("Keep apps awake")
    wait("Keep the iPhone's hotspot connected")
    shot("hotspot-card")
    tap(wait("Names, how often and how long", cls="Button"), 3)
    write(next(n for n in screen() if n.cls == "EditText"), "AndroidWifi")
    key("KEYCODE_ESCAPE", 1)
    tap(wait("Add", cls="Button"), 2)
    wait("AndroidWifi, used")
    tap(wait("Keep it connected", cls="Switch"), 2)
    wait("(?s)Connected to AndroidWifi since .*", t=40)
    shot("hotspot-connected")
    sh("cmd wifi set-wifi-enabled disabled")
    time.sleep(2)
    assert not on()
    for _ in range(45):
        time.sleep(2)
        if "AndroidWifi" in on():
            break
    else:
        raise RuntimeError("not joined again: " + sh("logcat -d -s ShelfHotspot")[-1500:])
    wait("(?s)Connected to AndroidWifi since .*", t=40)
    white, beats = sh("dumpsys deviceidle whitelist"), sh("dumpsys alarm | grep -A3 'hotspot' | head -12", check=False)
    assert APP in white, white
    print(beats)
    # another hotspot instead, which isn't around
    write(next(n for n in screen() if n.cls == "EditText"), "Example Phone")
    key("KEYCODE_ESCAPE", 1)
    tap(wait("Add", cls="Button"), 2)
    tap(wait("AndroidWifi, used"), 2)
    wait("AndroidWifi, not used")
    wait("(?s)On another Wi-Fi .AndroidWifi.*Next try at.*", t=60)
    shot("hotspot-two")
    tap(scroll_to("How often to try: Every 5 minutes"), 2)
    shot("hotspot-often")
    tap(wait("Another time.*"), 2)
    write(next(n for n in screen() if n.cls == "EditText"), "3")
    tap(wait("Hours"), 1)
    tap(wait("Save|SAVE", cls="Button"), 2)
    scroll_to("How often to try: Every 3 hours")
    scroll_to("On the iPhone")
    shot("hotspot-iphone")
    assert 'name="every" value="180"' in sh(f"cat /data/data/{APP}/shared_prefs/hotspot.xml")
    key("KEYCODE_BACK", 2)
    tap(wait("Keep the iPhone's hotspot connected", cls="Switch"), 3)
    assert "HotspotService" not in sh(f"dumpsys activity services {APP}"), "still running"


WG = "com.zaneschepke.wireguardautotunnel"


@watched
def wireguard():
    """The real WG Tunnel: its tunnel is started, comes back when it goes, and goes off and on when it's stuck"""
    adb("install", "-g", SHIZUKU.rsplit("/", 1)[0] + "/wgtunnel.apk", timeout=240)
    print(sh(f"dumpsys package {WG} | grep -m2 version"))
    sh(f"appops set {WG} ACTIVATE_VPN allow")
    sh(f"monkey -p {WG} -c android.intent.category.LAUNCHER 1")
    time.sleep(15)
    shot("wg-itself")
    sh(f"am force-stop {WG}")
    db = f"/data/data/{WG}/databases/wg-tunnel-db"
    conf = ("[Interface]\nPrivateKey = yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=\nAddress = 10.99.0.2/32\n\n"
            "[Peer]\nPublicKey = xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg=\nAllowedIPs = 10.99.0.0/24\nEndpoint = 10.0.2.2:51820\n")  # WireGuard's own example keys
    file = f"{SHOTS}/../wg.sql"
    with open(file, "w") as f:
        f.write(f"INSERT INTO tunnel_config(name, quick_config) VALUES('test', '{conf}');\nDELETE FROM integration_settings;\n"
                "INSERT INTO integration_settings(is_remote_control_enabled, remote_key) VALUES(1, 'example-key');\nSELECT id, name FROM tunnel_config;\n")
    adb("push", file, "/data/local/tmp/wg.sql")
    print(sh(f"sqlite3 {db} < /data/local/tmp/wg.sql"))
    sh(f"chown $(stat -c %u:%g /data/data/{WG}) {db}*; restorecon {db}*")
    up = lambda: "10.99.0.2" in sh("ip addr", check=False)

    def until(want, what):
        for _ in range(60):
            if up() == want:
                return
            time.sleep(1)
        raise RuntimeError(what + "\n" + sh(f"logcat -d | grep -i 'ShelfWireguard\\|wireguardautotunnel' | tail -40", check=False))

    menu("Keep apps awake")
    tap(scroll_to("WireGuard: tunnel, key and times"), 3)
    fields = [n for n in screen() if n.cls == "EditText"]
    write(fields[0], "example-key")
    key("KEYCODE_ESCAPE", 1)
    tap(scroll_to("Keep it on"), 2)
    until(True, "the tunnel didn't start")
    shot("wg-on")
    sh("input keyevent KEYCODE_SLEEP; dumpsys deviceidle force-idle deep")
    print("asleep:", sh("dumpsys deviceidle get deep").strip(), "| battery saver:", sh("settings get global low_power").strip())
    sh(f"am broadcast -a {WG}.STOP_TUNNEL -n {WG}/.core.broadcast.RemoteControlReceiver --es key example-key")
    until(False, "WG Tunnel didn't stop it")
    until(True, "the tunnel didn't come back")
    print("came back by itself, while the phone slept")
    sh("dumpsys deviceidle unforce")
    for _ in range(4):  # awake first, then the PIN
        key("KEYCODE_WAKEUP", 3)
        if there("Keep it on"):
            break
        key("KEYCODE_MENU", 2)
        sh(f"input text {phone.PIN}")
        key("KEYCODE_ENTER", 5)
        if there("Keep it on"):
            break
    else:
        raise RuntimeError("the phone stayed locked")
    shot("wg-awake")
    time.sleep(8)
    # nobody answers at the other end
    sh("logcat -c")
    write(scroll_to("Such as 10.0.0.1 or 10.0.0.1:8080"), "10.99.0.1")
    key("KEYCODE_ESCAPE", 1)
    key("KEYCODE_HOME", 2)  # leaving the page looks again
    for _ in range(50):
        time.sleep(2)
        said = sh("logcat -d -s ShelfWireguard")
        if "look: SILENT" in said:
            break
    print(said)
    assert "STOP_TUNNEL" in said and "START_TUNNEL" in said and "look: SILENT" in said, "not switched off and on"
    until(True, "it stayed off")
    menu("Keep apps awake")
    wait("(?s).*10.99.0.1 doesn't answer.*")
    shot("wg-card")
    tap(scroll_to("WireGuard: tunnel, key and times"), 3)
    tap(scroll_to("Keep it on"), 3)
    assert "WireguardService" not in sh(f"dumpsys activity services {APP}"), "still running"
    sh(f"am force-stop {WG}")  # taking it out while its VPN still winds down crashes the emulator's Android
    sh("settings put global low_power 0; cmd battery reset")


def apps_out():
    """This phone's apps go to RaidPilot"""
    menu("Phone apps")
    wait("Back up \\d+ apps? .*", t=60)
    shot("apps")
    tap(wait("Back up \\d+ apps? .*"), 3)
    end = time.time() + 240
    while time.time() < end:
        a = hub("GET", "/api/phoneapps", cookie=phone.web)[0]
        if {"app.vela", "com.example.parts"} <= {x["pkg"] for x in a["apps"]} and there("All ticked apps are backed up"):
            break
        time.sleep(3)
    else:
        raise RuntimeError(f"they aren't there: {a}")
    shot("apps-backed-up")
    parts = next(x for x in a["apps"] if x["pkg"] == "com.example.parts")
    assert [p["name"] for p in parts["parts"]] == ["base.apk", "split_config.xxhdpi.apk"] and parts["label"] == "App in parts" and parts["version"] == "1.7", parts
    assert a["phones"][0]["apps"] and len(a["phones"]) == 1, a["phones"]
    print(a["phones"][0]["name"], len(a["apps"]), "apps,", a["size"], "bytes")


def apps_in():
    """... and are installed from there on a phone without them, in one go"""
    was = sh("dumpsys package com.example.parts | grep -m1 -E 'splits='").strip()
    for p in ("app.vela", "com.example.parts"):
        sh("pm uninstall " + p)
    menu("Phone apps")
    tap(wait("Install", cls="Button"), 3)
    shot("apps-to-install")
    tap(wait("Install 2 apps .*", t=60), 3)
    end = time.time() + 240
    while time.time() < end and not all("package:" in sh("pm path " + p, check=False) for p in ("app.vela", "com.example.parts")):
        time.sleep(3)
    wait("2 apps installed", t=60)
    shot("apps-installed")
    now = sh("dumpsys package com.example.parts | grep -m1 -E 'splits='").strip()
    print(was, "->", now)
    assert now == was and "xxhdpi" in now, (was, now)
    assert not sh(f"ls /data/data/{APP}/cache/apps", check=False).strip(), "files were left behind"


HOME = {"name": "The Bean", "lat": 37.7601, "lon": -122.4201, "address": "12 Mission St", "about": "Park behind it. Ring twice: 0501234567", "group": "Coffee", "icon": "☕", "star": True}


def top():
    return sh("dumpsys activity activities | grep -m1 -E 'topResumedActivity|ResumedActivity'", check=False)


def leads(what, t=40):
    """A map app came to the front, with the way there"""
    end = time.time() + t
    while time.time() < end:
        if what in top():
            return
        time.sleep(1)
    raise RuntimeError(f"{what} isn't in front: {top()}")


def offline(on):
    for x in ("wifi", "data"):
        sh(f"svc {x} {'disable' if on else 'enable'}")
    time.sleep(4 if on else 12)


@watched
def list_comes():
    """The list of places comes to the phone, and a tap starts the way there in Vela Maps"""
    adb("install", "-g", VELA, timeout=240)
    turn_on("vela_onboarding", "welcome_done", "location_prompt_done", "voice_prompt_done", "donate_prompt_done", "car_prompt_done")
    adb("emu", "geo", "fix", str(FROM[1]), str(FROM[0]))
    p = hub("POST", "/api/places", HOME, phone.web)[0]
    p = p.get("place", p)
    r = urllib.request.Request(phone.HUB + f"/api/places/{p['id']}/files?name=parking.txt", method="POST", data=b"Level 2, near the lift", headers={"X-S71": "1", "Cookie": phone.web, "Content-Type": "application/octet-stream"})
    urllib.request.urlopen(r, timeout=20).read()
    menu("Places")
    wait("The Bean.*", t=40)
    shot("places")
    apps = [n.desc for n in screen() if n.desc.startswith(("Navigate with", "Show in"))]
    print(apps)
    assert any("Vela" in a for a in apps), apps
    tap(wait("Navigate with Vela.* to The Bean"), 3)
    leads("app.vela")
    time.sleep(8)
    shot("places-in-vela")
    print("Vela:", "; ".join(dict.fromkeys(n.text or n.desc for n in screen() if n.text or n.desc))[:600])


@watched
def list_without_connection():
    """Without a connection the list, the description and the file are still there"""
    launch = f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {APP}/.BrowseActivity"
    sh(launch, timeout=90)
    menu("Places")
    time.sleep(4)
    offline(True)
    try:
        key("KEYCODE_BACK", 2)
        menu("Places")
        tap(wait("The Bean.*"), 2)
        wait("(?s)Park behind it.*")
        shot("place-offline")
        tap(scroll_to("Open parking.txt"), 4)
        assert not there("It can't be opened.*"), "the file isn't on the phone"
        shot("place-file")
        print("opened with:", top().strip())
    finally:
        offline(False)
        key("KEYCODE_HOME")


@watched
def list_from_the_page():
    """The hub's own page in the app starts it too; and it asks which app only once"""
    menu("Places")
    tap(wait("Add or change"), 8)
    shot("places-page")
    tap(wait("Navigate", t=40), 4)
    if "PlacesActivity" in top():
        shot("which-app")
        tap(wait("Navigate with Vela.*"), 3)
    leads("app.vela")


@watched
def list_from_a_map_app():
    """A place shared from a map app lands in the list on every phone"""
    sh("am start -a android.intent.action.SEND -t text/plain -n " + APP + "/.ClipSendActivity --es android.intent.extra.TEXT "
       "$'Corner Books\nhttps://www.google.com/maps/place/Corner+Books/@37.7705,-122.4205,17z/data=!3d37.7705!4d-122.4205'")
    tap(wait("Places: add it to the list"), 4)
    shot("places-share")
    tap(wait("Add", cls="Button"), 4)
    l = hub("GET", "/api/places", cookie=phone.web)[0]["places"]
    b = next(x for x in l if x["name"] == "Corner Books")
    assert abs(b["lat"] - 37.7705) < 1e-4 and abs(b["lon"] + 122.4205) < 1e-4, b
    menu("Places")
    wait("Corner Books.*", t=30)
    shot("places-two")


@watched
def notes():
    """Notes is in the menu: ready with one tap, and what is typed on the phone is a file on the server"""
    menu("Notes")
    tap(wait("Start", cls="Button"), 6)
    wait("Bring notes in, take them out")  # shown when there are no notes yet
    shot("notes-bring-in")
    tap(wait("Close|✕", cls="Button"), 2)
    tap(wait("New note", cls="Button"), 4)
    sh("input text 'Shopping'")
    key("KEYCODE_ENTER", 1)
    sh("input text 'Milk%sand%sbread'")
    time.sleep(6)
    shot("notes-typed")
    was = lambda: hub("GET", "/app/flowchat/api/notefiles/note?p=Shopping.md", cookie=phone.web)[0]
    print(json.dumps(was())[:400])
    assert "Milk and bread" in json.dumps(was())
    key("KEYCODE_BACK", 1)  # the keyboard
    if there("Back to the list"):
        key("KEYCODE_BACK", 2)
    wait("Search all notes|Shopping.*")
    phone.expect_title("Notes")
    shot("notes-list")


def shared_notes():
    """A text shared from another app becomes a note, and the next one goes into the note named Shared"""
    def share(text, choice, *more):
        sh(f"am start -a android.intent.action.SEND -t text/plain -n {APP}/.ClipSendActivity --es android.intent.extra.TEXT '{text}' " + " ".join(more))
        tap(wait(choice), 5)
    share("https://example.com/soup", "Notes: a new note", "--es android.intent.extra.SUBJECT 'Lentil soup'")
    share("remember the milk", "Notes: add to the note Shared")
    share("and the bread", "Notes: add to the note Shared")
    note = lambda p: hub("GET", "/app/flowchat/api/notefiles/note?p=" + p, cookie=phone.web)[0]["body"]
    print(repr(note("Shared.md")))
    assert note("Lentil%20soup.md") == "https://example.com/soup\n", note("Lentil%20soup.md")
    assert re.search(r"remember the milk\n\n---\n\n\*\*[^*]+\*\*\n\nand the bread\n$", note("Shared.md")), note("Shared.md")


def papers():
    return hub("GET", "/api/documents", cookie=phone.web)[0]["documents"]


def shared_paper():
    """A picture shared from the gallery goes to Documents (several at once: AlertsTest, am can't send a list)"""
    hub("PUT", "/api/documents/settings", {"folder": "Documents"}, phone.web)
    subprocess.run(["convert", "-size", "400x300", "xc:white", f"{SHOTS}/../bill.png"], check=True)
    adb("push", f"{SHOTS}/../bill.png", "/sdcard/Pictures/bill.png")
    sh("content call --uri content://media --method scan_volume --arg external_primary", check=False)
    time.sleep(3)
    rows = sh("content query --uri content://media/external/images/media --projection _id:_display_name", check=False)
    at = {m[2]: "content://media/external/images/media/" + m[1] for m in re.finditer(r"_id=(\d+), _display_name=(\S+)", rows)}
    print(at)
    # Android passes the right to read a file on for the shell, not for root
    go = lambda what: sh(f"su 2000 am start --grant-read-uri-permission -t image/png -n {APP}/.ClipSendActivity {what}")
    go(f"-a android.intent.action.SEND -d {at['bill.png']} --eu android.intent.extra.STREAM {at['bill.png']}")
    wait("Documents: keep it with your papers")
    shot("share-a-paper")
    tap(wait("Documents: keep it with your papers"), 6)
    assert [d["path"].rsplit("/", 1)[-1] for d in papers()] == ["bill.png"], papers()


def scans():
    """The shortcut opens the scanner, which takes the photo with the phone's camera"""
    sh(f"am start -n {APP}/.DoActivity --es go do:scan")  # as the shortcut on the home screen does
    tap(wait("Take a photo"), 6)
    shot("camera")
    for _ in range(4):  # the camera's own first questions
        n = next((n for n in screen() if n.pkg != APP and phone.match(n, "While using the app|NEXT|Next|Allow|OK|Got it")), None)
        if not n:
            break
        tap(n, 4)
    assert not there("Take a photo"), "no camera opened"
    tap(wait("Shutter|Take photo|Shutter button", ours=False), 6)
    tap(wait("Done|OK|Confirm", ours=False), 8)
    # The camera's made-up room has no paper: the scanner takes what looks most like one. Without its engine it
    # asks for the corners, and it says it's getting ready while the engine is fetched the first time.
    wait("Finish|Use this|" + re.escape("Is this the paper?"), t=120)
    shot("scanned")
    key("KEYCODE_BACK", 2)


def wakes():
    """Waking a computer: what to do when none has the button, and the choice when two have"""
    menu("Wake a PC")
    wait("Open Home network")
    shot("wake-none")
    tap(wait("Close"), 2)
    for i, n in enumerate(("Office PC", "Media PC")):
        hub("PUT", f"/api/homenet/devices/1c:69:7a:aa:bb:c{i}", {"add": True, "name": n}, phone.web)
    menu("Wake a PC")
    wait("Office PC")
    shot("wake")
    assert there("Media PC")
    tap(wait("Office PC"), 4)
    print("said:", sh("logcat -d -s Toast:* | tail -3", check=False))


def alerts():
    """A backup that fails says so on the phone within a moment, once; a tap opens the page"""
    menu("Alerts")
    wait("Show RaidPilot's alerts")
    wait("Nothing yet.*|Title.*")
    key("KEYCODE_BACK", 2)
    key("KEYCODE_HOME", 1)
    # the hub of this test keeps its backups in a place that can't be (maps-test.yml)
    hub("PUT", "/api/backups/settings", {"nightly": True, "every": "daily", "at": time.strftime("%H:%M", time.gmtime()), "keep": 7}, phone.web)
    end = time.time() + 100
    while not (said := hub("GET", "/api/notices", cookie=phone.web)[0]["notices"]):
        assert time.time() < end, "no notice"
        time.sleep(1)
    t = time.time()
    while said[0]["title"] not in sh("dumpsys notification --noredact"):
        assert time.time() < t + 20, f"{said[0]} isn't on the phone"
        time.sleep(.5)
    print(f"{said[0]} after {time.time() - t:.1f} s")
    sh("cmd statusbar expand-notifications")
    time.sleep(2)
    shot("alert")
    tap(wait(re.escape(said[0]["title"]), ours=False), 8)
    phone.expect_title("Backup & restore")
    menu("Alerts")
    wait(re.escape(said[0]["title"]))
    shot("alerts")


phone.ready()
hub("PUT", "/api/services/timeline", {"on": True}, phone.web)
PARTS = {  # two phones side by side: each takes a while
    "drives": (installed, signed_in, shared_text, shizuku_runs, vela_drives, brought_over, recording, followed),
    "privacy": (installed, signed_in, shizuku_runs, privacy_check, alarm),
    "tools": (installed, signed_in, shizuku_runs, codes, codes_come, codes_mend, tools_apps, trouble, malware, awake, savings, hotspot, wireguard, apps_out, apps_in),
    "navigate": (installed, signed_in, list_comes, list_without_connection, list_from_the_page, list_from_a_map_app, notes, shared_notes, shared_paper, scans, wakes, alerts),
    "places": (installed, signed_in, shizuku_runs, recording, copies, saves_power, closely, which_place, vacation),
}
for f in PARTS[PART]:
    step(f)
phone.finish()

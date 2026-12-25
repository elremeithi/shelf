#!/usr/bin/env python3
"""Pairs a phone folder with a folder on a real Shelf and passes on deletions, in an emulator.

  sync.py <this version> <folder that Shelf serves> <folder for the pictures>

The Shelf is the one in RaidPilot's repository, on this computer at port 8097 (user u, password p). The
phone's folder is picked in Android's own picker, so this goes through its storage as the app does on a
real phone. phone.py says how the emulator is set up.
"""
import os, pathlib, shutil, sys, time

APK, DATA, SHOTS = sys.argv[1], pathlib.Path(sys.argv[2]), sys.argv[3]
os.environ.setdefault("HUB_PASSWORD", "-")
sys.argv = [sys.argv[0], APK, APK, APK, SHOTS]
import phone
from phone import APP, adb, key, scroll_to, sh, shot, step, tap, there, wait, write, screen

HERE, SERVER = "/sdcard/Documents/Notes", DATA / "Notes"
THEN = 1_767_225_600  # 1 January 2026


def put(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    os.utime(path, (THEN, THEN))


def note(name, text):
    sh(f"mkdir -p '{HERE}/{os.path.dirname(name)}' && printf %s '{text}' > '{HERE}/{name}' && touch -d @{THEN} '{HERE}/{name}'")


def here():
    """The files in the phone's folder"""
    return sorted(l[2:] for l in sh(f"cd {HERE} && find . -type f").splitlines())


def server():
    return sorted(str(p.relative_to(SERVER)) for p in SERVER.rglob("*") if p.is_file())


def bin_():
    return sorted(p.name for p in DATA.glob(".s71-trash/*/*"))


def sync(says):
    """Sync now, until it's done and says this"""
    was = next((n.text for n in screen() if n.text.startswith("Last sync")), "")
    tap(scroll_to("Sync now"), 1)
    end = time.time() + 60
    while True:
        now = next((n.text for n in screen() if n.text.startswith("Last sync")), "")
        if now.split(": ", 1)[-1] == says and there("Sync now"):
            return
        if time.time() > end:
            raise RuntimeError(f"it says {now!r} (before: {was!r}), not {says!r}")
        time.sleep(1)


def connect():
    """The app connects to a Shelf"""
    adb("root", check=False)
    time.sleep(3)
    adb("wait-for-device")
    adb("install", "-g", APK, timeout=180)
    sh(f"am start -W -n {APP}/.LoginActivity --ez add true", timeout=90)
    wait("Connect", cls="Button")
    f = lambda i: [n for n in screen() if n.cls == "EditText"][i]
    write(f(1), "http://10.0.2.2:8097")
    write(f(2), "u")
    write(f(3), "p")
    tap(wait("Connect", cls="Button"), 6)
    assert phone.saved()[0]["url"] == "http://10.0.2.2:8097", phone.saved()


def pair():
    """A folder is picked in Android's own picker, and deletions are switched on"""
    for i in range(8):
        note(f"n{i}.md", f"note {i}")
    note("Trip/hotel.md", "the hotel")
    note(".hidden.md", "not for the server")
    put(SERVER / "Trip/plan.md", "![](.attachments.12/map.png)")
    put(SERVER / "Trip/.attachments.12/map.png", "a map")
    put(SERVER / "Trip/.other/x.txt", "hidden")
    put(SERVER / "10:30 call.md", "minutes")
    sh(f"am start -W -n {APP}/.MainActivity", timeout=90)
    tap(wait(r"\+  Add a sync folder"), 2)
    tap(wait("Choose phone folder"), 4)
    for folder in ("Documents", "Notes"):
        for _ in range(3):
            if there(folder):
                break
            if there("Show roots"):  # it starts at the recent files or in Downloads
                tap(wait("Show roots"), 2)
                tap(next(n for n in screen() if n.text.startswith(("sdk_", "Android SDK", "Internal storage"))), 3)
        tap(scroll_to(folder), 3)
    shot("picker")
    tap(wait("(?i)use this folder"), 2)
    tap(wait("(?i)allow"), 3)
    wait("Phone › Documents/Notes")
    write(next(n for n in screen() if n.cls == "EditText"), "/Notes")
    key("KEYCODE_ESCAPE", 1)
    box = scroll_to("Also pass on deletions")
    assert box.cls == "CheckBox" and not box.checked, box
    tap(box, 1)
    assert scroll_to("Also pass on deletions").checked
    shot("settings")
    tap(scroll_to("Save"), 3)
    wait("Two-way, with deletions.*")


def first():
    """The first sync brings both sides together, with the pictures of notes"""
    sync("9 uploaded, 3 downloaded")
    want = sorted([f"n{i}.md" for i in range(8)] + ["Trip/hotel.md", "Trip/plan.md", "Trip/.attachments.12/map.png"])
    assert [f for f in here() if "call" not in f] == sorted(want + [".hidden.md"]), here()
    print("Android keeps '10:30 call.md' as", [f for f in here() if "call" in f])
    assert sorted(server()) == sorted(want + ["10:30 call.md", "Trip/.other/x.txt"]), server()
    assert sh(f"cat {HERE}/Trip/.attachments.12/map.png") == "a map"


def deleted():
    """A note deleted here goes to the server's trash, and one deleted there goes here"""
    sh(f"rm {HERE}/n0.md")
    (SERVER / "n1.md").unlink()
    was = here()
    time.sleep(61)  # what the app itself just wrote under another name counts as a new file, which waits a minute
    sync_any("1 removed from phone", "1 moved to the server's trash")
    assert "n0.md" not in server() and bin_().count("n0.md") == 1, (server(), bin_())
    assert "n1.md" not in here() and len(here()) == len(was) - 1, here()
    assert "10:30 call.md" in server(), server()


def sync_any(*parts):
    """Sync now, until the line has all of these"""
    tap(scroll_to("Sync now"), 1)
    end = time.time() + 60
    while True:
        now = next((n.text for n in screen() if n.text.startswith("Last sync")), "")
        if all(p in now for p in parts) and there("Sync now"):
            return
        if time.time() > end:
            raise RuntimeError(f"it says {now!r}, not {parts}")
        time.sleep(1)


def folder():
    """A folder deleted here is gone there too, once nothing is left in it"""
    shutil.rmtree(SERVER / "Trip/.other")
    sh(f"rm -r {HERE}/Trip")
    sync_any("3 moved to the server's trash")
    assert not (SERVER / "Trip").exists(), server()
    assert bin_().count("map.png") == 1, bin_()


def many():
    """Many at once: it asks, and No brings them back"""
    sh(f"rm {HERE}/n2.md {HERE}/n3.md {HERE}/n4.md {HERE}/n5.md {HERE}/n6.md")
    sync_any("5 deletions wait for your answer")
    assert "n2.md" in server(), server()
    note_ = sh("dumpsys notification --noredact | grep -c 'Delete these too' || true").strip()
    assert note_ != "0", "no notification"
    tap(scroll_to("Delete these too\\?"), 2)
    wait("5 files are gone from the phone but still on the server.*|(?s)5 files are gone from the phone.*")
    shot("question")
    tap(wait("(?i)bring them back"), 3)
    end = time.time() + 60
    while "n6.md" not in here():
        assert time.time() < end, here()
        time.sleep(1)
    time.sleep(3)
    assert not there("Delete these too\\?"), "it still asks"


def yes():
    """Many at once: Yes puts them in the server's trash"""
    sh(f"rm {HERE}/n2.md {HERE}/n3.md {HERE}/n4.md {HERE}/n5.md {HERE}/n6.md")
    sync_any("5 deletions wait for your answer")
    tap(scroll_to("Delete these too\\?"), 2)
    tap(wait("(?i)delete them too"), 3)
    end = time.time() + 60
    while "n6.md" in server():
        assert time.time() < end, server()
        time.sleep(1)
    assert "n7.md" in server() and bin_().count("n2.md") == 1, (server(), bin_())


for f in (connect, pair, first, deleted, folder, many, yes):
    step(f)
bad = [d for d, why in phone.results if why]
print(f"\n{len(phone.results) - len(bad)} of {len(phone.results)} fine" + ("" if not bad else "; not: " + "; ".join(bad)))
sys.exit(bool(bad))

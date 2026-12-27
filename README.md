# Shelf

A small, fast web file manager with a media gallery. One Go binary plus ffmpeg, no database.

- Thumbnail grid for pictures and videos, with a list view, sorting and an adjustable tile size
- Full-screen viewer for images, video and audio: arrow keys or swipe to step through, `F` for fullscreen, pinch / wheel / double-tap to zoom pictures
- Plays almost any video or audio format: files the browser cannot play are transcoded on the fly, with seeking, and a switch in the viewer chooses between the original file and a transcode at full size, 1080p, 720p or 480p
- Works with touch and resizes itself for phones, tablets and desktops
- Upload (button, drag and drop, whole folders), new folder, rename, move, copy, delete
- Download single files, or several files and folders as one zip
- Recursive search by name
- Optional login and a read-only mode

## Run

Edit the folder path and password in `docker-compose.yml`, then:

```bash
docker compose up -d --build
```

Open http://localhost:8080.

## Unraid

Every push to `main` builds a new image and publishes it as
`ghcr.io/elremeithi/shelf:latest`, so Unraid can install and update it like any
other app.

1. Save the template to the Community Applications private folder:

   ```bash
   mkdir -p /boot/config/plugins/community.applications/private/elremeithi
   wget -qO /boot/config/plugins/community.applications/private/elremeithi/shelf.xml https://raw.githubusercontent.com/elremeithi/shelf/main/unraid/shelf.xml
   ```

2. Open **Apps** → **Private Apps** → **shelf** → **Install**. Set **Files** to the share you want to browse, set a **Password** → **Apply**.

The template runs Shelf as `nobody:users` (99:100) with umask 000, so uploads have the same ownership and permissions as files written over SMB. Thumbnails go to `/mnt/user/appdata/shelf`.

Updates show up in the Docker tab like any other container. The **Auto Update Applications** plugin can install them on a schedule.

## Android app

`android/` holds the **RaidPilot** app (Android 8.0 and newer), called Shelf until version 1.12 and S71 Hub in 2.0. It opens the whole hub, [RaidPilot](https://github.com/elremeithi/s71-hub), or a Shelf server on its own, and pairs folders on the phone with folders on the server. It installs as an update over both and keeps its settings.

### With RaidPilot

1. Open the app. It uses the hub address that clipboard sync or your saved Shelf server has. On a new phone, type it. A second address, for home or a VPN, is optional.
2. Sign in once on the hub's own page. A phone set up under **Unlock the server** can approve that right there with your fingerprint.

- The menu at the left has the hub's pages and apps, in the hub's order, and the phone's own parts: **Sync folders**, **Clipboard sync**, **Timeline recording**, **Play on a TV** and **Unlock the server**. Each app keeps its place while you use another. Pull down to reload, tap the hub's address at the top of the menu to use the other one, and hold the app's icon for the apps you use most.
- Pages open inside only from the hub's own address, over a valid certificate. Every other link opens in the browser. Camera, microphone and location are asked for when a page of the hub wants them.
- The pages sign in like any browser does. The phone's own sign-ins (clipboard sync, sync folders) can do much less, and never become one.
- When the usual address doesn't answer, the app goes on to the other one if that is https, and asks first if it isn't. Each address has its own sign-in.

**Fastmail on a tablet:** on RaidPilot's Mail page, **Fastmail itself** opens Fastmail's own web app on a screen of its own, always in its computer layout, with folders, list and message side by side. You sign in to Fastmail there, and the app keeps it open beside the hub. The sign-in stays on the tablet: nothing goes through the hub. On a phone, use Fastmail's own app.

### Sync folders

- **Two-way**: new and changed files are copied both ways. When a phone edit replaces a server file, the old one is kept in the folder's hidden `.shelf-versions`; when both sides changed a file, both copies are kept.
- **Also pass on deletions** (two-way, off unless you switch it on in the folder's settings; app 2.6 and RaidPilot from 26 December 2026): a file deleted on one side goes on the other side too. On the server it goes to RaidPilot's trash, where it stays 30 days; on the phone it's gone for good. What is missing on one side on the day you switch it on stays as it is. A file that was changed on the other side since is kept and comes back. When more than 4 files and over a quarter of the folder are gone at once, or the folder is empty or missing, nothing is deleted until you answer: **Delete them too** or **Bring them back**. A server without a trash never deletes anything.
- **Pictures of notes** come along: the hidden `.attachments.…` folders that Nextcloud and RaidPilot's notes keep beside a note. Other hidden files stay where they are. With this, a synced notes folder is complete for an editor on the phone, such as [Markor](https://github.com/gsantner/markor).
- **Move to server**: frees space on the phone. Each file is uploaded, the server confirms it stored identical bytes (SHA-256), and only then is it removed from the phone. A different file already on the server under the same name is kept, and the phone's copy is stored beside it.
- Any phone folder can go to any server folder; missing server folders are created.
- Uploads are sent in 8 MB chunks and resume after a dropped connection; files appear on the server only once complete and checked.
- Syncs run automatically (every 15 minutes to once a day, optionally only on Wi-Fi or while charging) or with **Sync now**.
- Several servers: tap the server's name at the top of **Sync folders** to switch or add one. Each sync folder keeps syncing with the server it was set up on.
- A Shelf server without a hub is in the menu too: the full web interface (gallery, player, uploads), already signed in.

Without **Also pass on deletions**, the app never deletes a file on the server.

### Power saving

The battery beside the panic button, at the top of **Dashboard**, has three levels. They're for this phone's app only and change nothing in RaidPilot:

| | Off | Saving | Super saving |
| --- | --- | --- | --- |
| Timeline, on the way | as you chose there: about every minute, unless changed | every 2 minutes, with GPS (every 3 on **Low**) | every 3 minutes from Wi-Fi and cell towers. A phone without network location: GPS every 10 minutes |
| Timeline, sending | every 15 minutes | once an hour | every 3 hours |
| "Are you at…?" | asks | asks | doesn't ask; the hub picks a name |
| Folder sync | as you set it | at most once an hour | at most every 6 hours |
| New figures on widgets | every 30 minutes | every 2 hours | when you open the app or tap them |
| Copies made on the phone | sent at once, with Shizuku | the same | with the tile or Share |
| Pictures from other devices | at once | at once | when you tap them |
| Signals that keep the connection open | every 25 seconds | every 50 | every 50 |

Never slowed: the panic button, unlocking the server, sign-in prompts, one-time codes, text copied on other devices, and what you start yourself, like **Sync now**. While a map app leads the way, a drive is recorded closely at every level, as the GPS is on anyway.

### Privacy check

Menu → **Privacy check** looks at every app of Google's on the phone: what it may do, who allowed it, when it last did it, and how much it sent in 7 days. RaidPilot's **Phone privacy** page then shows it next to a phone with Google's own Android and next to GrapheneOS.

It needs Shizuku and a RaidPilot from the end of December 2026 or newer. It only reads. Facts about Google's apps go to your RaidPilot and nowhere else; names of accounts, Wi-Fi networks, profiles and other apps stay on the phone.

### Alarms

From version 3.1. Menu → **Alarms**: an alarm clock, a timer and a stopwatch, on the phone itself. They need no RaidPilot server, no internet and no Shizuku.

- **An alarm** has a label, days, one of nine sounds, a snooze and, if you like, tasks you must solve before it stops: sums, a pattern to repeat, a phrase to type and seven more. Try them under **Challenges**.
- **It rings over the locked phone**, also after a restart before you unlocked it. An alarm that's more than an hour late, because the phone was off, is skipped. If you force stop the app, Android drops its alarms until you open it again.
- **The timer** also runs full screen, as a small pop-up, or over other apps as a small picture.
- **Alarm access**, at the bottom of the page, says whether the phone allows everything. The loudness is the phone's own alarm volume, and Do Not Disturb must let alarms through.
- **From the Rise app:** Rise → Settings → Save backup, then here → the gear → Restore from file. Switch the alarms off in Rise afterwards, or both ring.

### Troubleshooter

From version 3.0. Something on the phone doesn't work? Menu → **Troubleshooter**: say what's wrong, choose the app and the time, and press **Make the file**. It reads the phone's own logs with Shizuku, keeps what belongs to the problem, and makes one text file with an explanation at the start, written for Claude or ChatGPT. **Give it to Claude, ChatGPT…** hands it over, or save it.

- **Recording works best.** Android throws old lines away, often within an hour. If you can make the problem happen, press **I can make it happen: record it**, do it, and come back.
- **Everything, for Claude Code or Codex** makes a longer file. Leave it off for a chat.
- **What's private is taken out:** e-mail addresses, phone numbers, places, network names, public addresses, keys, the rest of links and what notifications say. It can miss something, so look at the file before you give it to somebody. Nothing is sent by itself.
- It only reads. While it records, Android's log gets more room, and its usual size afterwards.

### Malware check

From version 3.2. Menu → **Malware check** looks for malware, trojans and viruses in the apps on the phone, and in a file before you install it. All of it happens on the phone: nothing is uploaded.

- **Switch it on** first. It fetches its database, about 10 MB. **Switched off, the database and everything it found are deleted.**
- **Check this phone** reads each app's code and rights. The first time takes a few minutes, afterwards only new and updated apps are read. Each one **looks fine**, needs you to **be careful**, or is **not safe**, with the reasons.
- **Check a file:** choose an .apk, .apks, .xapk or .apkm, or share one from another app → **Check for malware**.
- **Check new apps by itself** looks at new and updated apps within a quarter of an hour, and every few days at all of them with the newest lists. You get a notification only when something is wrong.
- **With Shizuku** it also knows which apps may show themselves over others, and does something about a bad one after asking you: **Remove it**, **Switch it off** (it can't start until you switch it on again), or **Take its rights away**.
- **I know it: it's fine** stops the warnings about an app you trust, such as a password manager that fills in forms.
- **Ask the server too** hands one app to the check on your RaidPilot, which also has ClamAV, a virus scanner that's too big for a phone. Only then something is uploaded, and only to your own server.

It looks for the same things as the server's check, with the same rules (`assets/malware/rules.json` is `hub/apk_malware.json` of RaidPilot; newer ones are fetched), and with the public lists of [Zimperium](https://github.com/Zimperium/IOC), [Echap](https://github.com/AssoEchap/stalkerware-indicators) and [HaGeZi](https://github.com/hagezi/dns-blocklists). Of the apps that came with the phone, only names and makers are compared with the lists. No check finds everything, and now and then one is wrong about a harmless app.

### Clipboard sync with RaidPilot

The app also syncs the clipboard with your PC (menu → **Clipboard sync**, then sign in with your hub user; this phone gets its own sign-in, listed under the hub's Settings).

- **From the PC:** text and pictures copied on the PC go on the phone's clipboard. A one-time code pops up at once with a **Copy code** button (or is copied straight away, if you choose).
- **Codes go to the PC by themselves:** a text message or app alert that carries a one-time code is sent to the PC the moment it arrives, with no tap on the phone, and pops up there. Text messages are read as they arrive (permission: text messages), which also works on Android 15 and later, where Android hides codes in notifications from other apps. App alerts are read with notification access. Only messages with a code leave the phone, checked the same way as on the hub (same keywords and rules), and none are stored. If the hub can't be reached, the code is retried for about a minute. On Android 13 and later, for an app not installed from the Play Store, first allow restricted settings in the app's App info.
- **To the PC:** Android lets apps read the clipboard only while they're open, so send with the **Send clipboard** tile in Quick Settings, Share → **Send to my PC** (text or a screenshot), or **Send my clipboard** in the app.
- A quiet notification shows while the live connection runs. Allow the app to run in the background (the app offers it) so nothing arrives late.

**How closely the Timeline is recorded** (menu → **Timeline recording** → **How closely**, from version 2.8):

- **Low:** a point every 3 minutes on the way. The least battery, but short stops can be missed.
- **Medium**, unless you change it: about every minute.
- **High:** every 10 seconds and at each turn, so the line follows the streets. It notices sooner when you set off, with a sensor of the phone that feels it. GPS stays on the whole way, which uses clearly more battery.
- Power saving comes on top: while it's on, High records as Medium does then.

**Drives with a map app** (menu → **Timeline recording**):

- While Waze, Ungoogled Maps, Vela Maps, Google Maps, Organic Maps or OsmAnd leads the way, the app records the drive closely: a point every 10 seconds and one at each turn, instead of about one a minute. It listens to the positions the map app asks for anyway, so it costs no extra battery. Recording has to be on.
- The trip then says **with Waze**, or whichever it was. Map apps don't tell others that they lead the way, so this needs [Shizuku](https://github.com/RikkaApps/Shizuku), through which the app sees which one uses GPS. Without it, notification access does for map apps that show a notification on the way.
- Where a drive went by name comes from Vela Maps alone (below); Waze and Google Maps keep that to themselves. The hub names the stay at the end from its own lists.

**Names of places for the Timeline** (menu → **Timeline recording** → **Names from your map app**):

- Share a place from any map app (Waze too) to RaidPilot and choose **Timeline: use this name for the place**. The hub then offers that name for the times you were there. A file of saved places (GPX, KML, GeoJSON, or Vela Maps' own) brings all its names at once. Google's short links don't say where they lead, so the app first asks whether it may ask Google.
- With [Vela Maps](https://github.com/PimpinPumpkin/Vela) and Shizuku, the app also fetches where your drives went, and the way there if you like. Switch on **Save my trips** in Vela Maps first. It uses commands Vela Maps has for its own developers, which work only while its map is open, and leaves everything there as it was.
- The app only sends names and points. It never gets to see where you've been.
- Shizuku lists apps under **Authorized applications**. RaidPilot is there from version 2.3 on; earlier versions couldn't connect to it.

**Which place I'm at** (menu → **Timeline recording** → **Ask me**, on unless you turn it off):

- After about ten minutes at one spot, a notification asks about the likeliest shop, office or landmark there: **Are you at The Bean?** It pops up without a sound. **Yes** confirms it; **Somewhere else** lists the other places there, takes a name of your own, or says it's not a place; **Don't ask here** is for good.
- Without an answer, or when you clear it, nothing is sent and the hub picks the likeliest name by itself.
- It doesn't ask between midnight and 7, again where you answered in the last 30 days, or where you cleared the question twice. **Ask everywhere again** forgets that list, which is on the phone alone.
- The names come from the lists on your hub: pick the countries you go to on its Timeline page, under **Settings**. The hub needs RaidPilot from December 25, 2026 or later. It gives the phone public names only, so the phone can ask once at a place you've saved there.

**Places** (menu → **Places**, from version 2.7):

- The list of places on your hub, with the map apps of this phone next to each. A tap on one starts the way there: Vela Maps, Ungoogled Maps, Waze, Google Maps, Organic Maps, CoMaps, OsmAnd, or another that opens places. **Start with** sets one for this phone.
- Vela Maps shows the route first, unless its **Settings → Navigation → Links from other apps** says **Start navigation**.
- Tap a place for its description and files. The list and files up to 10 MB are on the phone, so they work without a connection.
- **Put it on the home screen** makes a button that starts the way there at once.
- Share a place from a map app to RaidPilot and choose **Places: add it to the list**. Changing and deleting is done on the hub's own page.

**One-time codes** (menu → **One-time codes**, from version 2.7):

- A code in a text message, an email or an app's notification goes on this phone's clipboard the moment it arrives, also without a connection. It can also say the code, remove the notification or mark the message as read.
- With Shizuku one tap allows all it needs, including the codes that Android 15 and later hide from apps in notifications. **Check that it works** sends a real notification through Android itself.
- Android sometimes stops passing notifications on without telling anyone. The app looks every quarter of an hour and when you unlock the phone, and puts it back.
- No program finds every code. If one is missed, or something else is taken for one, add a word of your own or leave that sender alone.

**Keep apps awake** (menu → **Keep apps awake**, from version 2.7, needs Shizuku):

- Pick the apps the phone must not put to sleep, such as your mail app. RaidPilot takes them out of battery saving and puts them back in when you untick them. It looks again now and then, because some phones undo it.

**Alerts from RaidPilot** (menu → **Alerts**, from version 3.0): what RaidPilot tells Unraid also shows on the phone, such as a power cut, a backup that failed or a device nobody knows. They arrive at once while clipboard sync is on, else within a quarter of an hour. There's a switch for all of them and one for the small ones.

**Wake a PC** (from version 3.0): in the menu, as a Quick Settings tile and as a shortcut. It wakes the computers that have a **Wake** button in RaidPilot's Home network.

**Share → RaidPilot** also offers, from version 3.0, **Documents** for one or more files, and **Notes** for a text or link: a new note, or more in the note named Shared. **Scan a paper** is a shortcut to the scanner of Documents, and pages that ask for a picture now offer the camera too.

**Keep the hotspot connected** (menu → **Keep apps awake** → **Keep the iPhone's hotspot connected**, from version 2.9, needs Shizuku and Android 11 or later):

- For a phone that gets its internet from another one. When the connection drops, RaidPilot tries again at once, twice more in the first minute, and then as often as you choose, from every minute to every 24 hours. It can run until you switch it off, or for 1 to 24 hours.
- Give it one or more hotspot names and tick the ones to use; they're tried from the top. The phone must have joined each of them once, so it knows the password. RaidPilot never sees it.
- On another Wi-Fi it stays there, unless you allow **Leave another Wi-Fi for it**. Wi-Fi that's off is switched on, except in airplane mode.
- While it's connected a few bytes go out every 45 seconds, because an iPhone lets go of a phone that's quiet for 90 seconds.
- An iPhone stops showing its hotspot after a while with nobody on it, and an Android phone can't wake it. The page says what helps on the iPhone.

**Keep WireGuard on** (menu → **Keep apps awake** → **Keep WireGuard on**, from version 2.9), for tunnels in the app [WG Tunnel](https://github.com/wgtunnel/android), tested with its version 5.14.0:

- Starts the tunnel when it's off, and switches it off and on when it's on but an address on the other side doesn't answer: RaidPilot's own, or one you choose. It looks as often as you choose, and at once when the tunnel goes. **Restart the tunnel now** does it by hand.
- In WG Tunnel switch on **Settings → Android integrations → Remote control** and copy its key. The key stays on this phone.
- With **I use auto-tunnel**, WG Tunnel decides when the tunnel is on, and RaidPilot only keeps auto-tunnel going and restarts a stuck tunnel.
- WG Tunnel must use its VPN mode: Android doesn't show other apps a tunnel in kernel or proxy mode.

**Phone apps** (menu → **Phone apps**, from version 2.7):

- Backs up this phone's apps to the hub, without their data, and installs all or some of them on another phone. With Shizuku both happen without a question for each app.

**Notes** opens the hub's own page, with its editor made to fit the phone.

**Back** twice leaves the app.

**Vacation mode** (menu → **Timeline recording** → **I'm on vacation**):

- It asks one thing, **Where are you?**: a country, and a town if you like. After that no place is asked about, and the hub gives every stay the likeliest name by itself. It fetches that country's place names if it doesn't have them.
- It can also be switched on the hub's Timeline page, under **Settings**. The phone hears of it when it next sends its points.
- In another country the days change to it by themselves, once the phone has been on a mobile network there for half an hour. That needs no permission, and nobody is asked where you are.
- Back in your own country it goes off by itself, and a notification says so, with **Keep it on**. On a vacation at home, switch it off yourself.
- Without a connection it works at once, and the hub hears of it later. The hub needs RaidPilot from December 25, 2026 or later.

**Widgets and shortcuts** (menu → **Widgets and shortcuts**, or hold an empty spot on the home screen → Widgets → RaidPilot):

- **Hub apps**: the hub's apps, each with its icon. Hold the widget to choose which it shows; hub pages and the phone's own functions can be in it too.
- **Server**: processor, memory and storage, containers, disk temperature, alerts and downloads. In one row it shows the main figures only.
- **Pi-hole**: how much was blocked in the last 24 hours, with **Pause 5 min** and **Turn on**.
- **Clipboard**: what you copied on your other devices; a tap copies it on the phone, **Send** sends the phone's clipboard. One-time codes aren't shown there, only that there is one. The text stays in the app's memory and is never written to the phone's storage.
- **Sync folders**: each folder's last sync, and **Sync now** for the ones that go both ways. Folders that move files off the phone are left to their schedule and their own button.
- **Shortcuts**: one with its own icon for every app of the hub, every page of the hub and every function of the phone. Hold an entry in the menu, or use **Add to the home screen** in the page's own menu (in **Places**, the three dots at the top; a single place has a button of its own). Hold the app's icon for the four apps you use most.

The Server and Pi-hole widgets need a hub with `/api/glance` (December 2026 or newer), and Unraid and Pi-hole connected to it. By themselves they ask about every half hour, when you unlock the phone and when you leave the app, and only at an https address: at a plain http one another network could pose as the hub and be handed your sign-in, so there they ask when you tap them or were just using the app.

Build it with JDK 17+ and the Android SDK (platform 35):

```bash
cd android && ./gradlew assembleDebug
```

For a release build, sign with your own key; it must stay the same for every update:

```bash
SHELF_KEYSTORE=/path/release.jks SHELF_KEYSTORE_PASSWORD=... ./gradlew assembleRelease
```

GitHub runs every test when `android/` changes (`.github/workflows/android-test.yml`), and also uses the app in an emulator against a real hub, starting with updates from the last 1.x and the published 2.x (`android/e2e/phone.py`). `android/e2e/maps.py` drives a short way in the real Vela Maps and tries what the app does with the real Shizuku, `android/e2e/tablet.py` opens Fastmail's sign-in page on a tablet, and `android/e2e/sync.py` pairs a folder and passes on deletions. These use the Shelf in RaidPilot's repository (`android/e2e/shelf.sh`). To run the unit tests yourself, start that Shelf, set `SHELF_TEST_URL`, `SHELF_TEST_DATA` (the folder it serves), `SHELF_TEST_USER` and `SHELF_TEST_PASS`, and run `./gradlew testDebugUnitTest`.

## Settings

| Variable | Default | Meaning |
| --- | --- | --- |
| `SHELF_USER`, `SHELF_PASSWORD` | unset | Login. With either unset there is no login at all. |
| `SHELF_READONLY` | off | `1` disables uploads and every change. |
| `SHELF_SHOW_HIDDEN` | off | `1` shows dotfiles. |
| `SHELF_ROOT` | `/data` | Folder to serve. |
| `SHELF_CACHE` | `/cache` | Thumbnail cache. Safe to delete. |
| `SHELF_ADDR` | `:8080` | Listen address. |

| `PUID`, `PGID` | `1000` | User and group the server runs as, and that own uploads. |
| `UMASK` | `022` | Permission mask for uploaded files and new folders. |

Put it behind a reverse proxy with HTTPS before exposing it beyond your own network.

## Keys

| Where | Key | Action |
| --- | --- | --- |
| Browser | `/` | Search |
| Browser | Ctrl/Cmd-click, Shift-click | Select, select a range |
| Browser | `Ctrl+A`, `Delete`, `Backspace` | Select all, delete, go up |
| Viewer | `←` `→` | Previous, next |
| Viewer | `F` | Fullscreen |
| Viewer | `Space`, `M` | Play/pause, mute |
| Viewer | `Esc` | Close |

Touch: long-press selects, swipe left/right steps through the viewer, swipe down closes it, tap hides or shows its bars.

## Notes

- **Playback.** "Original" sends the file untouched. If the browser cannot play it (HEVC or 10-bit video in most browsers, AVI, WMV, MPEG-2, AC3/DTS sound, WMA, ...) Shelf switches to a transcode by itself. A transcode is H.264 video with AAC stereo sound, streamed as HLS; "full size" keeps the source resolution at near-lossless quality (x264 CRF 18).
- **Transcoding cost.** It is done in software by ffmpeg, one encode per viewer, at most two at once. 1080p is fine on most CPUs; 4K HEVC sources may not reach real time on a small NAS, so pick 1080p or 720p there. There is no GPU acceleration, HDR is not tone-mapped (colours look flat), and only the first audio track is used, without subtitles.
- **Disk.** Transcoded segments are kept under the cache folder (`hls/`) while you watch and removed 15 minutes after the last request.
- HEIC and TIFF pictures are shown through a server-made JPEG preview, as far as the bundled ffmpeg can read them.
- There is a single account, not per-user permissions or share links.

## Windows app

`windows/` holds **Shelf Sync for Windows** (Windows 10 and 11, x64 and ARM64): one `ShelfSync.exe`, no installer.

- Opens the server's files in a window (Microsoft Edge WebView2, part of Windows 11 and most Windows 10 PCs), signed in automatically. Next to the Shelf logo, the server's name is a dropdown to switch servers.
- **Sync folders**: any folder on the PC with any server folder, two-way or move to server, with the same rules as the Android app. Files on the server are never deleted, transfers go in pieces and resume after drops, and downloaded files keep the server's dates.
- Keeps syncing in the background with a tray icon (Open Shelf, Sync folders, Sync all now, Start with Windows, Quit). Closing the window leaves it running; Quit stops it.
- Passwords and session tokens are sealed with Windows DPAPI, so only your Windows account on that PC can read them. Settings are in `%APPDATA%\ShelfSync`.

The program is not code-signed, so the first start shows "Windows protected your PC": choose **More info**, then **Run anyway**.

Build it on any OS with Go:

```bash
cd windows && GOOS=windows GOARCH=amd64 go build -ldflags="-H windowsgui" -o ShelfSync.exe .
```

`go run .` on Linux or macOS starts the same sync engine and settings page without the window, and prints the page's address. `go test ./core/` runs the sync tests against a Shelf server built from this repository.

## Playing on a TV

**In the Android app**, tap the TV button in the top bar (or in the viewer) and pick a device. While a TV is connected the button is filled in, and opening a photo, video or song plays it on the TV. The app finds and drives:

| TVs and players | How |
| --- | --- |
| Chromecast, Google TV, Android TV, and TVs with Chromecast built-in (Sony, TCL, Hisense, Philips, Vizio…) | Google Cast (no Google Play services needed) |
| Most Samsung, LG, Sony, Panasonic, Philips and Hisense smart TVs, and many receivers | DLNA / UPnP |
| Roku players and Roku TVs (TCL, Hisense…) | Roku's control protocol |

While casting, a remote sits at the bottom of the app (play/pause, seek, stop, volume), and stepping through the viewer sends each photo, video or song to the TV. If a TV cannot play a file's format, the server converts it on the fly (HLS for Google Cast and Roku, an MPEG-TS or MP3 stream for DLNA); when a TV refuses the original, the app switches to the conversion by itself. **Mirror whole screen** opens Android's own screen casting (Miracast, Smart View, Cast screen) for anything else.

**In a browser**, the viewer shows a TV button where the browser can cast: Chrome (Chromecast) and Safari on iPhone, iPad and Mac (AirPlay, including AirPlay TVs from Samsung, LG, Sony and Vizio).

Not reachable from Android: AirPlay-only devices and Fire TV. Use Safari, or screen mirroring.

TVs cannot log in, so they get *cast links*: URLs that work for 24 hours and only for one file. Changing the password cancels all of them. The TV must be able to reach the server's address (same network, or a public address).

## Behind Cloudflare or another proxy

Large transfers are split into pieces automatically, so they work through proxies that limit request size or cut long connections (Cloudflare's free plan refuses request bodies over 100 MB):

- **Uploads** from the web page and the app go in 8 MB pieces. If a connection drops, the upload asks the server how much arrived and continues from there. A file appears only when it is complete; the server checks its size (and, from the app, its SHA-256). Partial uploads nobody continues are removed after three days.
- **Downloads** in the app are fetched as 16 MB range requests and resume after a drop.
- **Downloads** in the browser go through a small service worker that fetches them in 16 MB pieces and re-requests a piece that drops; the browser still sees one normal download. Browsers only allow this on `https://` addresses (and `localhost`); on a plain `http://` LAN address downloads go straight to the server, which is fine there.

Folder downloads as a zip are built on the fly and cannot be split; for very large folders use the app's sync instead.

## Troubleshooting uploads

- **"Shelf cannot write to this folder"** (banner) or **"permission denied: Shelf runs as user …"**: the user set by `PUID`/`PGID` has no write access to that folder on the server. Either give it access (on Unraid, shares normally belong to `nobody:users`, which is 99:100; a folder created by root, or by Docker for a path that did not exist yet, does not) or set `PUID`/`PGID` to the folder's owner. The container log also notes at start-up when the top folder is not writable.
- **Uploading at the top level fails, subfolders work**: the top folder is the mapped path itself. On Unraid, map a share (for example `/mnt/user/media`) rather than `/mnt/user/`, or upload inside a share.
- **"the connection was cut"** or **"refused the file as too large"**: a reverse proxy or tunnel in front of Shelf is blocking or limiting uploads. For nginx, set `client_max_body_size 0;` and `proxy_request_buffering off;` for Shelf.

## Develop

```bash
SHELF_ROOT=./some-folder SHELF_CACHE=./.cache go run .
```

Needs Go 1.26+ and `ffmpeg`/`ffprobe` (with libx264) on the PATH.

The bundled player library is hls.js (Apache 2.0), see `THIRD-PARTY.txt`.

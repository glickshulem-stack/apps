# Quillsong Watch — notes

## What it is
A Wear OS app (Su's Galaxy Watch 8 Classic) that plays the books on the Quillsong reading website (`quillsong-web/`) through the watch speaker or Bluetooth earbuds. English only. Black screens, version label at the top.

## How it works
- Native Java, no web view. `android/quillwatch/`, package `com.glickshulem.quillwatch`, minSdk 30 (Wear OS 3+).
- Sign-in (Su's choice): anonymous Firebase account over REST (`Net.java`), asks to join as reader "Su's watch" (`readers/{uid}`, status pending, same as the website). Su approves it in Studio › People or the Recorder. Then `POST /api/session` gives the 14-day key (renewed after 10 days, or after a 401).
- Library = `/api/books` (index.json), cached in files/books.json, fetched at most every 15 min when the app opens, or with Refresh list. First voice only. Pending chapters are skipped.
- Player = Media3 ExoPlayer in `PlaybackService` (MediaSessionService): the whole book is one playlist, so it plays to the end of the book (never into the next series book). Chapters are cached up to 400 MB (cache key = file path, so a new key doesn't download again). About 2 min read-ahead. Audio offload is on (screen-off battery). The service stops when paused and the app is closed (at once or after 10 min).
- Place per book: prefs ch_<id> (chapter index), pos_<id> ms, done_<id>, used_<id> (sort order). Saved on pause, on chapter change and every 30 s while playing.
- Screens (MainActivity, drawn for 438 px, scaled): Join / Waiting / My books (covers fetched once and shrunk to 72x96) / Player (ring = chapter progress, ↺15 play ↻15, ☾ sleep, ☰ chapters) / Chapters / Sleep timer (Off, 15/30/45/60 min, End of chapter). Bezel scrolls lists and changes the volume on the Player. Swipe right or Back = back.
- Not in v0.1: book text on the watch, sharing your place with the website, picking voices, speed.

## Build + install
- Work branch push → `.github/workflows/watch-build.yml` builds a signed APK onto branch `tmp/quillwatch-apk` for 30 min. Main → `build-apks.yml` releases `quillwatch-v<ver>` / `quillwatch.apk`. NOT in App Vault (it can't run on a watch).
- Su installs from the PC with `android/quillwatch/Install on watch.cmd` (Su's choice): it gets Google's adb, uses a quillwatch.apk next to it or the newest GitHub release, pairs over Wireless debugging (code + address typed once), then `adb install -r`.

## Status
- 0.4.1: fix crash on opening (Wheel.setCovers called moved() before the side bar and name existed).
- 0.4.0 (2026-12-16, Su approved v0.4-final.png): Wheel.java = covers glide up/down (float pos, bezel nudge 0.3/event, settles after 140 ms; drag/flick; tap middle = open, tap above/below = move, hold = Save/Remove menu). Background glows in the middle cover's average colour (radial, crossfade). Name under the cover (marquee), status smaller, gold ⬇ badge when saved. Arc 70° tall. Downloads.java foreground service (dataSync) saves whole books to files/books/<id>/<path> (asks for Wi-Fi network, .part + Range resume), ⚙ › Downloads list with Wi-Fi only switch (default off). Player plays saved files (DefaultDataSource wraps the cache). Back on My books = moveTaskToBack (stays in recents).
- 0.3.0 (2026-12-15, Su picked look "D"): My books = wheel (middle book in a gold card with its cover + status, neighbours names only, bezel/swipe up-down glides one book, curved gold arc on the right edge = position, ⚙ at bottom). Series = one entry -> its books in the same wheel. Text ~1.5x, player buttons bigger. Cover/audio URL fix (book ids with spaces were sent as "+"). Mute (media volume 0) pauses. Chapters list has "Back to where I was" after jumping. RULE: always send a confirmation picture before building any change.
- 0.2.0 (2026-12-15, Su picked "One big cover" + Settings picture): library = one big cover at a time (bezel/swipe = next book, tap = play, ⚙ below), covers fetched at 200x300 (also series cover), placeholder cover with title; player shows the cover + ☾ ☰ ⚙; Settings: Speed (0.8-2x, all books), Skip 10/15/30 s, Voice (books with 2+ voices, pref voice_<id>), Saved chapters MB + tap twice to clear, Check for new books.
- 0.1.0 (2026-12-15): first build, waiting for Su's test.
- Watch Installer 0.1 (Windows window, `watch-installer/`): remembers the watch IP, finds the port via adb mdns or asks for the port only, installs the newest quillwatch-v* release. Release watchinstaller-v<ver> (ZIP).
- Watch Installer 0.2 (2026-12-15, from the Watch Vault thread): also has an "Install Watch Vault" button (installs it + turns on its install permission with appops).
- 0.5.0: My books has pause/play next to ⚙ (Su picked B); app opens on My books; back swipe stays in the app (OnBackInvokedCallback); "Play on" sheet on every play: watch speaker / connected Bluetooth / Connect a device (Wear BT settings; speaker-while-BT opens the system output switcher).
- 0.6.0: ⬇ button on My books (between pause and ⚙): Whole series / Just this book with sizes; saving shows 'Saving book k of n · p%' + gold bar; ⬇ becomes ✕ to stop.
- 0.7.0: ⟳ on My books (top) = fresh book list + re-download every cover. Covers remember their website name (<cover>.src) and re-download when it changes; empty covers retried hourly.

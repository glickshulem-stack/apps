# Sound Lock: notes

## What it is
Su's own sound player for the Galaxy Watch 8 Classic, behind a brass combination lock. Its own app, installed from Watch Vault. It gets its sounds from the private tablet app (its own thread).

## The lock (design final, Su 2026-12-22)
- Dial with 24 numbers (0-23), one bezel click each (24 is a guess until Su counts the real clicks). The code is always 3 numbers: right to the 1st, left to the 2nd, right to the 3rd.
- Three number wheels: all roll to the 1st; turning back stops wheel 1; turning again stops wheel 2. In the last part turning back only corrects the 3rd number.
- Resting 1.1 s on the 3rd number tries the code. Wrong = buzz, shake, back to 0. Right = the flight (`Flight.java`, 2.5 s): between the spokes of the big gear, through a round hole in the steel plate, past layers of spinning gears, onto the face of the next screen. Su: never blank, a few near misses, calm speed, and the eye never goes through metal. A tap skips it. A tap on the lock starts over.
- Light and shadows follow only the tilt of the watch, calmly: 0.4 of the tilt, smoothed (Su: 0.8 was too sensitive) (gravity sensor, only while the lock shows). No shadow inside the engraved numbers.
- After leaving the app, or the screen going dark, it stays open for 10 minutes, then it locks (Su, 2026-12-23: not a code every time the screen turns off). This holds even if Android closed the app meanwhile, but not after the watch restarts. The app NEVER keeps the screen on, except while pairing (Su: no more priority than any other app). In the dark the drawing and the sensor rest, and Wear OS 5+ keeps the app in front of the clock because its media session is playing. Only a salted hash of the code is saved. Forgotten code: uninstall and install again.

## Sounds and playing (looks picked by Su, 2026-12-22)
- RULE (Su, 2026-12-23): every word on every screen is engraved in the brass, never plain text on top.
- List: the chosen name is engraved in a brass bar, its neighbours on small plates that slide out from under it; bezel click or swipe = next name, tap the bar = play. Settings = the thick cog at the bottom (not a name in the list); it drives 32 gears that touch each other and always turn (Su: 10 looked empty). A small plate at the top shows the sound played last and how much is left; a tap goes on from there. Two samples show until real sounds are in `files/sounds`.
- Settings: Change lock code, Connect tablet (after connecting: Get sounds; hold it to connect a new tablet), Tablet and Wi-Fi, Lock (locks at once), Back. The Back button also shows the version and the measured pictures per second.
- Playing: time left on number wheels; the seconds turn as steadily as the gears, never number by number (Su), and carry the minutes and hours along, everything engraved with real shadows, gears turn while it plays, progress ring = silver mercury in one unbroken stream (no seams). Steel disc behind the gears stays still. Bezel = volume, 10 s skips (buttons and cog), swipe right = back to the list.
- Sound goes on with the screen off and behind the lock; the notification never shows the name. The place in each sound is kept.

## Getting sounds (`Link.java`, `Hello.java`, `Secret.java`, `GetService.java`)
- Su (2026-12-23): the tablet's normal Mobile Hotspot stays on and the watch joins THAT hotspot. No Wi-Fi Direct, not a shared Wi-Fi.
- A Galaxy Watch turns its Wi-Fi OFF while it is on the phone's Bluetooth, and `isWifiEnabled()` is then false: never stop on that (0.4.0 did, "Wi-Fi is off"). Asking Android for "any Wi-Fi" turns it on, joins a Wi-Fi the watch knows and holds it; only if none comes, the app asks for the hotspot by name (WPA2, then WPA3). That question's OK button was cut off on a round Galaxy Watch 4.
- Battery (Su, 2026-12-23): the Wi-Fi stays off until the tablet says over Bluetooth that a sound is ready (empty advert, service 5e0c1a10-..., only a hint; Sound Sender 0.4.0 and later). It listens for up to 10 minutes, then Wi-Fi on, fetch, Wi-Fi let go right after. After 30 seconds without the hint it tries the Wi-Fi once, for older tablet apps. If the known Wi-Fi has no tablet on it (the one at home), it asks for the hotspot by name. The screen may go dark while it waits and downloads. The Wi-Fi button opens the watch's own Wi-Fi page. HTTP, port 47821. Agreed with the tablet thread in its CONNECTION.md.
- Any shared Wi-Fi works, like the box in Su's car (Su, 2026-12-23), not only the tablet's hotspot: the hint carries 5 bytes (company 0xFFFF: 0 = hotspot, 1 = other Wi-Fi, then the tablet's IPv4 address). A shared Wi-Fi is chosen once on the watch; only the hotspot is asked for by name. Wrong Wi-Fi is noticed from the address.
- Settings > Tablet and Wi-Fi: Pair again, Choose Wi-Fi, Forget tablet, Count clicks.
- Where to play (Where.java, Su): asked every time a sound starts. Speaker, connected devices, then known ones. Android doesn't let an app connect a device, so those open the watch's Bluetooth page; when one connects, the sound starts on it.
- Hold a sound for a second to remove it.
- Earbuds (Su: Galaxy Buds 4 Pro): play, pause and the double tap come through the media session. After a pause the service stays 30 minutes, because Android freezes an app without one and the button then does nothing; later `Buds.java` starts it again. The button never starts a sound aloud. Taking a bud out = the pause the buds send themselves. The media session has a session activity, so the sign on the watch face opens the app.
- Bezel while playing = volume; past the watch's top it goes on to 300%, 1 dB for each 10% (Su: 200% at 6 dB was not loud enough; DynamicsProcessing squeezes the loud parts so nothing crackles, LoudnessEnhancer where that is missing), back to 100% when another speaker or earbuds are chosen. The cog at the top puts the bezel on the time: 10 seconds a click; the curved plate adds up one turn (Ahead 30 sec), shows it for 1 second after the last click and begins again at 10 when the bezel turns the other way; off after 5 seconds or another tap (Su).
- Connecting, once: 4 numbers from the tablet's screen, turned in with the bezel; resting 1.4 s goes to the next number, a tap on a number goes back to it. This first talk goes over Bluetooth and brings the hotspot's name and password (Su types them once on the tablet) and a long random key, sealed so nobody listening can read them.
- A broken transfer goes on where it stopped; each file is checked with sha256. It goes on in the background and behind the lock.
- Tested 2026-12-23 on a computer against a pretend tablet: the sealed first talk (not the Bluetooth itself), wrong numbers, cancel, dropped connections, a damaged file, nothing new. NOT yet tested on the real watch: Bluetooth, joining the hotspot, whether Android's "Allow" question comes back, speed.

## How it works
- Native Java, `android/soundlock/`, minSdk 30, OpenGL ES 3, no libraries.
- `Combo.java` = the lock's rules (no Android in it). `StageView` + `Gfx` = drawing (only while something moves); scenes: `LockScene` (critically damped spring, W = 15; hands over to the next scene without a fade), `ListScene`, `PlayScene` (W = 24, small bounce), `Panel` (every other screen: a ready-made plate + words + number windows + buttons). `Words` = names drawn on the watch, then engraved by the shader. `Player` + `PlayService` = sound. `MainActivity` = steps, bezel, touch, saving.
- `assets/`: `*.frag` + `quad.vert` shaders; `dn/pn/wn.bin` = shape of dial, bridge and wheels (half floats: slope x, slope y, height, alpha); `kn/vn/ln` the same for playing plates, minute wheels, list bar; `ks/ls` soft shadows; `db/pb/wb.png` = their colour, alpha = shine; `G*.png` gears.
- One letter + n/b/s = shape/colour/shadow of one piece: l bar, m small plate, c cog, e settings, h three lines, y your code, t tablet code, r message. `plate.frag` draws all of them.

## Build
Merge to main: build-apks.yml releases `soundlock-v<ver>`. Watch Vault finds it through `watch/apps.json`.

## Status
- 0.11.1 (2026-12-23): brass a little deeper than the first bright one (Su picked "2. Lighter than the middle", brass-middle.png) (Su: 0.10.0 was far too dark on the watch, and it looked orange); the screen is never held on, except while pairing.
- 0.11.0 (2026-12-23): full main screen, plate for the last sound, earbud buttons. The buttons are untested on real buds.
- 0.10.0 (2026-12-23): the flight through the gears, a Lock button in Settings, calmer light, deep old brass (`brass()` in every shader, because the real screen shows it paler and pinker), volume to 300%, steady number wheels, 10 seconds a click, the screen goes dark while playing. Untested on the watch: the loudness and staying in front of the clock. If the watch can't keep up, the flight draws fewer dots by itself (`LockScene.fine`). Checked by replaying the app's own drawing calls in a browser; speed on the real watch unknown.
- 0.5.0 (2026-12-23): turns on and holds the Wi-Fi, stays open 3 minutes.
- 0.6.0 (2026-12-23): stays open 10 minutes, screen stays on while in use.
- 0.7.0 (2026-12-23): Wi-Fi only while a sound comes, where to play, remove a sound.
- 0.8.0 (2026-12-23): any shared Wi-Fi, pair again and forget, shows the speed, tries again after 8 seconds of silence.
- 0.9.0 (2026-12-23): spin to move 15 seconds, volume past 100%.
- 0.4.0 (2026-12-23): connects through the tablet's Mobile Hotspot.
- 0.3.0 (2026-12-23): everything engraved, Settings cog, connecting to the tablet and getting sounds.
- 0.2.0 (2026-12-22): sound list, playing screen, two sample sounds.
- 0.1.0 (2026-12-22): first test of the lock.
